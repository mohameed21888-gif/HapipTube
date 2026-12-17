package com.hapiptube.app.data.engine

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * The ONLY file that touches the yt-dlp engine library (isolation boundary, SKILL section 5; ADR D-028).
 *
 * What it gives the rest of the app:
 *  - [info]      : reads a link and returns yt-dlp's JSON description (one video or a playlist).
 *  - [download]  : lets yt-dlp download + merge a chosen format into a file, reporting progress, killable.
 *  - [version], [ytdlpFile], [exclusive]: what [EnginePackStore] needs to install a signed engine pack (Batch 7). There is
 *    no unsigned update path any more: the engine file is only ever replaced by a pack whose signature verified.
 *
 * Nothing here runs unless a link needs the engine (YouTube/SoundCloud/Bandcamp stay on NewPipeExtractor), so the
 * engine costs nothing in battery or memory while unused.
 */
object YtDlpEngine {

    /** Why the engine failed, in terms the UI can explain. */
    enum class Kind { UNSUPPORTED_URL, LOGIN_REQUIRED, PRIVATE, GEO_BLOCKED, UNAVAILABLE, RATE_LIMITED, NETWORK, ENGINE_BROKEN, NOT_INSTALLED, OTHER }

    class EngineException(val kind: Kind, message: String, val raw: String? = null) : Exception(message)

    // ---- engine gate (Batch 7): while the engine FILE is being replaced no yt-dlp process may start, and an update never starts
    // while one is running. Plain counters under one lock (not a coroutine lock: runs and the update can be on different threads).
    private val gate = Any()
    private var activeRuns = 0
    private var updating = false

    private fun tryEnter(): Boolean = synchronized(gate) { if (updating) false else { activeRuns++; true } }
    private fun leave() { synchronized(gate) { activeRuns-- } }

    private suspend fun <T> gated(block: suspend () -> T): T {
        while (!tryEnter()) delay(200)   // an update is writing the engine file: wait a moment
        try { return block() } finally { leave() }
    }

    /**
     * Runs [block] with the engine quiet: refuses (EngineException OTHER) when a download or a link read is in progress,
     * and holds new ones back until [block] ends. Used by the signed engine update and rollback.
     */
    suspend fun <T> exclusive(context: Context, block: suspend () -> T): T {
        ensureReady(context)
        synchronized(gate) {
            if (activeRuns > 0) throw EngineException(Kind.OTHER, "يوجد تنزيل أو قراءة رابط جارية الآن. جرّب التحديث بعد انتهائها")
            updating = true
        }
        try { return block() } finally { synchronized(gate) { updating = false } }
    }

    /** Where the library keeps the yt-dlp script it runs (verified against the library source, noBackupFilesDir/youtubedl-android/yt-dlp/yt-dlp). */
    fun ytdlpFile(context: Context): File =
        File(File(File(context.applicationContext.noBackupFilesDir, "youtubedl-android"), "yt-dlp"), "yt-dlp")

    /** Asks the engine itself for its version (`--version`); null when it cannot run. Used to check a freshly installed file. */
    suspend fun runVersion(context: Context): String? = withContext(Dispatchers.IO) {
        try {
            val req = YoutubeDLRequest(emptyList<String>())
            req.addOption("--version")
            YoutubeDL.getInstance().execute(req).out.trim().lines().lastOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (e: Throwable) { null }
    }

    /** yt-dlp takes the link as the last command-line word: a "link" starting with "-" would be read as an option. Only web links go in. */
    private fun requireWebUrl(url: String) {
        if (!(url.startsWith("https://") || url.startsWith("http://"))) {
            throw EngineException(Kind.UNSUPPORTED_URL, "الرابط غير صالح")
        }
    }

    private val initLock = Mutex()
    @Volatile private var ready = false

    /** Starts the engine (first run unpacks Python, a few seconds). Safe to call repeatedly. */
    suspend fun ensureReady(context: Context) {
        if (ready) return
        initLock.withLock {
            if (ready) return
            withContext(Dispatchers.IO) {
                try {
                    YoutubeDL.getInstance().init(context.applicationContext)
                    // FFmpeg (merge video+audio, remux, audio conversion) is a separate module that must be unpacked too.
                    com.yausername.ffmpeg.FFmpeg.getInstance().init(context.applicationContext)
                    ready = true
                } catch (e: CancellationException) {
                    throw e   // a pause/cancel during the first-run unpack is not "engine missing"
                } catch (e: Throwable) {
                    // LinkageError (missing .so on this CPU) is an Error, not an Exception: catch both.
                    throw EngineException(Kind.NOT_INSTALLED, "المحرك العالمي غير متاح على هذا الجهاز", e.message)
                }
            }
        }
    }

    /** yt-dlp's description of [url]. [flat] lists a playlist's entries without opening each video (fast). */
    suspend fun info(context: Context, url: String, flat: Boolean = false, maxItems: Int = 0, cookiesFile: File? = null): JSONObject {
        requireWebUrl(url)
        ensureReady(context)
        return gated { withContext(Dispatchers.IO) {
            val req = YoutubeDLRequest(url)
            req.addOption("--dump-single-json")
            req.addOption("--no-warnings")
            req.addOption("--skip-download")
            if (flat) {
                req.addOption("--flat-playlist")
                if (maxItems > 0) req.addOption("--playlist-end", maxItems.toString())
            } else {
                req.addOption("--no-playlist")
            }
            commonOptions(req, cookiesFile ?: EngineCookies.fileIfAny(context))
            val out = try {
                YoutubeDL.getInstance().execute(req).out
            } catch (e: Exception) {
                throw classify(e)
            }
            try {
                JSONObject(out.trim().lines().lastOrNull { it.startsWith("{") } ?: out)
            } catch (e: Exception) {
                throw EngineException(Kind.OTHER, "تعذّر فهم رد المحرك", out.take(300))
            }
        } }
    }

    /**
     * Downloads [url] with the given yt-dlp [format] selector into [dir] as `<baseName>.<ext>` and returns that file.
     * An interrupted run leaves `.part` files; calling again with the same arguments CONTINUES from them (resume).
     * Cancelling the coroutine kills the yt-dlp process (pause/cancel from the UI).
     * [onProgress] gets 0..100 (or a negative number when yt-dlp does not know yet).
     */
    suspend fun download(
        context: Context,
        url: String,
        format: String,
        dir: File,
        baseName: String,
        processId: String,
        audioOnly: Boolean,
        /** Video container: "mp4" (default) or "mkv". */
        container: String = "mp4",
        /** Audio-only: convert to this format ("m4a", "opus", "flac", "wav"); null keeps the source file as it is. */
        audioFormat: String? = null,
        cookiesFile: File? = null,
        onProgress: suspend (Float) -> Unit
    ): File {
        requireWebUrl(url)
        ensureReady(context)
        dir.mkdirs()
        val progress = Channel<Float>(Channel.CONFLATED)
        return gated { coroutineScope {
            val reporter = launch {
                for (p in progress) {
                    // A failure while REPORTING (e.g. a database hiccup) must not kill the download itself; a pause/cancel still passes through.
                    try { onProgress(p) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* ignore this tick */ }
                }
            }
            // The async body RETURNS its failure instead of throwing it. A thrown exception would beat the CancellationException
            // of a pause/stop and turn "paused" into "failed" (and lose the partial file). Now cancellation always propagates as such.
            val job = async(Dispatchers.IO) {
                val req = YoutubeDLRequest(url)
                req.addOption("--no-playlist")
                req.addOption("-f", format)
                req.addOption("-o", File(dir, "$baseName.%(ext)s").absolutePath)
                req.addOption("--newline")
                req.addOption("--continue")
                // A single-file merge target. For audio no merge/remux is wanted: keep the source container.
                if (!audioOnly) {
                    req.addOption("--merge-output-format", container)
                    req.addOption("--remux-video", container)
                } else if (audioFormat != null) {
                    req.addOption("-x")
                    req.addOption("--audio-format", audioFormat)
                    req.addOption("--audio-quality", "0")
                }
                commonOptions(req, cookiesFile ?: EngineCookies.fileIfAny(context))
                try {
                    YoutubeDL.getInstance().execute(req, processId) { percent, _, _ -> progress.trySend(percent) }
                    null
                } catch (e: Exception) {
                    classify(e)
                }
            }
            try {
                job.await()?.let { throw it }
            } catch (e: CancellationException) {
                // Paused / cancelled / stopped by the system: kill the child process, wait for it to end, keep the .part.
                try { YoutubeDL.getInstance().destroyProcessById(processId) } catch (ignored: Throwable) {}
                withContext(NonCancellable) { runCatching { job.join() } }
                throw e
            } finally {
                progress.close()
                reporter.join()
            }
            findOutput(dir, baseName) ?: throw EngineException(Kind.OTHER, "اكتمل التنزيل لكن الملف غير موجود")
        } }
    }

    fun cancel(processId: String) {
        try { YoutubeDL.getInstance().destroyProcessById(processId) } catch (ignored: Throwable) {}
    }

    /** The finished file `<baseName>.<ext>` (never a `.part`, `.ytdl` or fragment leftover). */
    fun findOutput(dir: File, baseName: String): File? =
        dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("$baseName.") && !isLeftover(it.name) && it.length() > 0 }
            ?.maxByOrNull { it.length() }

    private fun isLeftover(name: String) =
        name.endsWith(".part") || name.endsWith(".ytdl") || name.contains(".part-") || name.endsWith(".temp") || name.contains(".f") && name.substringBeforeLast('.').matches(Regex(".*\\.f\\d+$"))

    /** The running engine's real version. Asks the engine itself: the library's stored version is only set by its own updater, which the app never uses. */
    suspend fun version(context: Context): String? = try {
        ensureReady(context)
        runVersion(context)
    } catch (c: kotlinx.coroutines.CancellationException) { throw c
    } catch (e: Throwable) { null }

    private fun commonOptions(req: YoutubeDLRequest, cookiesFile: File?) {
        req.addOption("--socket-timeout", "30")
        req.addOption("--retries", "10")
        req.addOption("--fragment-retries", "10")
        req.addOption("--concurrent-fragments", "2")
        req.addOption("--no-mtime")
        if (cookiesFile != null && cookiesFile.isFile) req.addOption("--cookies", cookiesFile.absolutePath)
    }

    /** Maps yt-dlp's English error text to a [Kind] and a message a person can act on. */
    internal fun classify(e: Throwable): EngineException {
        if (e is EngineException) return e
        val raw = (e.message ?: e.toString())
        val t = raw.lowercase()
        fun ex(kind: Kind, msg: String) = EngineException(kind, msg, raw.takeLast(600))
        return when {
            "unsupported url" in t -> ex(Kind.UNSUPPORTED_URL, "هذا الرابط لا يحتوي فيديو يمكن قراءته. تأكد أنه رابط فيديو أو منشور فيه فيديو")
            "private" in t && ("video" in t || "account" in t || "post" in t) -> ex(Kind.PRIVATE, "هذا المحتوى خاص. سجّل الدخول بحسابك (إن كان لك حق المشاهدة) ثم أعد المحاولة")
            "login" in t || "log in" in t || "sign in" in t || "cookies" in t && "authentication" in t || "requiring login" in t ->
                ex(Kind.LOGIN_REQUIRED, "الموقع يطلب تسجيل الدخول لمشاهدة هذا الفيديو")
            "geo" in t && ("restrict" in t || "block" in t) || "not available in your country" in t -> ex(Kind.GEO_BLOCKED, "هذا الفيديو غير متاح في بلدك")
            "429" in t || "too many requests" in t -> ex(Kind.RATE_LIMITED, "الموقع رفض الطلبات مؤقتًا (كثرة طلبات). انتظر قليلًا ثم حاول")
            "video unavailable" in t || "has been removed" in t || "does not exist" in t || "404" in t || "no video could be found" in t || "no video formats" in t ->
                ex(Kind.UNAVAILABLE, "الفيديو غير متاح أو حُذف")
            "unable to download" in t || "timed out" in t || "connection" in t || "network is unreachable" in t || "temporary failure" in t || "ssl" in t ->
                ex(Kind.NETWORK, "مشكلة في الاتصال بالموقع")
            "unable to extract" in t || "nonetype" in t || "traceback" in t || "http error 403" in t || "http error 400" in t ->
                ex(Kind.ENGINE_BROKEN, "الموقع غيّر طريقته. حدّث المحرك من الإعدادات ثم أعد المحاولة")
            else -> ex(Kind.OTHER, "تعذّر قراءة الرابط")
        }
    }

    /** Network-type engine failures should be retried like any IO error (the .part is kept). */
    fun asIo(e: EngineException): IOException = IOException(e.message)
}

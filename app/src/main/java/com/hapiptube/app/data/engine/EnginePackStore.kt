package com.hapiptube.app.data.engine

import android.content.Context
import com.hapiptube.app.BuildConfig
import com.hapiptube.app.data.connectors.ConnectorVerifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Signed engine updates (Batch 7, ADR D-037). CI publishes `engine.json` (+ `.sig`) and the yt-dlp file as assets of a release
 * named "engine" in this repository. Nothing is installed unless ALL of these hold:
 *   1. the manifest's ECDSA signature verifies against the key shipped in the APK (assets/engine_pubkey.pem);
 *   2. its version is newer than the installed one (no downgrade by replaying an old signed manifest);
 *   3. the downloaded file has exactly the manifest's size and SHA-256;
 *   4. after installing, the engine really runs and reports that version - otherwise the previous file is put back.
 * The previous file is kept (one level) so the user can roll back by hand. Only the yt-dlp script is replaced, never the app.
 */
object EnginePackStore {

    enum class Kind { UPDATED, UP_TO_DATE, NOT_CONFIGURED, BUSY, NETWORK, REJECTED, FAILED, ROLLED_BACK, NO_ROLLBACK }

    data class Outcome(val kind: Kind, val message: String)

    private const val PREFS = "engine_pack"
    private const val MANIFEST = "engine.json"
    private const val FILE = "yt-dlp"
    private const val DAY = 24L * 60 * 60 * 1000
    private const val MAX_SMALL = 64L * 1024

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun dir(context: Context) = File(context.applicationContext.filesDir, "engine_pack").apply { mkdirs() }
    private fun goodCopy(context: Context) = File(dir(context), "yt-dlp.good")

    /** The version we installed ourselves, or null while the engine bundled in the APK is still the one in use. */
    fun installedVersion(context: Context): String? = prefs(context).getString("installed", null)

    /** A version we must not install again (it failed on this phone, or the user rolled back from it). Older ones are blocked too. */
    private fun blockedVersion(context: Context): String? = prefs(context).getString("blocked", null)
    private fun block(context: Context, version: String?) { if (version != null) prefs(context).edit().putString("blocked", version).apply() }

    fun hasRollback(context: Context): Boolean = goodCopy(context).isFile && goodCopy(context).length() > 0

    fun autoEnabled(context: Context): Boolean = prefs(context).getBoolean("auto", true)
    fun setAuto(context: Context, on: Boolean) { prefs(context).edit().putBoolean("auto", on).apply() }
    fun lastCheckMillis(context: Context): Long = prefs(context).getLong("last_check", 0L)

    private fun client() = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private fun get(client: OkHttpClient, url: String): ByteArray {
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val src = (r.body ?: throw IOException("empty")).source()
            // Manifest and signature are tiny: a huge body is an attack or a mistake, never read it whole.
            src.request(MAX_SMALL + 1)
            if (src.buffer.size > MAX_SMALL) throw IOException("too large")
            return src.readByteArray()
        }
    }

    /** Checks for a newer signed engine and installs it. Safe to call any time; never throws. */
    suspend fun update(context: Context): Outcome {
        val outcome = doUpdate(context)
        // One attempt a day whatever happened (a pack that fails on this phone must not be re-downloaded at every launch).
        // "Busy" and "not configured" do not count: they retry on the next launch.
        if (outcome.kind != Kind.BUSY && outcome.kind != Kind.NOT_CONFIGURED) {
            prefs(context).edit().putLong("last_check", System.currentTimeMillis()).apply()
        }
        return outcome
    }

    private suspend fun doUpdate(context: Context): Outcome = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val repo = BuildConfig.UPDATE_REPO
        val key = ConnectorVerifier.loadPublicKey(app, "engine_pubkey.pem")
        if (!com.hapiptube.app.data.update.UpdateLogic.isValidRepo(repo) || key == null) {
            return@withContext Outcome(Kind.NOT_CONFIGURED, "تحديث المحرك الموقّع غير مفعّل في هذا البناء بعد. المحرك المدمج يعمل كما هو")
        }
        try {
            val http = client()
            val base = "https://github.com/$repo/releases/download/engine/"
            val manifestBytes = try { get(http, base + MANIFEST) } catch (e: IOException) {
                return@withContext Outcome(Kind.NETWORK, "تعذّر الوصول لخادم التحديث. تأكد من الإنترنت وحاول لاحقًا")
            }
            val sig = String(get(http, "$base$MANIFEST.sig"), Charsets.UTF_8)
            if (!ConnectorVerifier.verify(key, manifestBytes, sig)) {
                return@withContext Outcome(Kind.REJECTED, "توقيع التحديث غير صحيح، تم تجاهله ولم يتغير شيء")
            }
            val manifest = EnginePack.parseManifest(manifestBytes)
            val current = installedVersion(app)
            if (!EnginePack.isNewer(manifest.version, current)) {
                return@withContext Outcome(Kind.UP_TO_DATE, "المحرك محدّث بالفعل (${current ?: manifest.version})")
            }
            blockedVersion(app)?.let { blocked ->
                if (EnginePack.compareVersions(manifest.version, blocked) <= 0) {
                    return@withContext Outcome(Kind.UP_TO_DATE, "لا توجد نسخة أحدث من التي رجعت عنها. ننتظر الإصدار القادم")
                }
            }

            // Download to a temp file, verify size + checksum BEFORE touching the engine.
            val tmp = File(dir(app), "yt-dlp.download")
            tmp.delete()
            http.newCall(Request.Builder().url(base + FILE).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                val body = r.body ?: throw IOException("empty")
                var total = 0L
                tmp.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            total += n
                            if (total > manifest.size) throw IOException("larger than announced")
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
            if (tmp.length() != manifest.size || EnginePack.sha256Hex(tmp) != manifest.sha256) {
                tmp.delete()
                return@withContext Outcome(Kind.REJECTED, "الملف المنزَّل لا يطابق التوقيع، تم تجاهله ولم يتغير شيء")
            }
            install(app, tmp, manifest)
        } catch (e: CancellationException) {
            throw e
        } catch (e: YtDlpEngine.EngineException) {
            Outcome(if (e.kind == YtDlpEngine.Kind.OTHER) Kind.BUSY else Kind.FAILED, e.message ?: "تعذّر التحديث")
        } catch (e: IOException) {
            Outcome(Kind.NETWORK, "انقطع الاتصال أثناء التحديث. لم يتغير شيء")
        } catch (e: Exception) {
            Outcome(Kind.FAILED, "تعذّر تحديث المحرك. لم يتغير شيء")
        }
    }

    /**
     * Replaces the engine file under the gate, checks it runs, and restores the previous file if anything goes wrong.
     * Runs to the end even if the screen that started it goes away (a half-finished swap must never be left behind).
     */
    private suspend fun install(context: Context, downloaded: File, manifest: EnginePack.Manifest): Outcome =
        withContext(NonCancellable) {
            YtDlpEngine.exclusive(context) {
                val target = YtDlpEngine.ytdlpFile(context)
                val good = goodCopy(context)

                // While the engine bundled in the APK is still the one in use there is no "installed" version; compare with what
                // the engine really reports, so an old validly-signed pack replayed by someone on the network is never accepted.
                if (installedVersion(context) == null) {
                    val running = YtDlpEngine.runVersion(context)
                    if (running != null && !EnginePack.isNewer(manifest.version, running)) {
                        downloaded.delete()
                        return@exclusive Outcome(Kind.UP_TO_DATE, "المحرك محدّث بالفعل ($running)")
                    }
                }

                var swapped = false
                try {
                    if (target.isFile) target.copyTo(good, overwrite = true)   // the file about to be replaced becomes the rollback copy
                    replaceFile(downloaded, target)
                    swapped = true
                    val reported = YtDlpEngine.runVersion(context)
                    check(reported == manifest.version) { "engine does not report the signed version" }
                    prefs(context).edit().putString("installed", manifest.version).putString("installed_sha", manifest.sha256).apply()
                    Outcome(Kind.UPDATED, "تم تحديث المحرك إلى ${manifest.version}")
                } catch (e: Throwable) {
                    // Not running / not what was signed / disk error: put the old file back and do not try this version again.
                    if ((swapped || !target.isFile) && good.isFile) runCatching { replaceFile(good, target) }
                    if (swapped) good.delete()
                    block(context, manifest.version)
                    Outcome(Kind.FAILED, "النسخة الجديدة لم تعمل على هذا الجهاز، أُعيدت النسخة السابقة")
                } finally {
                    downloaded.delete()
                }
            }
        }

    /** Goes back to the engine file kept before the last update. */
    suspend fun rollback(context: Context): Outcome = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val good = goodCopy(app)
        if (!hasRollback(app)) return@withContext Outcome(Kind.NO_ROLLBACK, "لا توجد نسخة سابقة محفوظة")
        val leaving = installedVersion(app)
        try {
            withContext(NonCancellable) { YtDlpEngine.exclusive(app) {
                val target = YtDlpEngine.ytdlpFile(app)
                val current = File(dir(app), "yt-dlp.current")
                if (target.isFile) target.copyTo(current, overwrite = true)
                replaceFile(good, target)
                val reported = YtDlpEngine.runVersion(app)
                if (reported == null) {
                    // The kept copy does not run either: undo.
                    if (current.isFile) replaceFile(current, target)
                    return@exclusive Outcome(Kind.FAILED, "تعذّرت العودة للنسخة السابقة، بقيت النسخة الحالية")
                }
                good.delete(); current.delete()
                prefs(app).edit().putString("installed", reported).remove("installed_sha").apply()
                block(app, leaving)   // the daily check must not quietly reinstall the version the user just left
                Outcome(Kind.ROLLED_BACK, "عدنا لنسخة المحرك السابقة ($reported)")
            } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: YtDlpEngine.EngineException) {
            Outcome(Kind.BUSY, e.message ?: "المحرك مشغول")
        } catch (e: Exception) {
            Outcome(Kind.FAILED, "تعذّرت العودة للنسخة السابقة")
        }
    }

    /**
     * Copies [from] to a temp name beside [to] and renames it over [to] (same folder = atomic rename), so the engine file is
     * never half-written.
     */
    private fun replaceFile(from: File, to: File) {
        val tmp = File(to.parentFile, to.name + ".new")
        from.copyTo(tmp, overwrite = true)
        if (!tmp.renameTo(to)) {
            to.delete()
            if (!tmp.renameTo(to)) throw IOException("could not replace engine file")
        }
    }

    /**
     * If the engine file on disk is no longer the one we installed (e.g. the library re-extracted its bundled yt-dlp after an app
     * update), forget the installed version so the next check can install again. Cheap: one file hash, no engine start.
     */
    private suspend fun reconcile(context: Context) = withContext(Dispatchers.IO) {
        val sha = prefs(context).getString("installed_sha", null) ?: return@withContext
        val file = YtDlpEngine.ytdlpFile(context)
        val same = try { file.isFile && EnginePack.sha256Hex(file) == sha } catch (e: Exception) { false }
        if (!same) prefs(context).edit().remove("installed").remove("installed_sha").remove("blocked").apply()
    }

    /** Automatic check at most once a day, only when the user left it on. Returns null when not due. Never throws. */
    suspend fun updateIfDue(context: Context): Outcome? {
        val app = context.applicationContext
        reconcile(app)
        if (!autoEnabled(app)) return null
        if (System.currentTimeMillis() - lastCheckMillis(app) < DAY) return null
        return try { update(app) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }
}

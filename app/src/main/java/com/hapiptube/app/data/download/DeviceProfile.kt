package com.hapiptube.app.data.download

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import com.hapiptube.app.BuildConfig
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.StreamOption
import org.json.JSONObject

/**
 * A real probe of what this phone can decode, run once when the app starts (D-041 / COVERAGE H9-11) and cached until the phone's
 * system build or the app version changes. It asks the codec list for each video codec, per height and for 30 / 60 fps,
 * and whether the capable decoder is hardware or software-only, plus the phone's memory.
 * The quality sheet uses it to label every quality "مناسبة لهاتفك" or "ربما غير مناسبة" with the reason.
 */
object DeviceProfile {

    enum class Fit { GOOD, SOFTWARE_ONLY, LOW_MEMORY, UNSUPPORTED }

    /** Highest standard height each codec reaches: [any decoder @30fps, hardware decoder @30fps, any @60fps, hardware @60fps]. */
    private class Caps(val values: IntArray)

    private class Profile(val video: Map<String, Caps>, val audio: Set<String>, val totalMemMb: Int, val lowRam: Boolean)

    private const val PREFS = "device_profile"
    private const val KEY_STAMP = "stamp"
    private const val KEY_JSON = "json"
    private val HEIGHTS = intArrayOf(144, 240, 360, 480, 720, 1080, 1440, 2160, 4320)
    private val VIDEO_MIMES = listOf("video/avc", "video/hevc", "video/x-vnd.on2.vp9", "video/x-vnd.on2.vp8", "video/av01")
    private val AUDIO_MIMES = listOf("audio/mp4a-latm", "audio/opus", "audio/vorbis", "audio/flac", "audio/mpeg")
    private const val LOW_MEMORY_MB_FOR_4K = 3000

    @Volatile private var profile: Profile? = null
    @Volatile private var appContext: Context? = null

    /** Remember the context; the probe itself runs from [ensure] (off the main thread) or lazily on first use. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Loads the cached probe, or runs it (a few milliseconds to a second) and stores it. Safe to call many times. */
    @Synchronized
    fun ensure(context: Context? = null): Boolean {
        if (profile != null) return true
        val ctx = (context ?: appContext)?.applicationContext ?: return false
        appContext = ctx
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stamp = "${Build.FINGERPRINT}|${BuildConfig.VERSION_CODE}"
        if (prefs.getString(KEY_STAMP, null) == stamp) {
            val cached = try { prefs.getString(KEY_JSON, null)?.let { decode(it) } } catch (e: Exception) { null }
            if (cached != null) { profile = cached; return true }
        }
        val fresh = try { probe(ctx) } catch (e: Exception) { return false }
        profile = fresh
        prefs.edit().putString(KEY_STAMP, stamp).putString(KEY_JSON, encode(fresh)).apply()
        return true
    }

    /** Verdict for one video stream. Unknown size or codec is never reported as a problem (same rule as before). */
    fun fit(stream: StreamOption): Fit {
        if (stream.height <= 0) return Fit.GOOD
        val mime = mimeForCodec(stream.codec, stream.fileExtension) ?: return Fit.GOOD
        if (!ensure()) return Fit.GOOD // no probe available (e.g. unit tests): do not claim anything
        val p = profile ?: return Fit.GOOD
        val caps = p.video[mime]?.values ?: return Fit.UNSUPPORTED
        val high = stream.fps > 30
        val any = if (high) caps[2] else caps[0]
        val hw = if (high) caps[3] else caps[1]
        return when {
            stream.height > any -> Fit.UNSUPPORTED
            stream.height > hw -> Fit.SOFTWARE_ONLY
            stream.height >= 2160 && (p.lowRam || p.totalMemMb in 1 until LOW_MEMORY_MB_FOR_4K) -> Fit.LOW_MEMORY
            else -> Fit.GOOD
        }
    }

    /** Old yes/no meaning kept for the planner: can the phone play it at all (software decoding counts). */
    fun canPlay(stream: StreamOption): Boolean = fit(stream) != Fit.UNSUPPORTED

    fun describe(fit: Fit): String = when (fit) {
        Fit.GOOD -> "مناسبة لهاتفك"
        Fit.SOFTWARE_ONLY -> "ربما غير مناسبة: هاتفك يفكّ هذا الترميز بالمعالج فقط وقد يتقطع"
        Fit.LOW_MEMORY -> "ربما غير مناسبة: ذاكرة هاتفك قليلة لهذه الدقة"
        Fit.UNSUPPORTED -> "ربما غير مناسبة: هاتفك لا يدعم هذه الدقة بهذا الترميز"
    }

    /** Short tag shown at the end of a quality row. */
    fun tag(fit: Fit): String = if (fit == Fit.GOOD) "مناسبة لهاتفك" else "ربما غير مناسبة"

    /** Audio formats (M4A/AAC, Opus, FLAC...) the phone can decode; MP3 is always playable. */
    fun audioFit(mime: String): Fit {
        if (!ensure()) return Fit.GOOD
        return if (profile?.audio?.contains(mime) == true) Fit.GOOD else Fit.UNSUPPORTED
    }

    /** One line for the "App health" screen. */
    fun summary(): String {
        if (!ensure()) return "لم يُفحص الجهاز بعد"
        val p = profile ?: return "لم يُفحص الجهاز بعد"
        fun h(mime: String, i: Int) = p.video[mime]?.values?.get(i) ?: 0
        fun show(mime: String, name: String): String {
            val hw = h(mime, 1); val any = h(mime, 0)
            return when {
                any == 0 -> "$name: غير مدعوم"
                hw >= any -> "$name حتى ${any}p"
                hw == 0 -> "$name حتى ${any}p (بالمعالج فقط)"
                else -> "$name حتى ${hw}p بالعتاد و${any}p بالمعالج"
            }
        }
        return listOf(
            show("video/avc", "H.264"), show("video/x-vnd.on2.vp9", "VP9"), show("video/av01", "AV1"), show("video/hevc", "HEVC")
        ).joinToString(" · ") + " · الذاكرة ${p.totalMemMb} ميجا"
    }

    // --- probe ---

    private fun probe(ctx: Context): Profile {
        val decoders: List<MediaCodecInfo> = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        } catch (e: Exception) {
            emptyList()
        }
        val video = HashMap<String, Caps>()
        for (mime in VIDEO_MIMES) {
            val values = IntArray(4)
            for (info in decoders) {
                if (info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) continue
                val vc = try { info.getCapabilitiesForType(mime).videoCapabilities } catch (e: Exception) { null } ?: continue
                val hardware = isHardware(info)
                for (height in HEIGHTS) {
                    val width = (height * 16 / 9 + 1) and 1.inv()
                    val ok30 = try { vc.areSizeAndRateSupported(width, height, 30.0) } catch (e: Exception) { false }
                    val ok60 = try { vc.areSizeAndRateSupported(width, height, 60.0) } catch (e: Exception) { false }
                    if (ok30) { values[0] = maxOf(values[0], height); if (hardware) values[1] = maxOf(values[1], height) }
                    if (ok60) { values[2] = maxOf(values[2], height); if (hardware) values[3] = maxOf(values[3], height) }
                }
            }
            if (values.any { it > 0 }) video[mime] = Caps(values)
        }
        val audio = AUDIO_MIMES.filter { m -> decoders.any { d -> d.supportedTypes.any { it.equals(m, ignoreCase = true) } } }.toSet()
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        return Profile(video, audio, (mem.totalMem / (1024 * 1024)).toInt(), am?.isLowRamDevice == true)
    }

    private fun isHardware(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated && !info.isSoftwareOnly
        val n = info.name.lowercase()
        return !(n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.startsWith("c2.google.") || n.contains(".sw."))
    }

    private fun mimeForCodec(codec: String?, ext: String): String? {
        val c = codec?.lowercase().orEmpty()
        return when {
            c.startsWith("avc") -> "video/avc"
            c.startsWith("vp09") || c.startsWith("vp9") -> "video/x-vnd.on2.vp9"
            c.startsWith("vp8") -> "video/x-vnd.on2.vp8"
            c.startsWith("av01") -> "video/av01"
            c.startsWith("hev") || c.startsWith("hvc") -> "video/hevc"
            c.isEmpty() && ext == "mp4" -> "video/avc"
            else -> null
        }
    }

    private fun encode(p: Profile): String {
        val o = JSONObject()
        val v = JSONObject()
        p.video.forEach { (k, c) -> v.put(k, org.json.JSONArray(c.values.toList())) }
        o.put("video", v)
        o.put("audio", org.json.JSONArray(p.audio.toList()))
        o.put("mem", p.totalMemMb)
        o.put("lowRam", p.lowRam)
        return o.toString()
    }

    private fun decode(json: String): Profile {
        val o = JSONObject(json)
        val v = o.getJSONObject("video")
        val video = HashMap<String, Caps>()
        for (k in v.keys()) {
            val a = v.getJSONArray(k)
            video[k] = Caps(IntArray(4) { i -> a.getInt(i) })
        }
        val a = o.getJSONArray("audio")
        val audio = (0 until a.length()).map { a.getString(it) }.toSet()
        return Profile(video, audio, o.getInt("mem"), o.getBoolean("lowRam"))
    }
}

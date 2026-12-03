package com.hapiptube.app.data.download

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import com.hapiptube.app.data.extractor.MediaExtractorAdapter.StreamOption

/** Asks the phone's own codec list whether it can play a stream (drives the "يناسب هاتفك" badge). */
object DeviceCapabilities {

    private val decoders: List<MediaCodecInfo> by lazy {
        try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun canPlay(stream: StreamOption): Boolean {
        if (stream.height <= 0) return true // size unknown (finished file from a connector / browser): do not hide it
        val mime = mimeForCodec(stream.codec, stream.fileExtension) ?: return true // unknown codec: do not hide it
        val width = ((stream.height * 16L / 9L).toInt() + 1) and 1.inv()
        for (info in decoders) {
            if (info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) continue
            val video: MediaCodecInfo.VideoCapabilities = (try {
                info.getCapabilitiesForType(mime).videoCapabilities
            } catch (e: Exception) {
                null
            }) ?: continue
            val ok = if (stream.fps > 0) video.areSizeAndRateSupported(width, stream.height, stream.fps.toDouble())
            else video.isSizeSupported(width, stream.height)
            if (ok) return true
        }
        return false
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
}

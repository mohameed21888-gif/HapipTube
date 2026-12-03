package com.hapiptube.app.data.extractor

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes the first audio track of a media file to raw 16-bit little-endian PCM, using only
 * Android's built-in MediaExtractor/MediaCodec — no external library, no cost. This is the "free"
 * half of the MP3 pipeline; LameMp3EncoderAdapter is the other half (see that file for why we're
 * not using ffmpeg-kit-maintained's paid tier for this).
 *
 * [onPcmChunk] is called with each decoded chunk as it becomes available, so the caller (the LAME
 * encoder) can stream-encode rather than holding a whole song in memory. The [AudioFormatInfo]
 * passed with every chunk is the decoder's REAL output format, not the container's claim: for
 * HE-AAC (SBR) the decoder outputs double the sample rate the track header reports, so trusting
 * the header would produce an MP3 playing at the wrong speed.
 */
class PcmAudioDecoder {

    data class AudioFormatInfo(val sampleRateHz: Int, val channelCount: Int)

    @Throws(AudioEncoderAdapter.EncodingFailedException::class)
    fun decode(sourceFile: File, onPcmChunk: (ByteArray, AudioFormatInfo) -> Unit) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(sourceFile.absolutePath)
        } catch (e: Exception) {
            extractor.release()
            throw AudioEncoderAdapter.EncodingFailedException("تعذّر فتح الملف الصوتي/المرئي المصدر", e)
        }

        val audioTrackIndex = (0 until extractor.trackCount).firstOrNull { i ->
            extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run {
            extractor.release()
            throw AudioEncoderAdapter.EncodingFailedException("الملف المصدر لا يحتوي مسار صوت")
        }

        extractor.selectTrack(audioTrackIndex)
        val format = extractor.getTrackFormat(audioTrackIndex)
        val mime = format.getString(MediaFormat.KEY_MIME)!!

        val initialInfo = try {
            AudioFormatInfo(
                sampleRateHz = format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            )
        } catch (e: Exception) {
            extractor.release()
            throw AudioEncoderAdapter.EncodingFailedException("بيانات الصوت ناقصة في الملف المصدر", e)
        }

        val codec = try {
            MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
        } catch (e: Exception) {
            extractor.release()
            throw AudioEncoderAdapter.EncodingFailedException("تعذّر إنشاء فك ترميز للصوت ($mime)", e)
        }

        try {
            runDecodeLoop(extractor, codec, initialInfo, onPcmChunk)
        } finally {
            // stop() throws IllegalStateException if the codec already errored out; cleanup must
            // never mask the original failure.
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { extractor.release() }
        }
    }

    private fun runDecodeLoop(
        extractor: MediaExtractor,
        codec: MediaCodec,
        initialInfo: AudioFormatInfo,
        onPcmChunk: (ByteArray, AudioFormatInfo) -> Unit
    ) {
        val bufferInfo = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var currentInfo = initialInfo
        var floatPcm = false
        // 10ms is a safe short timeout for a synchronous drain loop — long enough to avoid busy-spinning,
        // short enough that a stalled codec doesn't stall the whole download pipeline unnoticed.
        val timeoutUs = 10_000L
        // After the input is fully queued the codec must produce its remaining output (or EOS) quickly;
        // ~5s of consecutive empty polls means it is stuck, so fail instead of hanging the worker forever.
        val maxIdlePollsAfterInput = 500
        var idlePolls = 0

        while (!outputDone) {
            if (!inputDone) {
                val inputIndex = codec.dequeueInputBuffer(timeoutUs)
                if (inputIndex >= 0) {
                    val inputBuffer: ByteBuffer = codec.getInputBuffer(inputIndex)
                        ?: throw AudioEncoderAdapter.EncodingFailedException("input buffer فاضي من فك الترميز")
                    val sampleSize = extractor.readSampleData(inputBuffer, 0)
                    if (sampleSize < 0) {
                        codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val outputIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                outputIndex >= 0 -> {
                    idlePolls = 0
                    if (bufferInfo.size > 0) {
                        val outputBuffer: ByteBuffer = codec.getOutputBuffer(outputIndex)
                            ?: throw AudioEncoderAdapter.EncodingFailedException("output buffer فاضي من فك الترميز")
                        // Honour offset/size explicitly instead of assuming the buffer starts at 0.
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        val raw = ByteArray(bufferInfo.size)
                        outputBuffer.get(raw)
                        onPcmChunk(if (floatPcm) floatToPcm16(raw) else raw, currentInfo)
                    }
                    codec.releaseOutputBuffer(outputIndex, false)
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                    }
                }

                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    idlePolls = 0
                    val out = codec.outputFormat
                    currentInfo = AudioFormatInfo(
                        sampleRateHz = out.getIntegerOrNull(MediaFormat.KEY_SAMPLE_RATE) ?: currentInfo.sampleRateHz,
                        channelCount = out.getIntegerOrNull(MediaFormat.KEY_CHANNEL_COUNT) ?: currentInfo.channelCount
                    )
                    // KEY_PCM_ENCODING is absent on older devices (= 16-bit). Only 16-bit and float
                    // are handled; anything else would be misread as noise, so it is rejected loudly.
                    // (KEY_PCM_ENCODING itself only exists from API 24; minSdk here is 23.)
                    val pcmEncoding = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        out.getIntegerOrNull(MediaFormat.KEY_PCM_ENCODING)
                    } else {
                        null
                    }
                    when (pcmEncoding ?: AudioFormat.ENCODING_PCM_16BIT) {
                        AudioFormat.ENCODING_PCM_16BIT -> floatPcm = false
                        AudioFormat.ENCODING_PCM_FLOAT -> floatPcm = true
                        else -> throw AudioEncoderAdapter.EncodingFailedException("صيغة PCM غير مدعومة من فك الترميز")
                    }
                }

                // INFO_TRY_AGAIN_LATER: nothing ready yet — poll again. INFO_OUTPUT_BUFFERS_CHANGED is
                // deprecated and irrelevant (we use getOutputBuffer(index), not the buffer array).
                else -> if (inputDone && ++idlePolls > maxIdlePollsAfterInput) {
                    throw AudioEncoderAdapter.EncodingFailedException("فك الترميز توقّف عن الاستجابة")
                }
            }
        }
    }

    private fun MediaFormat.getIntegerOrNull(key: String): Int? =
        if (containsKey(key)) getInteger(key) else null

    /** Converts little-endian 32-bit float samples (-1..1) to 16-bit little-endian PCM. */
    private fun floatToPcm16(floatBytes: ByteArray): ByteArray {
        val input = ByteBuffer.wrap(floatBytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val out = ByteBuffer.allocate(input.remaining() * 2).order(ByteOrder.LITTLE_ENDIAN)
        while (input.hasRemaining()) {
            val sample = (input.get().coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
            out.putShort(sample)
        }
        return out.array()
    }
}

package com.hapiptube.app.data.extractor

import com.naman14.androidlame.AndroidLame
import com.naman14.androidlame.LameBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException

/**
 * D-010 (audio encoder choice): LAME via TAndroidLame, not ffmpeg-kit-maintained. Reason: that
 * fork's free tier is decode + remux + Opus/Vorbis/Speex only — MP3 encoding specifically sits
 * behind its paid tier. LAME is a standalone, free MP3 encoder, so this gets the exact format the
 * user asked for with no payment and a smaller dependency than all of FFmpegKit for one feature.
 *
 * Licensing note (verified against the library's own source headers, TRACKING 2026-11-29): the LAME
 * core is LGPL, but the TAndroidLame *wrapper* is GPLv3. That is compatible with NewPipeExtractor
 * (also GPLv3) — but it means the whole app is GPLv3 for anyone it is handed to (family/friends):
 * they are entitled to the source. Not a blocker for D-006 distribution, just a fact to keep.
 *
 * API facts verified from the library source (not guessed): the public methods are
 * `encode(left, right, samplesPerChannel, buf)`, `encodeBufferInterLeaved(pcm, samplesPerChannel, buf)`
 * (capital L), `flush(buf)` and `close()`. `LameBuilder.setOutChannels` actually sets the number of
 * INPUT channels (the JNI passes it to lame_set_num_channels), so mono input must use the
 * non-interleaved `encode` — the interleaved entry point always strides by 2.
 *
 * Concurrency (verified in AndroidLame.c): the JNI layer keeps ONE process-wide `lame_global_flags *glf`,
 * and every native method is static. Two MP3 encodes at the same time would overwrite each other's
 * encoder state, so all encoding in the process is serialized through [encodeLock]. This matters from
 * Phase 4 on (parallel batch downloads): downloads can overlap, MP3 encoding cannot.
 */
class LameMp3EncoderAdapter(
    private val bitrateKbps: Int = 128
) : AudioEncoderAdapter {

    override suspend fun extractToMp3(sourceMediaFile: File, destinationMp3File: File) {
        encodeLock.withLock { encodeLocked(sourceMediaFile, destinationMp3File) }
    }

    private suspend fun encodeLocked(sourceMediaFile: File, destinationMp3File: File) {
        withContext(Dispatchers.IO) {
            val decoder = PcmAudioDecoder()
            var lame: AndroidLame? = null
            var activeFormat: PcmAudioDecoder.AudioFormatInfo? = null
            var mp3Buffer = ByteArray(0)

            try {
                FileOutputStream(destinationMp3File).use { out ->
                    decoder.decode(sourceMediaFile) { pcmChunk, formatInfo ->
                        if (lame == null) {
                            if (formatInfo.channelCount !in 1..2) {
                                throw AudioEncoderAdapter.EncodingFailedException(
                                    "عدد قنوات الصوت (${formatInfo.channelCount}) غير مدعوم في ترميز MP3"
                                )
                            }
                            lame = LameBuilder()
                                .setInSampleRate(formatInfo.sampleRateHz)
                                .setOutChannels(formatInfo.channelCount)
                                .setOutBitrate(bitrateKbps)
                                .build()
                            activeFormat = formatInfo
                        } else if (formatInfo != activeFormat) {
                            throw AudioEncoderAdapter.EncodingFailedException("تغيّر تنسيق الصوت أثناء الترميز")
                        }
                        val encoder = lame!!

                        val shorts = toShortArray(pcmChunk)
                        val samplesPerChannel = shorts.size / formatInfo.channelCount

                        // LAME's documented worst case: 1.25 * samples-per-channel + 7200 bytes.
                        // Sized per chunk (chunks are not guaranteed to be equal) and only ever grown.
                        val required = (samplesPerChannel * 5 / 4) + 7200
                        if (mp3Buffer.size < required) mp3Buffer = ByteArray(required)

                        val written = if (formatInfo.channelCount == 2) {
                            encoder.encodeBufferInterLeaved(shorts, samplesPerChannel, mp3Buffer)
                        } else {
                            // Mono: the right-channel argument is ignored by LAME for 1-channel input.
                            encoder.encode(shorts, shorts, samplesPerChannel, mp3Buffer)
                        }
                        if (written < 0) {
                            throw AudioEncoderAdapter.EncodingFailedException("LAME رجّع كود خطأ ($written)")
                        }
                        if (written > 0) out.write(mp3Buffer, 0, written)
                    }

                    lame?.let {
                        val flushed = it.flush(mp3Buffer)
                        if (flushed > 0) out.write(mp3Buffer, 0, flushed)
                    }
                }
                if (lame == null) {
                    throw AudioEncoderAdapter.EncodingFailedException("الملف المصدر لا يحتوي بيانات صوت قابلة للترميز")
                }
            } catch (e: AudioEncoderAdapter.EncodingFailedException) {
                destinationMp3File.delete()
                throw e
            } catch (e: CancellationException) {
                destinationMp3File.delete()
                throw e
            } catch (e: LinkageError) {
                // UnsatisfiedLinkError / NoClassDefFoundError / ExceptionInInitializerError: the native LAME library could not
                // be loaded on this device (missing ABI, 16 KB page size...). These are Errors, not Exceptions, so without
                // this branch the whole app would crash on the first MP3.
                destinationMp3File.delete()
                throw AudioEncoderAdapter.EncodingFailedException("مكتبة MP3 الأصلية غير متاحة على هذا الجهاز", e)
            } catch (e: Exception) {
                destinationMp3File.delete()
                throw AudioEncoderAdapter.EncodingFailedException("فشل ترميز MP3 أثناء المعالجة", e)
            } finally {
                lame?.close()
            }
        }
    }

    private companion object {
        val encodeLock = Mutex()
    }

    private fun toShortArray(bytes: ByteArray): ShortArray {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val shorts = ShortArray(buffer.remaining())
        buffer.get(shorts)
        return shorts
    }
}

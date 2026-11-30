package com.hapiptube.app.data.extractor

import java.io.File

/**
 * Isolation boundary for audio encoding (HapipTube_SKILL.md §5), mirroring MediaExtractorAdapter.
 * Nothing outside this package calls LAME/MediaCodec directly.
 */
interface AudioEncoderAdapter {
    /**
     * Decodes the audio track of [sourceMediaFile] and encodes it to a standalone MP3 file at
     * [destinationMp3File]. Overwrites destination if it already exists.
     */
    suspend fun extractToMp3(sourceMediaFile: File, destinationMp3File: File)

    class EncodingFailedException(message: String, cause: Throwable? = null) : Exception(message, cause)
}

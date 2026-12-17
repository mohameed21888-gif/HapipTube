package com.hapiptube.app.data.download

import com.hapiptube.app.data.extractor.MediaExtractorAdapter.StreamOption

/** Kept as the planner's "can this phone play it" hook; the real probe lives in [DeviceProfile]. */
object DeviceCapabilities {
    fun canPlay(stream: StreamOption): Boolean = DeviceProfile.canPlay(stream)
}

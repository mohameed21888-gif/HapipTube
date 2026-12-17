package com.hapiptube.app

import android.app.Application
import com.hapiptube.app.data.extractor.NewPipeDownloaderImpl
import org.schabi.newpipe.extractor.NewPipe

class HapipTubeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        com.hapiptube.app.health.CrashLog.install(this) // keeps the last crash on the phone only (App health)
        // NewPipeExtractor candidate (D-009, Phase 2 POC) — chosen engine wired here.
        // If the POC results below favor yt-dlp instead, this line is what moves, nothing else:
        // that is the whole point of keeping every extractor call behind MediaExtractorAdapter.
        // Content country = Egypt: search / trending favour what Egyptians watch. Language stays the default so video titles
        // (and the file names built from them) are the originals, not YouTube's auto-translations.
        NewPipe.init(
            NewPipeDownloaderImpl(),
            org.schabi.newpipe.extractor.localization.Localization.DEFAULT,
            org.schabi.newpipe.extractor.localization.ContentCountry("EG")
        )
        // Channels exist before any download starts, so the foreground service always has a proper notification to show
        // (without one Android shows its own generic "running in the background" text).
        com.hapiptube.app.data.download.DownloadNotifications.ensureChannel(this)
        // Real probe of what this phone can decode (cached afterwards); off the main thread so start-up is not delayed.
        com.hapiptube.app.data.download.DeviceProfile.init(this)
        Thread { com.hapiptube.app.data.download.DeviceProfile.ensure() }.start()
    }
}

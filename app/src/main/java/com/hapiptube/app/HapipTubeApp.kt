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
        NewPipe.init(NewPipeDownloaderImpl())
    }
}

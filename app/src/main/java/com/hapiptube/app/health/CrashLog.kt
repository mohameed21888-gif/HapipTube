package com.hapiptube.app.health

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Records the last crash on the phone only (D-016 item 15: self error report). Nothing is sent anywhere: the text is
 * shown in Settings > App health, and the user decides whether to share it. Only the most recent crash is kept.
 */
object CrashLog {
    private const val MAX_CHARS = 6000

    private fun file(context: Context) = File(context.applicationContext.filesDir, "last_crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                file(app).writeText("time=${System.currentTimeMillis()} thread=${thread.name}\n$sw".take(MAX_CHARS), Charsets.UTF_8)
            } catch (e: Throwable) {
                // Logging must never hide the real crash.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun last(context: Context): String? = file(context).takeIf { it.exists() }?.readText(Charsets.UTF_8)

    fun clear(context: Context) { file(context).delete() }
}

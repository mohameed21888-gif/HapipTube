package com.hapiptube.app.ui.components

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import java.util.Locale

/** 1536 -> "1.5 KB", 5_300_000 -> "5.1 MB", 2_000_000_000 -> "1.86 GB". Latin digits on purpose (aligned columns, no mixed digits). */
fun formatBytes(bytes: Long): String {
    val b = bytes.coerceAtLeast(0)
    if (b < 1024) return "$b B"
    val kb = b / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

fun formatSpeed(bytesPerSecond: Long): String = formatBytes(bytesPerSecond) + "/s"

fun formatEta(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return when {
        s < 60 -> "$s ث"
        s < 3600 -> "${s / 60} د ${s % 60} ث"
        else -> "${s / 3600} س ${(s % 3600) / 60} د"
    }
}

private class SpeedState { var lastBytes = 0L; var lastAt = 0L; var ema = 0.0 }

/**
 * Live download speed in bytes/second, computed from how fast [bytes] grows (the worker saves progress about every
 * 700 ms). Smoothed so the number does not jump, and it falls back to 0 when nothing arrives for 3 seconds.
 */
@Composable
fun rememberSpeedBps(bytes: Long, active: Boolean): Long {
    val state = remember { SpeedState() }
    var speed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(bytes, active) {
        if (!active) {
            state.lastAt = 0L; state.ema = 0.0; speed = 0L
            return@LaunchedEffect
        }
        val now = SystemClock.elapsedRealtime()
        if (state.lastAt != 0L && now > state.lastAt && bytes >= state.lastBytes) {
            val instant = (bytes - state.lastBytes) * 1000.0 / (now - state.lastAt)
            state.ema = if (state.ema == 0.0) instant else state.ema * 0.7 + instant * 0.3
            speed = state.ema.toLong()
        }
        state.lastBytes = bytes
        state.lastAt = now
        delay(3000)
        state.ema = 0.0
        speed = 0L
    }
    return speed
}

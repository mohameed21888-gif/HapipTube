package com.hapiptube.app.data.download

/**
 * Smooth download speed and time-left from byte counts (Batch 4). Speed is measured over the last [windowMs] so one slow
 * or fast chunk does not make the number jump; ETA is derived from it. Pure logic (no Android) so it can be unit-tested.
 */
class SpeedMeter(private val windowMs: Long = 6_000L) {
    private val times = ArrayDeque<Long>()
    private val bytes = ArrayDeque<Long>()

    /** Records that [done] bytes are on disk at [nowMs]. A smaller value than before (restart) clears the history. */
    fun add(nowMs: Long, done: Long) {
        if (bytes.isNotEmpty() && done < bytes.last()) { times.clear(); bytes.clear() }
        times.addLast(nowMs); bytes.addLast(done)
        while (times.size > 2 && nowMs - times.first() > windowMs) { times.removeFirst(); bytes.removeFirst() }
    }

    /** Bytes per second, or null until there are two samples at least 500 ms apart. */
    fun bytesPerSecond(): Long? {
        if (times.size < 2) return null
        val dt = times.last() - times.first()
        if (dt < 500L) return null
        val db = bytes.last() - bytes.first()
        return if (db <= 0) 0L else db * 1000L / dt
    }

    /** Seconds left, or null when the total or the speed is unknown / zero. */
    fun etaSeconds(done: Long, total: Long?): Long? {
        val speed = bytesPerSecond() ?: return null
        if (total == null || total <= 0 || speed <= 0) return null
        return ((total - done).coerceAtLeast(0) + speed - 1) / speed
    }
}

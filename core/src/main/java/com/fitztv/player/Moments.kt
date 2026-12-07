package com.fitztv.player

/** Key moments (scoring plays) as wall-clock times, mapped onto a catch-up ("From start") stream. */
object Moments {
    /** Seconds of build-up kept before the play when jumping to it. */
    const val LEAD_MS = 8_000L

    /** Marker positions (0..1) along a stream that starts at [archiveStartMs] and is [durationMs] long. */
    fun fractions(moments: List<Long>, archiveStartMs: Long, durationMs: Long): List<Float> =
        if (durationMs <= 0) emptyList()
        else moments.map { (it - archiveStartMs).toFloat() / durationMs }.filter { it in 0f..1f }

    /** Wall-clock time to seek to for the next (or previous) moment after [currentWallMs], or null if none. */
    fun target(moments: List<Long>, currentWallMs: Long, forward: Boolean): Long? {
        val starts = moments.map { it - LEAD_MS }.sorted()
        // 1 s of slack so repeated presses always advance.
        return if (forward) starts.firstOrNull { it > currentWallMs + 1_000 } else starts.lastOrNull { it < currentWallMs - 3_000 }
    }
}

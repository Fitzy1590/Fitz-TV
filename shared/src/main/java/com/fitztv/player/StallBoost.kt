package com.fitztv.player

/**
 * For five minutes after a stall, keep downloading until the buffer is at its maximum instead of
 * letting it drain to the refill mark first. Never past the byte cap.
 */
class StallBoost(private val maxMs: Long, private val capBytes: Int, private val now: () -> Long = System::currentTimeMillis) {
    @Volatile private var until = 0L
    fun stalled() { until = now() + 5 * 60_000L }
    fun reset() { until = 0L }
    fun keepFilling(bufferedMs: Long, bytes: Int): Boolean = now() < until && bufferedMs < maxMs && bytes < capBytes
}

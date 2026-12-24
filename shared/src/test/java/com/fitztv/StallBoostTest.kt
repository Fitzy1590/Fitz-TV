package com.fitztv

import com.fitztv.player.StallBoost
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StallBoostTest {
    @Test fun fillsToTheMaximumForFiveMinutesAfterAStall() {
        var time = 1_000L
        val boost = StallBoost(maxMs = 40_000, capBytes = 100) { time }
        assertFalse(boost.keepFilling(20_000, 10))   // no stall yet
        boost.stalled()
        assertTrue(boost.keepFilling(20_000, 10))
        assertFalse(boost.keepFilling(40_000, 10))   // full
        assertFalse(boost.keepFilling(20_000, 100))  // memory cap
        time += 5 * 60_000
        assertFalse(boost.keepFilling(20_000, 10))
        boost.stalled(); boost.reset()
        assertFalse(boost.keepFilling(20_000, 10))
    }
}

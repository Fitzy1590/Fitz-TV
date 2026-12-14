package com.fitztv

import com.fitztv.ui.components.Fmt
import org.junit.Assert.assertEquals
import org.junit.Test

class CountdownTest {
    @Test fun formats() {
        val now = 1_000_000_000L
        assertEquals("now", Fmt.countdown(now - 1, now))
        assertEquals("in 12 m", Fmt.countdown(now + 12 * 60_000L, now))
        assertEquals("in 1 h 45 m", Fmt.countdown(now + 105 * 60_000L, now))
        assertEquals("", Fmt.countdown(now + 25 * 3_600_000L, now))
    }
}

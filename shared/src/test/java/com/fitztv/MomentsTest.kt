package com.fitztv

import com.fitztv.player.Moments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MomentsTest {
    private val m = listOf(100_000L, 400_000L, 900_000L)

    @Test fun fractionsDropOutOfRange() {
        val f = Moments.fractions(m, 0, 500_000)
        assertEquals(listOf(0.2f, 0.8f), f)
        assertEquals(emptyList<Float>(), Moments.fractions(m, 0, 0))
    }
    @Test fun nextAndPrevious() {
        assertEquals(100_000L - Moments.LEAD_MS, Moments.target(m, 0, true))
        assertEquals(400_000L - Moments.LEAD_MS, Moments.target(m, 100_000L - Moments.LEAD_MS, true))
        assertNull(Moments.target(m, 900_000, true))
        assertEquals(400_000L - Moments.LEAD_MS, Moments.target(m, 900_000L - Moments.LEAD_MS, false))
        assertNull(Moments.target(m, 50_000, false))
    }
}

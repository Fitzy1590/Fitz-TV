package com.fitztv

import com.fitztv.player.StreamTuning
import org.junit.Assert.assertEquals
import org.junit.Test

class StartBufferTest {
    @Test fun normalStreamsStartAfter500msAndTroubledOnesWaitLonger() {
        assertEquals(listOf(500, 2_500, 4_000, 6_000), (0..StreamTuning.MAX_LEVEL).map { StreamTuning(level = it).startMs })
    }
}

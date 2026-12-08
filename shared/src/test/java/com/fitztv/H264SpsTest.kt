package com.fitztv

import com.fitztv.data.H264Sps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class H264SpsTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // x264 1920x1080 High profile SPS (cropped from 1088): NAL header 67 then payload.
    @Test fun reads1080pHigh() {
        val b = hex("6764002aacd940780227e5c05a808080a0000003002000000c9e30")
        val sps = H264Sps.parse(b, 1, b.size)!!
        assertEquals(1080, sps.height)
        assertTrue(sps.frameMbsOnly)
    }

    @Test fun garbageIsNull() { assertEquals(null, H264Sps.parse(ByteArray(4), 0, 4)) }
}

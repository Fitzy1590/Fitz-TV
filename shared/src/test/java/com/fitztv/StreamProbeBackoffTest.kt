package com.fitztv

import com.fitztv.data.Channel
import com.fitztv.data.StreamProbe
import com.fitztv.platform.KeyValueStore
import com.fitztv.platform.Platform
import com.fitztv.sports.Sport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.nio.file.Files

class StreamProbeBackoffTest {
    private val platform = object : Platform {
        override val filesDir: File = Files.createTempDirectory("probe").toFile()
        override fun prefs(name: String) = object : KeyValueStore {
            override fun getString(key: String): String? = null
            override fun putString(key: String, value: String) {}
        }
        override fun openAsset(name: String): InputStream? = null
    }

    private fun channel(url: String) = Channel("c1", "s", "ESPN", "Sports", null, url, null, Sport.NBA, 2, "espn")

    @Test fun unansweredStreamIsNotRemeasuredRightAway() {
        val probe = StreamProbe(platform)
        // Port 1 on loopback refuses the connection at once.
        val c = channel("http://127.0.0.1:1/live/stream.ts")
        assertTrue(probe.needsProbe(c))
        probe.probeOne(c, "test")
        assertFalse(probe.needsProbe(c))
    }
}

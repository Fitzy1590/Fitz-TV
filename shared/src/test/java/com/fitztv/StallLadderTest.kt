package com.fitztv

import com.fitztv.data.Channel
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import com.fitztv.platform.KeyValueStore
import com.fitztv.platform.Platform
import com.fitztv.player.*
import com.fitztv.sports.Sport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/** Real time (about 22 s): the hold uses delays and the watchdog runs off the wall clock. */
class StallLadderTest {
    private val platform = object : Platform {
        override val filesDir: File = Files.createTempDirectory("stall").toFile()
        override fun prefs(name: String) = object : KeyValueStore {
            override fun getString(key: String): String? = null
            override fun putString(key: String, value: String) {}
        }
        override fun openAsset(name: String): InputStream? = null
    }

    private class FakeEngine(val callback: EngineCallback) : PlaybackEngine {
        override val name = "fake"
        var url = ""
        var paused = false
        private var pos = 0L
        override fun play(url: String) { this.url = url; paused = false; callback.onPlaying(); callback.onFirstFrame() }
        fun stall() { callback.onBuffering(true); callback.onBuffering(false) }
        override fun positionMs() = pos++
        override fun reconnect() {}
        override fun lowerQuality() = false
        override fun restoreQuality() {}
        override fun release() {}
        override fun pause() { paused = true }
        override fun resume() { paused = false }
        override fun seekTo(positionMs: Long) = false
        override fun seekToLive() {}
        override fun timeline() = Timeline()
        override fun setVolume(volume: Float) {}
    }

    @Test fun holdsTwiceThenSwitchesOnTheThirdStall() = runBlocking {
        lateinit var engine: FakeEngine
        val host = object : EngineHost {
            override fun createEngine(vlc: Boolean, settings: com.fitztv.data.AppSettings, callback: EngineCallback, multiview: Boolean, tuning: StreamTuning) =
                FakeEngine(callback).also { engine = it }
        }
        val settings = SettingsStore(platform)
        val scope = CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
        val controller = PlaybackController(host, Repository(platform, settings), settings, scope, multiview = true)
        val list = listOf("first", "second").map { Channel(it, "s", "$it 4K", "Sports", null, "http://x/$it", null, Sport.NBA, 4, it) }
        controller.play(list[0], list)
        for (hold in listOf(3_000L, 5_000L)) {
            engine.stall()
            delay(hold - 1_000)
            assertTrue(engine.paused)
            delay(2_000)
            assertFalse(engine.paused)
            assertEquals("http://x/first", engine.url)
        }
        engine.stall()
        delay(9_000)
        assertEquals("http://x/first", engine.url)
        delay(2_000)
        assertEquals("http://x/second", engine.url)
        assertFalse(engine.paused)
        controller.release(); scope.cancel()
    }
}

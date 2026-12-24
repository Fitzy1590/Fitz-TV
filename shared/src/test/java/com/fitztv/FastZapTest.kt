package com.fitztv

import com.fitztv.data.AppSettings
import com.fitztv.data.Channel
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import com.fitztv.platform.KeyValueStore
import com.fitztv.platform.Platform
import com.fitztv.player.*
import com.fitztv.sports.Sport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/** Real time (about 22 s): the warm player starts off the watchdog's wall clock. */
class FastZapTest {
    private val platform = object : Platform {
        override val filesDir: File = Files.createTempDirectory("zap").toFile()
        override fun prefs(name: String) = object : KeyValueStore {
            override fun getString(key: String): String? = null
            override fun putString(key: String, value: String) {}
        }
        override fun openAsset(name: String): InputStream? = null
    }

    private class FakeEngine(val callback: EngineCallback) : PlaybackEngine {
        override val name = "fake"
        val urls = mutableListOf<String>()
        var level = 1f
        var released = false
        private var pos = 0L
        override fun play(url: String) { urls += url; callback.onPlaying(); callback.onFirstFrame() }
        override fun positionMs() = pos++
        override fun reconnect() {}
        override fun lowerQuality() = false
        override fun restoreQuality() {}
        override fun release() { released = true }
        override fun pause() {}
        override fun resume() {}
        override fun seekTo(positionMs: Long) = false
        override fun seekToLive() {}
        override fun timeline() = Timeline()
        override fun setVolume(volume: Float) { level = volume }
    }

    private val list = listOf("one", "two", "three").map { Channel(it, "s", it, "Sports", null, "http://x/$it", null, Sport.NBA, 4, it) }

    private fun run(spare: Boolean, check: (PlaybackController, List<FakeEngine>) -> Unit) = runBlocking {
        val engines = mutableListOf<FakeEngine>()
        val host = object : EngineHost {
            override val canWarm = true
            override fun createEngine(vlc: Boolean, settings: AppSettings, callback: EngineCallback, multiview: Boolean, tuning: StreamTuning) =
                FakeEngine(callback).also { engines += it }
        }
        val settings = SettingsStore(platform)
        val scope = CoroutineScope(coroutineContext + Job())
        PlaybackQueue.replace(list, 0, null)
        val controller = PlaybackController(host, Repository(platform, settings), settings, scope, spareStream = { spare })
        controller.play(list[0])
        delay(7_500)
        check(controller, engines)
        controller.release(); scope.cancel()
    }

    @Test fun nextChannelIsWarmedMutedAndTakesOverOnZap() = run(spare = true) { controller, engines ->
        assertEquals(2, engines.size)
        val warm = engines[1]
        assertEquals(listOf("http://x/two"), warm.urls)
        assertEquals(0f, warm.level)
        controller.play(list[1])
        assertSame(warm, controller.state.value.engine)
        assertEquals(1f, warm.level)
        assertEquals(listOf("http://x/two"), warm.urls)   // not reopened
        assertEquals(true, engines[0].released)
        assertEquals(false, controller.state.value.buffering)
    }

    @Test fun zapElsewhereFreesTheWarmConnection() = run(spare = true) { controller, engines ->
        controller.play(list[2])
        assertEquals(true, engines[1].released)
        assertEquals(listOf("http://x/one", "http://x/three"), engines[0].urls)
    }

    @Test fun noSpareStreamMeansOnePlayer() = run(spare = false) { _, engines -> assertEquals(1, engines.size) }
}

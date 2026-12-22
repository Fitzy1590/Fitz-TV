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
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/** Real time (about 14 s): the watchdog runs off the wall clock. */
class BlackScreenTest {
    private val platform = object : Platform {
        override val filesDir: File = Files.createTempDirectory("black").toFile()
        override fun prefs(name: String) = object : KeyValueStore {
            override fun getString(key: String): String? = null
            override fun putString(key: String, value: String) {}
        }
        override fun openAsset(name: String): InputStream? = null
    }

    private class FakeEngine(val callback: EngineCallback) : PlaybackEngine {
        override val name = "fake"
        var url = ""
        private var pos = 0L
        override fun play(url: String) { this.url = url; callback.onPlaying(); callback.onFirstFrame() }
        override fun sampleBlack(result: (Boolean) -> Unit) = result(url.endsWith("black"))
        override fun positionMs() = pos++
        override fun reconnect() {}
        override fun lowerQuality() = false
        override fun restoreQuality() {}
        override fun release() {}
        override fun pause() {}
        override fun resume() {}
        override fun seekTo(positionMs: Long) = false
        override fun seekToLive() {}
        override fun timeline() = Timeline()
        override fun setVolume(volume: Float) {}
    }

    @Test fun blackStreamSwitchesToTheNextOne() = runBlocking {
        lateinit var engine: FakeEngine
        val host = object : EngineHost {
            override fun createEngine(vlc: Boolean, settings: com.fitztv.data.AppSettings, callback: EngineCallback, multiview: Boolean, tuning: StreamTuning) =
                FakeEngine(callback).also { engine = it }
        }
        val settings = SettingsStore(platform)
        val scope = CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
        val controller = PlaybackController(host, Repository(platform, settings), settings, scope, multiview = true)
        val list = listOf("black", "good").map { Channel(it, "s", it, "Sports", null, "http://x/$it", null, Sport.NBA, 2, it) }
        controller.play(list[0], list)
        delay(14_000)
        assertEquals("http://x/good", engine.url)
        controller.release(); scope.cancel()
    }
}

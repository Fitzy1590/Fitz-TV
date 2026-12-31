package com.fitztv

import com.fitztv.data.Channel
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import com.fitztv.data.StreamHealth
import com.fitztv.data.StreamProbe
import com.fitztv.platform.KeyValueStore
import com.fitztv.platform.Platform
import com.fitztv.sports.Sport
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.net.InetSocketAddress
import java.nio.file.Files

/** Real MPEG-TS files (made with ffmpeg) served by a local stand-in for a provider. */
class StreamHealthTest {
    private val platform = object : Platform {
        override val filesDir: File = Files.createTempDirectory("health").toFile()
        override fun prefs(name: String) = object : KeyValueStore {
            override fun getString(key: String): String? = null
            override fun putString(key: String, value: String) {}
        }
        override fun openAsset(name: String): InputStream? = null
    }

    private fun file(name: String) = javaClass.getResourceAsStream("/streams/$name")!!.readBytes()

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { e ->
            // live1.ts arrives as fast as it plays, live05.ts at half that.
            if (e.requestURI.path.startsWith("/live")) {
                val data = file("long.ts")
                val perTick = data.size / 80 / (if (e.requestURI.path == "/live05.ts") 2 else 1)   // 8 s of video, 100 ms ticks
                runCatching {
                    e.sendResponseHeaders(200, 0)
                    var at = 0
                    while (at < data.size) { e.responseBody.write(data, at, minOf(perTick, data.size - at)); e.responseBody.flush(); at += perTick; Thread.sleep(100) }
                }
                e.close(); return@createContext
            }
            fun send(code: Int, body: ByteArray, type: String = "video/mp2t") {
                e.responseHeaders.add("Content-Type", type)
                e.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
                if (body.isNotEmpty()) e.responseBody.write(body)
                e.close()
            }
            val hls = "application/vnd.apple.mpegurl"
            when (val p = e.requestURI.path.drop(1)) {
                "uhd.ts", "fhd.ts", "sd.ts", "card.ts", "audio.ts" -> send(200, file(p))
                "gone" -> send(404, ByteArray(0))
                "empty" -> send(200, ByteArray(0))
                "page" -> send(200, "<html>account expired</html>".toByteArray(), "text/html")
                "busy" -> send(458, ByteArray(0))
                "master.m3u8" -> send(200, "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1920x1080\nmedia.m3u8\n".toByteArray(), hls)
                "media.m3u8" -> send(200, "#EXTM3U\n#EXTINF:2,\nfhd.ts\n".toByteArray(), hls)
                "broken.m3u8" -> send(200, "#EXTM3U\n#EXTINF:2,\ngone\n".toByteArray(), hls)
                else -> send(404, ByteArray(0))
            }
        }
        start()
    }

    @After fun stop() = server.stop(0)

    private fun channel(name: String, path: String) =
        Channel(name, "s", name, "Sports", null, "http://127.0.0.1:${server.address.port}/$path", null, Sport.NBA, 2, name)

    @Test fun eachKindOfStreamIsJudgedRight() {
        val probe = StreamProbe(platform)
        val expected = mapOf(
            "uhd.ts" to StreamHealth.OK, "fhd.ts" to StreamHealth.OK, "sd.ts" to StreamHealth.OK, "master.m3u8" to StreamHealth.OK,
            "card.ts" to StreamHealth.POOR, "gone" to StreamHealth.DEAD, "empty" to StreamHealth.DEAD, "page" to StreamHealth.DEAD,
            "audio.ts" to StreamHealth.DEAD, "broken.m3u8" to StreamHealth.DEAD, "busy" to StreamHealth.BUSY,
        )
        assertEquals(expected, expected.keys.associateWith { probe.probeOne(channel(it, it), "test") })
        assertEquals(2160, probe.height(channel("uhd.ts", "uhd.ts")))
        assertEquals(576, probe.height(channel("sd.ts", "sd.ts")))
        assertEquals(1080, probe.height(channel("master.m3u8", "master.m3u8")))
    }

    @Test fun theListStartsWithTheBestStreamThatReallyWorks() = runBlocking {
        val repo = Repository(platform, SettingsStore(platform))
        val gone = channel("A 4K", "gone")
        val empty = channel("B 4K", "empty")
        val card = channel("C 4K", "card.ts")
        val fakeUhd = channel("D 4K", "sd.ts")
        val real = channel("E FHD", "fhd.ts")
        val hd = channel("F HD", "uhd.ts")
        val list = listOf(gone, empty, card, fakeUhd, real, hd).map { it to 100 }
        val order = repo.verifyTop(list)
        assertEquals(real, order.first())
        assertFalse(gone in order)
        assertFalse(empty in order)
        // The still card and the "4K" that is really 576p sit below every HD stream.
        assertTrue(order.indexOf(card) > order.indexOf(hd) && order.indexOf(fakeUhd) > order.indexOf(hd))
    }

    @Test fun badStreamsStayBadAfterARestartUntilTheSlotIsRenamed() {
        val black = channel("EVENT 1: A v B 4K", "uhd.ts")
        StreamProbe(platform).markBlack(black)
        val restarted = StreamProbe(platform)
        assertTrue(restarted.isBad(black))
        // A check sees data, but only playing it can clear "black on screen".
        restarted.probeOne(black, "test")
        assertTrue(restarted.isBad(black))
        assertFalse(restarted.isBad(black.copy(name = "EVENT 1: C v D 4K")))
        restarted.markPlayed(black)
        assertFalse(restarted.isBad(black))
        restarted.markBlack(black)
        assertTrue(StreamProbe(platform).isBad(black))
    }

    @Test fun aLiveStreamAtNormalSpeedIsFineAndOneAtHalfSpeedIsNot() {
        val probe = StreamProbe(platform)
        assertEquals(StreamHealth.OK, probe.probeOne(channel("live", "live1.ts"), "test"))
        assertEquals(StreamHealth.POOR, probe.probeOne(channel("slow", "live05.ts"), "test"))
    }

    @Test fun ifEverythingIsBadTheListIsStillShown() = runBlocking {
        val repo = Repository(platform, SettingsStore(platform))
        val a = channel("A 4K", "gone"); val b = channel("B FHD", "empty")
        assertEquals(2, repo.verifyTop(listOf(a to 100, b to 100)).size)
    }
}

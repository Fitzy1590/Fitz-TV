package com.fitztv

import com.fitztv.data.Channel
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import com.fitztv.data.StreamProbe
import com.fitztv.platform.KeyValueStore
import com.fitztv.platform.Platform
import com.fitztv.sports.Sport
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.net.InetSocketAddress
import java.nio.file.Files

class StreamOrderTest {
    private val platform = object : Platform {
        override val filesDir: File = Files.createTempDirectory("order").toFile()
        override fun prefs(name: String) = object : KeyValueStore {
            override fun getString(key: String): String? = null
            override fun putString(key: String, value: String) {}
        }
        override fun openAsset(name: String): InputStream? = null
    }

    private fun channel(name: String, group: String = "Sports", url: String = "http://x/$name") =
        Channel(name, "s", name, group, null, url, null, Sport.NBA, 2, name)

    @Test fun highestResolutionFirstEvenOverFavouritesAndHistory() {
        val repo = Repository(platform, SettingsStore(platform))
        val hd = channel("ESPN HD", "AU| ESPN")
        val fhd = channel("ESPN FHD")
        val uhd = channel("ESPN 4K")
        val order = repo.streamOrder(hint = { if (it == hd) 5 else 0 }, category = { if (it == hd) 4 else 0 })
        val sorted = listOf(hd, fhd, uhd).map { it to 100 }.sortedWith(order).map { it.first }
        assertEquals(listOf(uhd, fhd, hd), sorted)
    }

    @Test fun sdGoesBelowHdEvenWhenConfirmed() {
        val repo = Repository(platform, SettingsStore(platform))
        val sd = channel("ESPN SD"); val hd = channel("ESPN HD")
        val sorted = listOf(sd to 100, hd to 60).sortedWith(repo.streamOrder()).map { it.first }
        assertEquals(listOf(hd, sd), sorted)
    }

    @Test fun firstAliveKeepsRankingOrderOverSpeed() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.createContext("/") { e ->
            if (e.requestURI.path == "/slow") Thread.sleep(500)
            e.sendResponseHeaders(200, 2048); e.responseBody.use { it.write(ByteArray(2048)) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val best = channel("best", url = "$base/slow")
            val worse = channel("worse", url = "$base/fast")
            assertEquals(best, StreamProbe(platform).firstAlive(listOf(best, worse), "test"))
        } finally { server.stop(0) }
    }
}

package com.fitztv

import com.fitztv.data.Diagnostics
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import com.fitztv.data.Source
import com.fitztv.data.SourceType
import com.fitztv.data.XtreamFormat
import com.fitztv.platform.KeyValueStore
import com.fitztv.platform.Platform
import com.fitztv.sources.TinyXml
import com.fitztv.sources.XtreamClient
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.net.InetSocketAddress
import java.nio.file.Files

class AuditFixesTest {
    private val platform = object : Platform {
        override val filesDir: File = Files.createTempDirectory("audit").toFile()
        override fun prefs(name: String) = object : KeyValueStore {
            override fun getString(key: String): String? = null
            override fun putString(key: String, value: String) {}
        }
        override fun openAsset(name: String): InputStream? = null
    }

    private fun titleText(xml: String): Pair<String, String?> {
        val p = TinyXml(xml.reader())
        p.next()
        return p.text() to p.next()?.takeIf { it.end }?.name
    }

    @Test fun bareAmpersandKeepsClosingTag() {
        assertEquals("Tom & Jo" to "title", titleText("<title>Tom & Jo</title>"))
        assertEquals("R&B" to "title", titleText("<title>R&B</title>"))
        assertEquals("A & B <c>" to "title", titleText("<title>A &amp; B &#60;c&gt;</title>"))
    }

    @Test fun redactsShortStreamUrls() {
        val out = Diagnostics.sanitize("fail http://host:80/alice/s3cret/1234.ts and http://host/alice/s3cret/99")
        assertFalse(out, out.contains("s3cret") || out.contains("alice"))
    }

    private fun server(body: (String) -> String?): HttpServer {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { e ->
            val b = body(e.requestURI.toString())?.toByteArray()
            e.sendResponseHeaders(if (b == null) 500 else 200, b?.size?.toLong() ?: -1)
            if (b != null) e.responseBody.write(b)
            e.close()
        }
        s.start()
        return s
    }

    @Test fun xtreamCredentialsWithSpecialCharactersStayInThePath() {
        val s = server { u -> if ("get_live_streams" in u) """[{"name":"ESPN NBA","stream_id":7}]""" else if ("get_live_categories" in u) "[]" else "{}" }
        try {
            val src = Source("s", "s", SourceType.XTREAM, "http://127.0.0.1:${s.address.port}", "u/1", "a#b?c%d e")
            val url = XtreamClient.loadSportsChannels(src, "t", XtreamFormat.TS).single().streamUrl
            assertEquals("/live/u%2F1/a%23b%3Fc%25d%20e/7.ts", okhttp3.Request.Builder().url(url).build().url.encodedPath)
        } finally { s.stop(0) }
    }

    @Test fun aFailingSourceKeepsItsChannels() = runBlocking {
        var down = false
        val a = server { "#EXTM3U\n#EXTINF:-1,ESPN NBA A\nhttp://x/a.ts\n" }
        val b = server { if (down) null else "#EXTM3U\n#EXTINF:-1,ESPN NBA B\nhttp://x/b.ts\n" }
        try {
            val settings = SettingsStore(platform)
            settings.update { st -> st.copy(sources = listOf(a, b).mapIndexed { i, s -> Source("s$i", "s$i", SourceType.M3U, "http://127.0.0.1:${s.address.port}/p") }) }
            val repo = Repository(platform, settings)
            repo.refreshChannels(withEpg = false)
            down = true
            repo.refreshChannels(withEpg = false)
            assertEquals(listOf("ESPN NBA A", "ESPN NBA B"), repo.channels.value.map { it.name })
        } finally { a.stop(0); b.stop(0) }
    }
}

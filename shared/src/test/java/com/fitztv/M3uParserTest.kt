package com.fitztv

import com.fitztv.data.Source
import com.fitztv.data.SourceType
import com.fitztv.sources.M3uParser
import org.junit.Assert.assertEquals
import org.junit.Test

class M3uParserTest {
    private fun parse(text: String) =
        M3uParser.parse(Source(id = "s", name = "n", type = SourceType.M3U, url = "http://x"), text.trimIndent().reader().buffered())

    @Test fun readsGuideUrlAndSplitsLiveFromReplays() {
        val r = parse(
            """
            #EXTM3U url-tvg="http://x/epg.xml,http://x/other.xml"
            #EXTINF:-1 tvg-id="fox.au" group-title="Sports",Fox Footy HD
            http://x/live/u/p/1.ts
            #EXTINF:-1 group-title="Sports",NBA Replay
            http://x/movie/u/p/2.mp4
            """,
        )
        assertEquals("http://x/epg.xml", r.epgUrl)
        assertEquals(listOf("Fox Footy HD"), r.channels.map { it.name })
        assertEquals("fox.au", r.channels.single().epgId)
        assertEquals(listOf("NBA Replay"), r.vod.map { it.title })
    }

    @Test fun aBadEntryDoesNotDropTheRest() {
        val r = parse(
            """
            #EXTM3U
            #EXTINF:broken
            http://x/live/u/p/1.ts
            #EXTINF:-1 group-title="Sports",Fox Footy
            http://x/live/u/p/2.ts
            """,
        )
        assertEquals(listOf("Fox Footy"), r.channels.map { it.name })
    }
}

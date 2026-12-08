package com.fitztv

import com.fitztv.sources.XmltvParser
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream

class XmltvParserTest {
    private val xml = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE tv SYSTEM "xmltv.dtd">
<tv generator-info-name="x">
  <channel id="a.au"><display-name>A</display-name><icon src="http://x/a.png"/></channel>
  <!-- a comment with <tags> -->
  <programme start="20261208100000 +1030" stop="20261208120000 +1030" channel="a.au">
    <title lang="en">Rockets &amp; Spurs &#8211; Live</title>
    <desc><![CDATA[Preview <b>here</b>]]></desc>
    <category>Sport</category>
  </programme>
  <programme start="20261208100000 +0000" stop="20261208110000 +0000" channel="other">
    <title>Skip me</title>
  </programme>
  <programme start="20261208120000 +0000" stop="20261208130000 +0000" channel="a.au"><title/></programme>
</tv>"""

    @Test fun parsesWantedProgrammesOnly() {
        val out = XmltvParser.parse(ByteArrayInputStream(xml.toByteArray()), setOf("a.au"), 0, Long.MAX_VALUE)
        assertEquals(1, out.size)
        assertEquals("Rockets & Spurs – Live", out[0].title)
        assertEquals("Preview <b>here</b>", out[0].desc)
        assertEquals(java.time.OffsetDateTime.parse("2026-12-08T10:00:00+10:30").toInstant().toEpochMilli(), out[0].startMillis)
    }
}

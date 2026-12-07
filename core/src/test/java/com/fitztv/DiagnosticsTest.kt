package com.fitztv

import com.fitztv.data.Diagnostics
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {
    @Test fun redactsXtreamPath() {
        val s = Diagnostics.sanitize("GET http://host.tv:8080/live/bob/hunter2/1234.ts failed")
        assertFalse(s.contains("bob")); assertFalse(s.contains("hunter2")); assertTrue(s.contains("host.tv:8080"))
    }
    @Test fun redactsQueryAndHeaders() {
        val s = Diagnostics.sanitize("http://h/player_api.php?username=bob&password=hunter2&action=x Authorization: Bearer abc SWID=xyz")
        assertFalse(s.contains("bob")); assertFalse(s.contains("hunter2")); assertFalse(s.contains("abc")); assertFalse(s.contains("xyz"))
        assertTrue(s.contains("action=x"))
    }
    @Test fun redactsUserInfoAndGithubToken() {
        val s = Diagnostics.sanitize("https://bob:pw@h/x ghp_abcdefghijklmnopqrstuvwxyz0123")
        assertFalse(s.contains("bob")); assertFalse(s.contains("pw@")); assertFalse(s.contains("ghp_"))
    }
    @Test fun offByDefaultKeepsNothing() {
        Diagnostics.enabled = false; Diagnostics.clear(); Diagnostics.log("t", "x")
        assertTrue(Diagnostics.count() == 0)
        Diagnostics.enabled = true; Diagnostics.log("t", "x"); assertTrue(Diagnostics.count() == 1)
        Diagnostics.enabled = false; Diagnostics.clear()
    }
}

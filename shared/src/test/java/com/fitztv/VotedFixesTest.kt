package com.fitztv

import com.fitztv.alerts.AlertInbox
import com.fitztv.alerts.AppAlert
import com.fitztv.data.Channel
import com.fitztv.data.ChannelHints
import com.fitztv.data.Game
import com.fitztv.data.runSuspendCatching
import com.fitztv.platform.KeyValueStore
import com.fitztv.platform.Platform
import com.fitztv.sports.Sport
import com.fitztv.ui.components.Palettes
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.nio.file.Files

/** The rules behind the 2026-12-27 votes: alerts list, cancellation, background writes, themes. */
class VotedFixesTest {
    private fun game(id: String) = Game(
        id = id, sport = Sport.NBA, league = "NBA", title = id, home = "Houston", away = "Lakers", homeShort = "HOU", awayShort = "LAL",
        startUtcMillis = 0, state = "in", statusText = "",
    )
    private fun alert(id: String, text: String, kind: AppAlert.Kind = AppAlert.Kind.SCORE) = AppAlert(kind, text, game(id))

    @Test fun aLaterScoreReplacesTheEarlierOneAndMovesToTheTop() {
        var l = emptyList<AppAlert>()
        l = AlertInbox.add(l, alert("a", "1-0"))
        l = AlertInbox.add(l, alert("b", "3-0"))
        l = AlertInbox.add(l, alert("a", "close", AppAlert.Kind.CLOSE_GAME))
        l = AlertInbox.add(l, alert("a", "2-0"))
        assertEquals(listOf("2-0", "close", "3-0"), l.map { it.text })
    }

    @Test fun theListStaysShort() {
        val l = (1..50).fold(emptyList<AppAlert>()) { acc, i -> AlertInbox.add(acc, alert("g$i", "$i")) }
        assertEquals(20, l.size)
        assertEquals("50", l.first().text)
    }

    @Test fun cancellationIsNotSwallowed() {
        assertTrue(runSuspendCatching { error("x") }.isFailure)
        try { runSuspendCatching { throw CancellationException("stop") }; fail("should rethrow") } catch (_: CancellationException) { }
    }

    @Test fun hintsStillReachTheDisk() {
        val dir = Files.createTempDirectory("hints").toFile()
        val p = object : Platform {
            override val filesDir: File = dir
            override fun prefs(name: String) = object : KeyValueStore {
                override fun getString(key: String): String? = null
                override fun putString(key: String, value: String) {}
            }
            override fun openAsset(name: String): InputStream? = null
        }
        val c = Channel(id = "c", sourceId = "s", name = "Some Sports 1", group = "UK| SPORT", logo = null, streamUrl = "http://x/1.ts", epgId = null, sport = Sport.NBA, quality = 3, variantKey = "k")
        ChannelHints(p).record(game("a"), c, 1080, 50f, isEventChannel = false)
        val until = System.currentTimeMillis() + 5_000
        while (ChannelHints(p).ranked(game("b"), listOf(c)).isEmpty() && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue(ChannelHints(p).ranked(game("b"), listOf(c)).isNotEmpty())
    }

    @Test fun themeIdsAreUnique() {
        assertEquals(Palettes.all.size, Palettes.all.map { it.id }.toSet().size)
        assertEquals("tactical", Palettes.byId("tactical").id)
    }
}

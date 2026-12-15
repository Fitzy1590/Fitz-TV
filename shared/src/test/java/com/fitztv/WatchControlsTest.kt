package com.fitztv

import com.fitztv.data.Game
import com.fitztv.player.GameCycle
import com.fitztv.player.KeyMap
import com.fitztv.player.OverlayState
import com.fitztv.player.WatchAction
import com.fitztv.player.WatchMenu
import com.fitztv.sports.Sport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchControlsTest {
    private fun game(id: String, start: Long, sport: Sport = Sport.NBA) = Game(
        id = id, sport = sport, league = "L", title = id, home = "H$id", away = "A$id", homeShort = "H", awayShort = "A",
        startUtcMillis = start, state = "in", statusText = "",
    )

    @Test fun defaultKeysMatchOwnerSpec() {
        val k = KeyMap.DEFAULT
        assertEquals(WatchAction.PREV_GAME, k.actionFor("Left"))
        assertEquals(WatchAction.NEXT_GAME, k.actionFor("Right"))
        assertEquals(WatchAction.NEXT_STREAM, k.actionFor("Down"))
        assertEquals(WatchAction.PREV_STREAM, k.actionFor("Up"))
        assertEquals(WatchAction.QUICK_MENU, k.actionFor("g"))
        assertEquals(WatchAction.TRAY, k.actionFor("Tab"))
        assertEquals(WatchAction.BACK, k.actionFor("Escape"))
        assertEquals(WatchAction.MUTE, k.actionFor("M"))
        assertEquals(WatchAction.FULLSCREEN, k.actionFor("F"))
    }

    @Test fun rebindDisplacesAndRoundTrips() {
        val (k, displaced) = KeyMap.DEFAULT.rebind(WatchAction.QUICK_MENU, "Q")
        assertNull(displaced)
        assertNull(k.actionFor("G"))
        val (k2, d2) = k.rebind(WatchAction.MUTE, "Q")
        assertEquals(WatchAction.QUICK_MENU, d2)
        assertEquals("", k2.keyFor(WatchAction.QUICK_MENU))
        assertEquals(WatchAction.MUTE, KeyMap.decode(k2.encode()).actionFor("Q"))
    }

    @Test fun decodeFillsMissingActionsAndIgnoresJunk() {
        val k = KeyMap.decode("MUTE=X;NOPE=Z;bad")
        assertEquals("X", k.keyFor(WatchAction.MUTE))
        assertEquals("Tab", k.keyFor(WatchAction.TRAY))
        assertEquals("Tab", KeyMap.decode(null).keyFor(WatchAction.TRAY))
    }

    @Test fun hudFadesAfterOnePointFiveSeconds() {
        val s = OverlayState().input(10_000)
        assertTrue(s.hudVisible(11_499))
        assertFalse(s.hudVisible(11_500))
    }

    @Test fun escGoesBackOneMenuAndKeepsStreamAlive() {
        var s = OverlayState().toggle(WatchMenu.POPUP, 0).toggle(WatchMenu.TRAY, 0)
        assertEquals(WatchMenu.TRAY, s.top)
        s = s.back(0).also { assertTrue(it.second) }.first
        assertEquals(WatchMenu.POPUP, s.top)
        s = s.back(0).first
        assertNull(s.top)
        val (_, consumed) = s.back(0)
        assertFalse(consumed)
    }

    @Test fun trayOpenedFromCleanVideoEscapesToCleanVideo() {
        val s = OverlayState().toggle(WatchMenu.TRAY, 0).back(0).first
        assertTrue(s.menus.isEmpty())
    }

    @Test fun samekeyClosesTopMenu() {
        val s = OverlayState().toggle(WatchMenu.POPUP, 0).toggle(WatchMenu.POPUP, 0)
        assertTrue(s.menus.isEmpty())
    }

    @Test fun gameCycleStaysInSportByKickoffAndWraps() {
        val a = game("a", 100); val b = game("b", 200); val c = game("c", 300)
        val other = game("x", 150, Sport.NFL)
        val all = listOf(c, other, a, b)
        assertEquals("b", GameCycle.step(all, a, 1)?.id)
        assertEquals("a", GameCycle.step(all, c, 1)?.id)
        assertEquals("c", GameCycle.step(all, a, -1)?.id)
        assertNull(GameCycle.step(all, other, 1))
    }
}

package com.fitztv

import com.fitztv.data.Game
import com.fitztv.data.LiveInference
import com.fitztv.sports.Sport
import org.junit.Assert.assertEquals
import org.junit.Test

class OverdueKickoffTest {
    private val kickoff = 1_000_000_000_000L
    private val game = Game(
        id = "espn:1", sport = Sport.NFL, league = "NFL", title = "Patriots at Chiefs",
        home = "Kansas City Chiefs", away = "New England Patriots", homeShort = "Chiefs", awayShort = "Patriots",
        startUtcMillis = kickoff, state = "pre", statusText = "12/21 - 8:15 PM EST",
    )
    private fun stateAt(minutes: Long, g: Game = game) =
        LiveInference.apply(listOf(g), emptyList(), emptyMap(), kickoff + minutes * 60_000).single().state

    @Test fun staleFeedShowsLiveAfterKickoff() {
        assertEquals("pre", stateAt(-1))
        assertEquals("pre", stateAt(4))
        assertEquals("in", stateAt(51))
        assertEquals("pre", stateAt(300))
    }

    @Test fun postponedStaysUpcoming() = assertEquals("pre", stateAt(51, game.copy(statusText = "Postponed")))
}

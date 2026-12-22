package com.fitztv

import com.fitztv.data.Game
import com.fitztv.data.LiveInference
import com.fitztv.sports.Sport
import org.junit.Assert.assertEquals
import org.junit.Test

class StaleCricketTest {
    private val h = 3_600_000L
    private val now = 1_000 * h

    private fun state(startAgoH: Long, endInH: Long?) = LiveInference.apply(
        listOf(Game(id = "espn:1", sport = Sport.CRICKET, league = "International Cricket", title = "India v New Zealand",
            home = "New Zealand", away = "India", homeShort = "NZ", awayShort = "IND", startUtcMillis = now - startAgoH * h,
            endUtcMillis = endInH?.let { now + it * h } ?: 0L, state = "in", statusText = "Live")),
        emptyList(), emptyMap(), now,
    ).single().state

    @Test fun oldCachedMatchIsEnded() = assertEquals("post", state(14 * 24, null))
    @Test fun matchPastItsScheduledEndIsEnded() = assertEquals("post", state(60, -12))
    @Test fun testMatchOnDayThreeStaysLive() = assertEquals("in", state(50, 60))
}

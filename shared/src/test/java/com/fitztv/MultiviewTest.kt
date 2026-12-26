package com.fitztv

import com.fitztv.player.Multiview
import com.fitztv.player.MultiviewSlot
import com.fitztv.sports.Lineup
import com.fitztv.sports.LineupPlayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class MultiviewTest {
    private fun slot(id: String) = MultiviewSlot(id, id, null, emptyList())
    private fun ids() = Multiview.slots.value.map { it.id }

    @Before @After fun reset() = Multiview.clear()

    @Test fun capsAtFourAndIgnoresDuplicates() {
        listOf("a", "a", "b", "c", "d").forEach { Multiview.add(slot(it)) }
        assertFalse(Multiview.add(slot("e")))
        assertEquals(listOf("a", "b", "c", "d"), ids())
    }

    @Test fun swapReplaceRemove() {
        listOf("a", "b", "c").forEach { Multiview.add(slot(it)) }
        Multiview.swap(0, 2)
        Multiview.swap(0, 9) // out of range: no change
        Multiview.replace(1, slot("x"))
        Multiview.remove(0)
        assertEquals(listOf("x", "a"), ids())
    }

    @Test fun noChannelsNoSlot() = assertNull(Multiview.slotFor(null, emptyList()))

    @Test fun lineupFollowsFormation() {
        val players = (1..11).map { LineupPlayer("p$it", "$it", if (it == 1) "G" else "M", it) }
        val lines = Lineup("t", "4-4-2", players.reversed(), emptyList()).lines()
        assertEquals(listOf(1, 4, 4, 2), lines.map { it.size })
        assertEquals("p1", lines.first().single().name)
    }
}

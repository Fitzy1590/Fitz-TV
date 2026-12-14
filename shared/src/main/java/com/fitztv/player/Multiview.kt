package com.fitztv.player

import com.fitztv.data.Channel
import com.fitztv.data.Game
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One multiview window: a game (with its ranked streams) or a plain channel. */
data class MultiviewSlot(val id: String, val title: String, val game: Game?, val channels: List<Channel>)

/** The games shown in multiview (up to 4), in screen order; slot 0 is the big one in 3-up. */
object Multiview {
    const val MAX = 4
    private val _slots = MutableStateFlow<List<MultiviewSlot>>(emptyList())
    val slots: StateFlow<List<MultiviewSlot>> = _slots
    /** With 4 windows: one big + three stacked (true) or a 2×2 grid (false). Both apps. */
    val bigLayout = MutableStateFlow(false)
    /** Live-scores bar along the bottom (other live games). Both apps. */
    val ticker = MutableStateFlow(true)

    /** Multiview screen of the running app (set by the TV / phone app; an Activity class on Android). */
    var activity: Class<*>? = null
    /** Called with the window count after a window is added (Android: connection-limit warning). */
    @Volatile var onWindowsChanged: ((Int) -> Unit)? = null
    /** Opens the multiview screen; [host] is the launching Context on Android. Set by the host app. */
    @Volatile var opener: ((host: Any) -> Unit)? = null

    fun add(slot: MultiviewSlot): Boolean {
        val cur = _slots.value
        if (cur.any { it.id == slot.id }) return true
        if (cur.size >= MAX) return false
        _slots.value = cur + slot
        warnIfOverLimit()
        return true
    }

    fun replace(index: Int, slot: MultiviewSlot) {
        _slots.value = _slots.value.toMutableList().also { if (index in it.indices) it[index] = slot else it += slot }.take(MAX)
    }

    fun remove(index: Int) { _slots.value = _slots.value.filterIndexed { i, _ -> i != index } }

    /** Swap two windows (move a game around the screen). */
    fun swap(a: Int, b: Int) {
        val l = _slots.value.toMutableList()
        if (a !in l.indices || b !in l.indices) return
        val t = l[a]; l[a] = l[b]; l[b] = t
        _slots.value = l
    }

    fun clear() { _slots.value = emptyList() }

    private fun warnIfOverLimit() { onWindowsChanged?.invoke(_slots.value.size) }

    fun open(host: Any) { opener?.invoke(host) }

    /** "NBA  LAL 98–92 BOS  Q4 2:31   ·   …" for live games that are not on screen; blank if none. */
    fun tickerText(games: List<Game>): String {
        val shown = _slots.value.mapNotNull { it.game?.id }.toSet()
        return games.filter { it.gameState == com.fitztv.data.GameState.LIVE && it.id !in shown && it.home.isNotBlank() }
            .joinToString("   ·   ") { g ->
                "${g.league}  ${g.awayShort.ifBlank { g.away }} ${g.awayScore ?: 0}–${g.homeScore ?: 0} ${g.homeShort.ifBlank { g.home }}  ${g.statusText}".trim()
            }
    }

    fun slotFor(game: Game?, channels: List<Channel>, index: Int = 0): MultiviewSlot? {
        if (channels.isEmpty()) return null
        val ordered = channels.drop(index) + channels.take(index)
        return MultiviewSlot(game?.id ?: ordered.first().id, game?.matchup ?: ordered.first().label, game, ordered)
    }
}

package com.fitztv.player

import com.fitztv.data.Game

/** Desktop watch actions (windows/SPEC.md §7.3). Keys are plain names ("Left", "G", "Escape") so `:shared` stays UI-free. */
enum class WatchAction(val label: String, val defaultKey: String) {
    PREV_GAME("Previous game (same sport)", "Left"),
    NEXT_GAME("Next game (same sport)", "Right"),
    NEXT_STREAM("Next stream", "Down"),
    PREV_STREAM("Previous stream", "Up"),
    QUICK_MENU("Quick game menu", "G"),
    TRAY("Full game tray and guide", "Tab"),
    BACK("Back (close menu, stream keeps playing)", "Escape"),
    MUTE("Mute", "M"),
    FULLSCREEN("Full screen", "F"),
    PAUSE("Pause", "Space"),
    LAST_GAME("Last game", "Backspace"),
}

/** One key per action. Every binding can be changed in Settings; [encode] / [decode] store it in a `KeyValueStore`. */
class KeyMap private constructor(private val keys: Map<WatchAction, String>) {
    fun keyFor(a: WatchAction): String = keys[a] ?: ""
    fun actionFor(key: String): WatchAction? = keys.entries.firstOrNull { it.value.equals(key, ignoreCase = true) }?.key

    /** Binds [key] to [a]. If another action had that key it is left unbound and returned, so Settings can say so. */
    fun rebind(a: WatchAction, key: String): Pair<KeyMap, WatchAction?> {
        val displaced = actionFor(key)?.takeIf { it != a }
        val next = keys.toMutableMap()
        if (displaced != null) next[displaced] = ""
        next[a] = key
        return KeyMap(next) to displaced
    }

    fun encode(): String = keys.entries.joinToString(";") { "${it.key.name}=${it.value}" }

    companion object {
        val DEFAULT = KeyMap(WatchAction.values().associateWith { it.defaultKey })

        /** Unknown or missing actions fall back to the default, so adding an action never breaks a saved map. */
        fun decode(s: String?): KeyMap {
            val saved = s.orEmpty().split(';').mapNotNull { p ->
                val i = p.indexOf('=')
                if (i <= 0) null else WatchAction.values().firstOrNull { it.name == p.substring(0, i) }?.let { it to p.substring(i + 1) }
            }.toMap()
            return KeyMap(WatchAction.values().associateWith { saved[it] ?: it.defaultKey })
        }
    }
}

enum class WatchMenu { POPUP, TRAY }

/**
 * Overlay state while a game plays fullscreen. The minimal HUD (score pill + controls) shows on any input and fades
 * [FADE_MS] later; menus stay until closed. Esc pops one menu and returns to the one you came from; the stream is never touched.
 */
data class OverlayState(val menus: List<WatchMenu> = emptyList(), val hudUntil: Long = 0L) {
    val top: WatchMenu? get() = menus.lastOrNull()

    fun hudVisible(now: Long) = now < hudUntil

    fun input(now: Long) = copy(hudUntil = now + FADE_MS)

    /** Opens [m]; pressing its key again while it is on top closes it. */
    fun toggle(m: WatchMenu, now: Long): OverlayState =
        if (top == m) copy(menus = menus.dropLast(1), hudUntil = now + FADE_MS)
        else copy(menus = menus.filter { it != m } + m, hudUntil = now + FADE_MS)

    /** Esc. [consumed] is true when a menu closed, so the host must not leave fullscreen or stop playback. */
    fun back(now: Long): Pair<OverlayState, Boolean> =
        if (menus.isEmpty()) this to false else copy(menus = menus.dropLast(1), hudUntil = now + FADE_MS) to true

    companion object { const val FADE_MS = 1500L }
}

/** Left / Right: the previous or next game of the same sport by kick-off time (ties by id), wrapping at the ends. */
object GameCycle {
    fun step(games: List<Game>, current: Game, delta: Int): Game? {
        val sameSport = games.filter { it.sport == current.sport }
            .sortedWith(compareBy<Game>({ it.startUtcMillis }, { it.id }))
        if (sameSport.size < 2) return null
        val i = sameSport.indexOfFirst { it.id == current.id }.takeIf { it >= 0 } ?: return sameSport.first()
        return sameSport[Math.floorMod(i + delta, sameSport.size)]
    }
}

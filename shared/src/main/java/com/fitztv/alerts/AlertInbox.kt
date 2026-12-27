package com.fitztv.alerts

import com.fitztv.data.Game

/** Something to tell the user about, with the game to jump to. */
data class AppAlert(val kind: Kind, val text: String, val game: Game) {
    enum class Kind { REMINDER, TEAM_STARTING, SCORE, CLOSE_GAME }
}

/** Pure list rules for the alerts badge. */
object AlertInbox {
    private const val MAX = 20
    /** Newest first. A new alert of the same kind for the same game replaces the old one (a later score, say). */
    fun add(list: List<AppAlert>, a: AppAlert): List<AppAlert> =
        (listOf(a) + list.filterNot { it.kind == a.kind && it.game.id == a.game.id }).take(MAX)
    fun label(unread: Int) = if (unread > 0) "Alerts $unread" else "Alerts"
}

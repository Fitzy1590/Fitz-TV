package com.fitztv.sports

/** External replay sites linked from the Replays screen. Opened in the system browser. */
object ReplaySites {
    data class Site(val sport: Sport, val name: String, val host: String, val url: String)

    val all = listOf(
        Site(Sport.NFL, "NFL full game replays", "nfl-video.com", "https://nfl-video.com/"),
        Site(Sport.NBA, "NBA full game replays", "basketball-video.com", "https://basketball-video.com/"),
        Site(Sport.SOCCER, "Football highlights", "r/footballhighlights", "https://www.reddit.com/r/footballhighlights/"),
    )

    /** Sites for the chosen sport; all sites when [sport] is null (All sports). */
    fun of(sport: Sport?): List<Site> = if (sport == null) all else all.filter { it.sport == sport }
}

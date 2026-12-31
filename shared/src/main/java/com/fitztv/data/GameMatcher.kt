package com.fitztv.data

import com.fitztv.sports.Leagues
import com.fitztv.sports.Sport
import com.fitztv.sports.Text
import java.util.concurrent.TimeUnit

/**
 * Works out which IPTV channels are likely to be showing a game, using (in order of
 * confidence) event channels that name both teams, EPG listings, the official broadcaster
 * list from the schedule feed, and finally league-dedicated channels.
 */
class GameMatcher(
    channels: List<Channel>,
    private val epg: Map<String, List<EpgProgram>>,
    /** All known fixtures: used to spot a channel naming one of our teams against someone else. */
    private val games: () -> List<Game> = { emptyList() },
) {
    /** Keys for every other team in this game's league (to rule out "Knicks x Timberwolves"). */
    private fun otherTeams(game: Game): List<String> {
        val ours = listOf(game.home, game.away)
        return games().asSequence().filter { it.league == game.league }.flatMap { sequenceOf(it.home to it.homeShort, it.away to it.awayShort) }
            .filter { (t, _) -> t.isNotBlank() && ours.none { sameTeam(it, t) } }.distinctBy { it.first }
            .flatMap { (t, s) -> TeamKeys.of(t, s, game.sport).asSequence() }
            .filter { k -> k.trim().length >= 4 }.toList()
    }

    @Volatile private var lastNames: Triple<Game, List<Game>, Names>? = null
    private fun namesFor(game: Game): Names {
        val all = games()
        lastNames?.let { (g, l, n) -> if (g === game && l === all) return n }
        return Names(game).also { lastNames = Triple(game, all, it) }
    }

    /** What a channel name or guide title says about a game. */
    private enum class Says { BOTH, ONE, OTHER, NOTHING }

    /** The names to look for when deciding whether a text is about [game]. */
    private inner class Names(private val game: Game) {
        val home = TeamKeys.of(game.home, game.homeShort, game.sport)
        val away = TeamKeys.of(game.away, game.awayShort, game.sport)
        private val homeWeak = TeamKeys.weak(game.home, game.homeShort, game.homeAbbr, game.sport)
        private val awayWeak = TeamKeys.weak(game.away, game.awayShort, game.awayAbbr, game.sport)
        private val abbrs = listOfNotNull(game.homeAbbr, game.awayAbbr).map { Text.norm(it) }.toSet()
        private val us = game.sport in setOf(Sport.NBA, Sport.NFL, Sport.NHL, Sport.MLB)
        private val others = (otherTeams(game) + if (us) usTeams else emptyList()).filter { k -> (home + away).none { it.contains(k) } }
        private val rivalLeagues = if (us) usRivals.filterNot { Text.norm(game.league).contains(it) } else emptyList()
        private val hints = (Leagues.all.firstOrNull { it.name == game.league }?.channelHints.orEmpty() + game.league).map { Text.norm(it) }

        fun league(t: String) = hints.any { t.contains(it) }
        fun strongBoth(t: String) = TeamKeys.mentioned(t, home) && TeamKeys.mentioned(t, away)

        /** A city or abbreviation, not counting the one inside the other team's name ("Los Angeles Clippers"). */
        private fun weak(raw: String, t: String, keys: List<String>, opponent: List<String>, guide: Boolean): Boolean {
            val rest = opponent.filter { it.trim().contains(' ') }.sortedByDescending { it.length }.fold(t) { r, k -> r.replace(k, "  ") }
            fun code(k: String) = k in abbrs && !(versus(raw) && Regex("\\b${Regex.escape(k.trim().uppercase())}\\b").containsMatchIn(raw))
            return keys.any { !(guide && code(it)) && rest.contains(it) }
        }

        /** [guide]: ordinary sentences, where "min", "was" or "por" is a word, so codes only count as "POR @ BOS". */
        fun says(raw: String, guide: Boolean = false): Says {
            val t = Text.norm(raw)
            val h = TeamKeys.mentioned(t, home); val a = TeamKeys.mentioned(t, away)
            val both = (h || weak(raw, t, homeWeak, away, guide)) && (a || weak(raw, t, awayWeak, home, guide))
            if (!h && !a && !both) return Says.NOTHING
            if (notLive.containsMatchIn(t) || otherDay(raw, game.startUtcMillis)) return Says.OTHER
            // "Windy City Bulls vs Maine Celtics (G League)", "NHL: Chicago vs Boston".
            if (rivalLeagues.any { t.contains(it) && (it in minorLeagues || !league(t)) }) return Says.OTHER
            if (h && a) return Says.BOTH
            // "Celtics vs Heat | NBC Sports Chicago", "Boston Bruins @ Chicago Blackhawks".
            if (others.any { t.contains(it) }) return Says.OTHER
            // One of our teams against someone we don't recognise is still a different game.
            return if (both) Says.BOTH else if (versus(raw)) Says.OTHER else Says.ONE
        }

        fun says(p: EpgProgram): Says {
            val title = says(p.title, guide = true)
            if (title == Says.OTHER || title == Says.BOTH) return title
            // "NBA: Lakers at Heat"
            if (title == Says.NOTHING && home.isNotEmpty() && versus(p.title)) return Says.OTHER
            val tt = Text.norm(p.title)
            if (title == Says.NOTHING && digest.containsMatchIn(tt)) return Says.NOTHING
            val d = Text.norm(p.desc)
            if (strongBoth(d)) return Says.BOTH
            if (TeamKeys.mentioned(d, home + away)) {
                if (others.any { d.contains(it) }) return Says.OTHER
                if (title == Says.NOTHING && (league(tt) || league(d))) return Says.ONE
            }
            return title
        }
    }

    private data class Indexed(val ch: Channel, val norm: String)

    private val indexed = channels.map { Indexed(it, Text.norm(it.name)) }
    private val bySport = indexed.groupBy { it.ch.sport }
    private val cache = HashMap<String, List<Pair<Channel, Int>>>()

    /** Matching channels with a confidence score (100 = names both teams). */
    fun scoredFor(game: Game): List<Pair<Channel, Int>> = synchronized(cache) {
        cache.getOrPut(game.id) { compute(game) }
    }

    fun channelsFor(game: Game): List<Channel> = scoredFor(game).map { it.first }

    /** Guide entries on a channel overlapping [from, to) (lists are sorted by start time). */
    private fun programsIn(id: String, from: Long, to: Long): List<EpgProgram> {
        val list = epg[id] ?: return emptyList()
        // First entry that could still be on at [from]: no programme runs longer than 12 h.
        var lo = 0; var hi = list.size
        val earliest = from - TimeUnit.HOURS.toMillis(12)
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (list[mid].startMillis < earliest) lo = mid + 1 else hi = mid }
        val out = ArrayList<EpgProgram>(4)
        for (i in lo until list.size) {
            val p = list[i]
            if (p.startMillis >= to) break
            if (p.stopMillis > from) out += p
        }
        return out
    }

    /**
     * Every channel is checked, not only those filed under the game's sport: a channel naming both
     * teams, or whose TV guide lists both teams around kick-off, counts whatever it is filed under.
     * Weaker signals (one team, the broadcaster list, league hints) only count on channels of this
     * sport or general sports channels.
     */
    private fun compute(game: Game): List<Pair<Channel, Int>> {
        val names = namesFor(game)
        // Multi-word names ("adelaide united") are safe on their own; "adelaide" alone is not.
        val strong = (names.home + names.away).filter { it.trim().contains(' ') }
        val titleKeys = if (names.home.isEmpty()) listOf(game.title).filter { it.length > 3 }.map { Text.norm(it) } else emptyList()
        val hints = Leagues.all.firstOrNull { it.name == game.league }?.channelHints.orEmpty().map { Text.norm(it) }
        val bcasts = game.broadcasts.map { Text.norm(it) }.filter { it.trim().length >= 3 }

        val window0 = game.startUtcMillis - TimeUnit.MINUTES.toMillis(30)
        val window1 = game.startUtcMillis + TimeUnit.HOURS.toMillis(3)

        val scored = ArrayList<Pair<Channel, Int>>()
        for ((ch, n) in indexed) {
            val inPool = ch.sport == game.sport || ch.sport == Sport.GENERAL
            var score = 0
            val said = names.says(ch.name)
            if (said == Says.OTHER) continue
            if (said == Says.BOTH && names.strongBoth(n)) score = 100
            else if (said == Says.BOTH && inPool) score = if (ch.sport == game.sport) 95 else 90
            else if (said == Says.ONE && ch.sport == game.sport) score = 60
            else if (inPool && titleKeys.any { n.contains(it) }) score = 80

            if (score < 90) ch.epgId?.let { id ->
                for (p in programsIn(id, window0, window1)) {
                    val t = Text.norm(p.title + " " + p.desc)
                    val s = names.says(p)
                    score = maxOf(score, when {
                        s == Says.BOTH && names.strongBoth(t) -> 95
                        s == Says.BOTH && inPool -> 90
                        s == Says.ONE && inPool && (ch.sport == game.sport || strong.any { t.contains(it) }) -> 70
                        inPool && titleKeys.any { t.contains(it) } -> 85
                        else -> 0
                    })
                }
            }
            val slot = looksLikeEvent(ch.name)
            if (score == 0 && inPool && !slot && bcasts.any { b -> n.contains(b) }) score = 45
            if (score == 0 && inPool && !slot && hints.any { n.contains(it) }) score = 20
            if (score > 0) scored += ch to score
        }
        return scored.sortedWith(compareByDescending<Pair<Channel, Int>> { it.second }.thenByDescending { it.first.quality })
            .take(60)
    }

    /**
     * When nothing matches: channels of this sport / general sport ordered by what their guide says
     * is on now — this league, then this sport — so the list starts with likely candidates.
     */
    fun fallback(game: Game, now: Long): List<Channel> {
        val league = (listOf(game.league) + Leagues.all.firstOrNull { it.name == game.league }?.channelHints.orEmpty())
            .map { Text.norm(it) }.filter { it.trim().length >= 3 }
        val sportWords = (game.sport.keywords + game.sport.label).map { Text.norm(it) }.filter { it.trim().length >= 3 }
        return indexed.asSequence().filter { it.ch.sport == game.sport || it.ch.sport == Sport.GENERAL }
            .map { (ch, n) ->
                val t = ch.epgId?.let { id -> programsIn(id, now, now + 1).firstOrNull() }?.let { Text.norm(it.title + " " + it.desc) }
                val rank = when {
                    t != null && league.any { t.contains(it) } -> 0
                    t != null && sportWords.any { t.contains(it) } -> 1
                    t == null && league.any { n.contains(it) } -> 2
                    t == null -> 3
                    else -> 4   // the guide says it's showing something else
                }
                Triple(ch, rank, ch.quality)
            }
            .sortedWith(compareBy<Triple<Channel, Int, Int>> { it.second }.thenByDescending { it.third })
            .map { it.first }.toList()
    }

    enum class Verdict { CONFIRMED, LIKELY, UNKNOWN, CONTRADICTED }

    companion object {
        /** 0 = confirmed this game (names both teams, or name / guide confirms), 1 = likely, 2 = weak guess. */
        fun matchTier(score: Int, verdict: Verdict): Int = when {
            verdict == Verdict.CONFIRMED || score >= 90 -> 0
            verdict == Verdict.LIKELY || score >= 60 -> 1
            else -> 2
        }

        /** "Bulls vs", "Bulls @ Heat", "Bulls at Heat"; not "Bulls @ 7:30pm". */
        private val versusWord = Regex("""\b(vs?|versus|contra|x)\b\.?\s+\S|(@|\bat\b)\s*(?!\s*\d{1,2}([:.]\d|\s?[ap]m|\s?h\b|\s*$))\S""", RegexOption.IGNORE_CASE)
        private fun versus(raw: String) = versusWord.containsMatchIn(raw)

        /** Not the live game, even when it names both teams (matched on normalised text). */
        private val notLive = Regex(""" (ended|finished|replay|replays|rerun|re run|encore|classic|classics|rewind|highlights|condensed|repeticion|resumen|diferido) """)
        /** Programmes that talk about games instead of showing one. */
        private val digest = Regex(""" (sportscenter|sports center|highlights|news|noticias|resumen|magazine|gametime|countdown|pregame|postgame|today|tonight) """)

        private val minorLeagues = listOf("g league", "gleague", "summer league", "ncaa", "ncaab", "ncaaf", "ncaam", "ncaaw", "wnba", "college", "university", "2k", "windy city", "maine celtics").map { Text.norm(it) }
        private val usRivals = minorLeagues + listOf("nba", "nfl", "nhl", "mlb", "mls").map { Text.norm(it) }

        /** US teams share cities: "Chicago vs Boston" is five different games. Everyday words (sky, wild, stars) left out. */
        private val usTeams = ("hawks,nets,hornets,cavaliers,mavericks,nuggets,pistons,warriors,rockets,pacers,clippers,lakers,grizzlies,heat,bucks," +
            "timberwolves,pelicans,knicks,thunder,magic,76ers,sixers,suns,trail blazers,blazers,kings,spurs,raptors,jazz,wizards,bulls,celtics," +
            "blackhawks,bruins,sabres,flames,hurricanes,avalanche,blue jackets,red wings,oilers,canadiens,predators,devils,islanders,rangers," +
            "senators,flyers,penguins,sharks,kraken,blues,lightning,maple leafs,canucks,golden knights,capitals,jets,panthers,ducks," +
            "white sox,red sox,cubs,yankees,mets,dodgers,angels,astros,athletics,braves,brewers,cardinals,diamondbacks,giants,guardians,mariners," +
            "marlins,nationals,orioles,padres,phillies,pirates,rays,reds,rockies,royals,tigers,twins," +
            "bears,patriots,bills,dolphins,ravens,bengals,browns,steelers,texans,colts,jaguars,titans,broncos,chiefs,raiders,chargers,cowboys," +
            "eagles,commanders,lions,packers,vikings,falcons,saints,buccaneers,rams,49ers,seahawks").split(',').map { Text.norm(it) }

        private const val MONTHS = "jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"
        private val dayMonth = Regex("""\b(\d{1,2})(?:st|nd|rd|th)?\s+($MONTHS)\b|\b($MONTHS)\s+(\d{1,2})(?:st|nd|rd|th)?\b""", RegexOption.IGNORE_CASE)
        private val iso = Regex("""\b(20\d\d)-(\d{1,2})-(\d{1,2})\b""")
        private val numeric = Regex("""\b(\d{1,2})[./-](\d{1,2})[./-](?:20)?(\d{2})\b""")

        /** The text carries a date that isn't the game's (a day either way allows for time zones). */
        private fun otherDay(raw: String, startMillis: Long): Boolean {
            if (raw.none { it.isDigit() }) return false
            val day = java.time.Instant.ofEpochMilli(startMillis).atZone(java.time.ZoneOffset.UTC).toLocalDate()
            fun date(y: Int, m: Int, d: Int) = runCatching { java.time.LocalDate.of(y, m, d) }.getOrNull()
            val dates = iso.find(raw)?.destructured?.let { (y, m, d) -> listOf(date(y.toInt(), m.toInt(), d.toInt())) }
                ?: numeric.find(raw)?.destructured?.let { (a, b, y) -> listOf(date(2000 + y.toInt(), b.toInt(), a.toInt()), date(2000 + y.toInt(), a.toInt(), b.toInt())) }
                ?: dayMonth.find(raw)?.groupValues?.let { g ->
                    val m = "janfebmaraprmayjunjulaugsepoctnovdec".indexOf((g[2] + g[3]).take(3).lowercase()) / 3 + 1
                    (day.year - 1..day.year + 1).map { date(it, m, (g[1] + g[4]).toInt()) }
                } ?: return false
            val real = dates.filterNotNull()
            return real.isNotEmpty() && real.none { kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(it, day)) <= 1 }
        }
    }

    /**
     * Is this channel actually showing [game]? Checked at kick-off (or now, once it has started):
     * - its name, or its TV guide listing at that time, names both teams → confirmed
     * - names one of them and nobody else (a team's own channel) → likely
     * - names another opponent, another day or something else → contradicted
     * - no guide data → unknown
     */
    fun verdict(ch: Channel, game: Game, now: Long): Verdict {
        val titled = game.home.isBlank()
        val names = namesFor(game)
        if (if (titled) game.title.length <= 3 else (names.home + names.away).isEmpty()) return Verdict.UNKNOWN
        if (isPlaceholder(ch.name)) return Verdict.CONTRADICTED
        val title = Text.norm(game.title)
        if (titled && Text.norm(ch.name).contains(title)) return Verdict.CONFIRMED
        val name = names.says(ch.name)
        if (name == Says.BOTH) return Verdict.CONFIRMED
        if (name == Says.OTHER) return Verdict.CONTRADICTED
        val team = name == Says.ONE && ch.sport == game.sport
        val event = !team && looksLikeEvent(ch.name)
        if (event && (titled || versus(ch.name))) return Verdict.CONTRADICTED
        val tipOff = game.startUtcMillis + TimeUnit.MINUTES.toMillis(15)
        val at = if (now >= game.startUtcMillis) now else tipOff
        val list = ch.epgId?.let { epg[it] }.orEmpty()
        val p = list.firstOrNull { at in it.startMillis until it.stopMillis }
            ?: return if (team) Verdict.LIKELY else if (event) Verdict.CONTRADICTED else Verdict.UNKNOWN
        val t = Text.norm(p.title + " " + p.desc)
        if (titled && t.contains(title)) return Verdict.CONFIRMED
        val said = names.says(p)
        if (said == Says.BOTH) return Verdict.CONFIRMED
        // Running late: the guide has moved on but the game hasn't finished.
        if (game.gameState == GameState.LIVE && !titled) {
            val earlier = list.firstOrNull { tipOff in it.startMillis until it.stopMillis }
            if (earlier != null && at - earlier.stopMillis in 0..TimeUnit.MINUTES.toMillis(45) && names.says(earlier) == Says.BOTH) return Verdict.LIKELY
        }
        if (said == Says.OTHER) return Verdict.CONTRADICTED
        if (said == Says.ONE || team) return Verdict.LIKELY
        if (event) return Verdict.CONTRADICTED
        // A generic listing for this league ("A-League Live") can't confirm or rule it out.
        val hints = Leagues.all.firstOrNull { it.name == game.league }?.channelHints.orEmpty()
            .map { Text.norm(it) }.filter { it.trim().length >= 4 && it.trim() !in broadHints }
        if (hints.any { t.contains(it) } || t.contains(Text.norm(game.league))) return Verdict.UNKNOWN
        return Verdict.CONTRADICTED
    }

    /** Empty event slots: "NO Event Streaming - | US: NBA PASS 05", "No live event", "Offline". */
    fun isPlaceholder(name: String) = placeholder.containsMatchIn(name)
    private val placeholder = Regex("""\bno\s+(live\s+)?(events?|games?|streams?|broadcast)\b|\boff\s?line\b|\bnot\s+live\b""", RegexOption.IGNORE_CASE)

    private val broadHints = setOf("cricket", "espn", "footy", "sport", "sports")
    private val eventName = Regex(
        """\b(vs?\.?|@)\s|[a-z]{4,}:\s*\S+\s+\S+|\b(mon|tue|wed|thu|fri|sat|sun)\w*\s+\d{1,2}\b|\b\d{1,2}\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)""",
        RegexOption.IGNORE_CASE,
    )

    /** "ESPN+ 004 | Football: Good Morning Football", "NEXT | FA CUP GOALS SHOW | Sat 07 Nov". */
    fun looksLikeEvent(name: String) = eventName.containsMatchIn(name) || eventSlot.containsMatchIn(name)

    /** "ENDED | …", "NEXT | …", "(ESPN+ 016) | …": numbered event slots showing a named event. */
    private val eventSlot = Regex("""^\W*(ended|next|upcoming|replay|starts?)\s*[|:]|\([^)]*\d{2,3}\s*\)\s*[|:]\s*\S+\s+\S+""", RegexOption.IGNORE_CASE)
}

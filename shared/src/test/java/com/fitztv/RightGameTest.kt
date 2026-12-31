package com.fitztv

import com.fitztv.data.Channel
import com.fitztv.data.EpgProgram
import com.fitztv.data.Game
import com.fitztv.data.GameMatcher
import com.fitztv.data.GameMatcher.Verdict
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import com.fitztv.data.StreamLanguage
import com.fitztv.platform.KeyValueStore
import com.fitztv.platform.Platform
import com.fitztv.sports.Sport
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.net.InetSocketAddress
import java.nio.file.Files

/** Selecting Bulls v Celtics must start Bulls v Celtics, in English when there is such a stream. */
class RightGameTest {
    private val now = System.currentTimeMillis()
    private val hour = 3_600_000L
    private val day = java.time.Instant.ofEpochMilli(now - hour).atZone(java.time.ZoneOffset.UTC).toLocalDate()
    private fun date(minusDays: Long, pattern: String) = day.minusDays(minusDays).format(java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.ENGLISH))

    private fun nba(away: String, awayAbbr: String, home: String, homeAbbr: String) = Game(
        id = "$away@$home", sport = Sport.NBA, league = "NBA", title = "$away at $home", home = home, away = away,
        homeShort = home.substringAfterLast(' '), awayShort = away.substringAfterLast(' '), startUtcMillis = now - hour, state = "in",
        statusText = "Q2", homeAbbr = homeAbbr, awayAbbr = awayAbbr, broadcasts = listOf("ESPN", "NBC Sports Boston"),
    )
    private val game = nba("Chicago Bulls", "CHI", "Boston Celtics", "BOS")
    private val lakers = nba("Los Angeles Lakers", "LAL", "Miami Heat", "MIA")

    private fun ch(name: String, sport: Sport = Sport.NBA, epg: String? = null, group: String = "Sports", url: String = "http://x/$name") =
        Channel(name, "s", name, group, null, url, epg, sport, 3, name)
    private fun prog(id: String, title: String, desc: String = "", from: Long = now - hour, to: Long = now + 2 * hour) = EpgProgram(id, title, desc, from, to)

    private fun verdict(c: Channel, g: Game = game, vararg p: EpgProgram) =
        GameMatcher(listOf(c), p.groupBy { it.channelEpgId }) { listOf(game, lakers) }.verdict(c, g, now)

    @Test fun namesOfThisGame() {
        for (n in listOf("US: Chicago Bulls vs Boston Celtics", "NBA 03: Bulls @ Celtics 7:30pm", "NBA 05: CHI @ BOS", "Chicago vs Boston | NBA League Pass",
            "Bulls at Celtics ${date(0, "d MMM")}", "NBA: Celtics v Bulls (${date(0, "yyyy-MM-dd")}) FHD", "ES| Chicago Bulls x Boston Celtics"))
            assertEquals(n, Verdict.CONFIRMED, verdict(ch(n)))
        assertEquals(Verdict.LIKELY, verdict(ch("NBA: Boston Celtics FHD")))
    }

    @Test fun namesOfAnotherGame() {
        for (n in listOf("NBA 01: Lakers vs Heat", "NBA 02: Celtics vs Heat", "NBA 04: Bulls vs Knicks", "Bulls @ Orlando", "Boston Celtics vs Real Madrid",
            "Windy City Bulls vs Maine Celtics", "NBA G League: Bulls vs Celtics", "Chicago Blackhawks vs Boston Bruins", "NHL: CHI @ BOS",
            "MLB: Boston Red Sox @ Chicago White Sox", "Boston College vs Loyola Chicago", "Celtics vs Heat | NBC Sports Chicago",
            "Bulls vs Celtics ${date(5, "d MMMM")}", "Bulls vs Celtics ${date(30, "dd.MM.yyyy")}", "REPLAY: Bulls vs Celtics", "ENDED | Bulls vs Celtics")) {
            for (s in listOf(Sport.NBA, Sport.GENERAL)) {
                val c = ch(n, s)
                assertEquals("$n $s", Verdict.CONTRADICTED, verdict(c))
                assertTrue(n, GameMatcher(listOf(c), emptyMap()) { listOf(game, lakers) }.scoredFor(game).none { it.second >= 60 })
            }
        }
    }

    @Test fun sharedCityIsNotTheOtherTeam() {
        val la = nba("Los Angeles Lakers", "LAL", "Los Angeles Clippers", "LAC")
        assertEquals(Verdict.CONTRADICTED, verdict(ch("Los Angeles Clippers vs Denver Nuggets"), la))
        assertEquals(Verdict.CONFIRMED, verdict(ch("LA Lakers vs LA Clippers"), la))
    }

    @Test fun otherSportsStillMatch() {
        fun g(sport: Sport, league: String, away: String, home: String, short: Pair<String, String> = away to home) =
            Game(id = home + away, sport = sport, league = league, title = "$away at $home", home = home, away = away, awayShort = short.first, homeShort = short.second, startUtcMillis = now - hour, state = "in", statusText = "")
        val united = g(Sport.SOCCER, "Premier League", "Brighton & Hove Albion", "Manchester United", "Brighton" to "Man United")
        for (n in listOf("UK: Man Utd v Brighton", "Manchester United vs Brighton FHD", "EPL 3 | Man United - Brighton"))
            assertEquals(n, Verdict.CONFIRMED, verdict(ch(n, Sport.SOCCER), united))
        assertEquals(Verdict.CONTRADICTED, verdict(ch("Manchester United vs Chelsea", Sport.SOCCER), united))
        assertEquals(Verdict.CONFIRMED, verdict(ch("Sky Sports PL", Sport.SOCCER, "e"), united, prog("e", "Live: Man Utd v Brighton")))
        val afl = g(Sport.AFL, "AFL", "Port Adelaide", "Adelaide Crows")
        assertEquals(Verdict.CONFIRMED, verdict(ch("Fox Footy", Sport.AFL, "e"), afl, prog("e", "AFL: Showdown", "Adelaide Crows v Port Adelaide")))
        val bbl = g(Sport.CRICKET, "BBL", "Melbourne Renegades", "Adelaide Strikers")
        assertEquals(Verdict.CONFIRMED, verdict(ch("Live BBL Melbourne.R v Adelaide.S", Sport.CRICKET), bbl))
        assertEquals(Verdict.CONFIRMED, verdict(ch("Fox Cricket", Sport.CRICKET, "e"), bbl, prog("e", "Live: Cricket: BBL", "Strikers v Renegades at Adelaide Oval")))
        val f1 = Game(id = "f1", sport = Sport.MOTOR, league = "F1", title = "Australian Grand Prix", home = "", away = "", homeShort = "", awayShort = "", startUtcMillis = now - hour, state = "in", statusText = "")
        assertEquals(Verdict.CONFIRMED, verdict(ch("Sky Sports F1", Sport.MOTOR, "e"), f1, prog("e", "Live: Australian Grand Prix")))
        assertEquals(Verdict.UNKNOWN, verdict(ch("Sky Sports F1", Sport.MOTOR), f1))
    }

    @Test fun guideDecides() {
        val c = ch("ESPN", Sport.GENERAL, "e")
        assertEquals(Verdict.CONFIRMED, verdict(c, game, prog("e", "NBA Basketball", "The Chicago Bulls visit the Boston Celtics.")))
        assertEquals(Verdict.CONFIRMED, verdict(c, game, prog("e", "NBA: Chicago at Boston")))
        assertEquals(Verdict.CONTRADICTED, verdict(c, game, prog("e", "NBA: Lakers at Heat")))
        assertEquals(Verdict.CONTRADICTED, verdict(c, game, prog("e", "NBA Basketball", "The Celtics face the Heat.")))
        assertEquals(Verdict.CONTRADICTED, verdict(c, game, prog("e", "SportsCenter", "Highlights of Bulls at Celtics.")))
        assertEquals(Verdict.CONTRADICTED, verdict(c, game, prog("e", "Bulls at Celtics (Replay)")))
        assertEquals(Verdict.UNKNOWN, verdict(c, game, prog("e", "NBA Basketball")))
        assertEquals(Verdict.UNKNOWN, verdict(ch("ESPN", Sport.GENERAL)))
        assertEquals(Verdict.CONFIRMED, verdict(c, game, prog("e", "NBA: CHI @ BOS")))
        // A team's own channel, whose guide has another game on.
        assertEquals(Verdict.CONTRADICTED, verdict(ch("NBA: Boston Celtics", epg = "e"), game, prog("e", "NBA: Lakers at Heat")))
        // "por" and "min" are words here, not Portland and Minnesota.
        val por = nba("Portland Trail Blazers", "POR", "Boston Celtics", "BOS")
        assertFalse(verdict(c, por, prog("e", "Baloncesto", "Los Celtics luchan por el título.")) == Verdict.CONFIRMED)
        // The game runs over and the guide has moved on.
        assertEquals(Verdict.LIKELY, verdict(c, game, prog("e", "Bulls at Celtics", to = now - 600_000), prog("e", "SportsCenter", from = now - 600_000)))
    }

    @Test fun languages() {
        for (n in listOf("US: ESPN Deportes 4K", "ES| NBA: Bulls vs Celtics", "NBA 1 FHD ES", "TNT Sports MX HD", "US: NBA (Spanish)", "LATAM: ESPN 2", "US| Telemundo"))
            assertEquals(n, StreamLanguage.OTHER, StreamLanguage.tier(ch(n)))
        for (n in listOf("US: ESPN FHD", "UK| TNT Sports 1", "US: Bulls vs Celtics 4K")) assertEquals(n, StreamLanguage.ENGLISH, StreamLanguage.tier(ch(n)))
        // The same slot, renamed.
        assertEquals(StreamLanguage.OTHER, StreamLanguage.tier(ch("ES| NBA 1").copy(id = "slot")))
        assertEquals(StreamLanguage.ENGLISH, StreamLanguage.tier(ch("US| NBA 1").copy(id = "slot")))
        assertTrue(StreamLanguage.spanishText("Los Bulls visitan a los Celtics en el TD Garden"))
        assertFalse(StreamLanguage.spanishText("The Los Angeles Lakers visit La Jolla en route to San Diego"))
    }

    // ---- the whole path: channel list and guide in, stream that starts out -------------------

    private val platform = object : Platform {
        override val filesDir: File = Files.createTempDirectory("right").toFile()
        override fun prefs(name: String) = object : KeyValueStore {
            override fun getString(key: String): String? = null
            override fun putString(key: String, value: String) {}
        }
        override fun openAsset(name: String): InputStream? = null
    }

    @Suppress("UNCHECKED_CAST")
    private fun repo(channels: List<Channel>, epg: List<EpgProgram> = emptyList()) = Repository(platform, SettingsStore(platform)).apply {
        fun <T> set(field: String, v: T) = (Repository::class.java.getDeclaredField(field).apply { isAccessible = true }.get(this) as MutableStateFlow<T>).let { it.value = v }
        val guide = epg.groupBy { it.channelEpgId }
        set("_channels", channels); set("_epg", guide); set("_games", listOf(game, lakers))
        Repository::class.java.getDeclaredMethod("rebuildMatcher").apply { isAccessible = true }.invoke(this)
        Repository::class.java.getDeclaredField("channelsSavedAt").apply { isAccessible = true }.setLong(this, System.currentTimeMillis())
    }

    private fun serve(test: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { e ->
            val b = javaClass.getResourceAsStream("/streams" + e.requestURI.path)?.readBytes()
            e.sendResponseHeaders(if (b == null) 404 else 200, b?.size?.toLong() ?: -1)
            if (b != null) e.responseBody.write(b)
            e.close()
        }
        server.start()
        try { test("http://127.0.0.1:${server.address.port}/") } finally { server.stop(0) }
    }

    @Test fun selectingTheGameStartsItInEnglish() = serve { base ->
        val right = ch("US: Bulls vs Celtics FHD", url = base + "eng.ts")
        val spanish = ch("ES| Bulls vs Celtics 4K", url = base + "uhd.ts")
        // Says nothing about its language; the audio track is tagged Spanish.
        val hidden = ch("NBA 07: Bulls vs Celtics 4K", url = base + "spa.ts")
        val sd = ch("US: Bulls vs Celtics SD", url = base + "sd.ts")
        val dead = ch("US: Celtics v Bulls 4K", url = base + "gone")
        val wrong = listOf(ch("US: ESPN Deportes 4K", Sport.GENERAL, url = base + "uhd.ts"), ch("LAT| NBA: Lakers vs Heat 4K", url = base + "uhd.ts"),
            ch("NBA 04: Bulls vs Knicks 4K", url = base + "uhd.ts"), ch("NBA TV 4K", url = base + "uhd.ts"), ch("ESPN 4K", Sport.GENERAL, "e", url = base + "uhd.ts"))
        val r = repo(wrong + listOf(spanish, hidden, sd, dead, right), listOf(prog("e", "NBA: Lakers at Heat")))
        val route = runBlocking { r.route(game) } as Repository.Route.Streams
        assertEquals(listOf(right, sd), route.ranked.take(2))
        assertEquals(setOf(right, sd, spanish, hidden), route.ranked.toSet())
    }

    @Test fun theRightGameInSpanishBeatsAnyOtherGame() = serve { base ->
        val spanish = ch("ES| Bulls vs Celtics", url = base + "spa.ts")
        val r = repo(listOf(ch("US: Lakers vs Heat 4K", url = base + "uhd.ts"), ch("US: ESPN 4K", Sport.GENERAL, url = base + "uhd.ts"), spanish))
        assertEquals(listOf(spanish), (runBlocking { r.route(game) } as Repository.Route.Streams).ranked)
    }

    @Test fun nothingNamesTheGameSoYouChoose() {
        val espn = ch("US: ESPN FHD", Sport.GENERAL)
        val r = repo(listOf(ch("US: ESPN Deportes 4K", Sport.GENERAL), ch("ES| NBA: Lakers vs Heat"), ch("NBA TV"), espn))
        assertEquals(Repository.Route.None, runBlocking { r.route(game) })
        assertEquals(espn, r.fallbackChannels(game).first())
    }

    @Test fun aRightStreamThatFailedStillBeatsAGuess() {
        val r = repo(emptyList())
        val right = ch("Bulls vs Celtics"); val guess = ch("NBA TV 4K")
        r.probe.markFailed(right)
        assertEquals(right, listOf(guess to 45, right to 100).sortedWith(r.streamOrder()).first().first)
    }
}

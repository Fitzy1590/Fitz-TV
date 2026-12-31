package com.fitztv.data

import com.fitztv.platform.Platform
import com.fitztv.sources.M3uParser
import com.fitztv.sources.XmltvParser
import com.fitztv.sources.XtreamClient
import com.fitztv.sports.League
import com.fitztv.sports.Leagues
import com.fitztv.sports.ScheduleClient
import com.fitztv.sports.Sport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@Serializable
private data class Cache<T>(val savedAt: Long, val items: List<T>)

class Repository(platform: Platform, private val settings: SettingsStore) {
    val probe = StreamProbe(platform)
    val logos = LogoStore(platform)
    val teams = TeamDirectory(platform, logos)

    private val dir = File(platform.filesDir, "cache").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }

    private val _channels = MutableStateFlow<List<Channel>>(emptyList())
    val channels: StateFlow<List<Channel>> = _channels
    private val _games = MutableStateFlow<List<Game>>(emptyList())
    val games: StateFlow<List<Game>> = _games
    private val _epg = MutableStateFlow<Map<String, List<EpgProgram>>>(emptyMap())
    val epg: StateFlow<Map<String, List<EpgProgram>>> = _epg
    private val _status = MutableStateFlow<String?>(null)
    /** Human readable status / error for the UI, null when idle. */
    val status: StateFlow<String?> = _status

    private val _vod = MutableStateFlow<List<VodItem>>(emptyList())
    /** Sport replays from the providers' on-demand libraries. */
    val vod: StateFlow<List<VodItem>> = _vod

    private val _guideReport = MutableStateFlow<String?>(null)
    /** Games loaded per league on the last guide refresh — shown in Settings. */
    val guideReport: StateFlow<String?> = _guideReport

    private var channelsSavedAt = 0L
    private var gamesSavedAt = 0L
    private val lock = Mutex()
    private val listLock = Mutex()
    @Volatile private var epgSavedAt = 0L

    /** Fixture artwork (matchup thumbnails). */
    val art = ArtStore(platform)

    /** Channels that played a league / team well before (hints for later games). */
    val hints = ChannelHints(platform)
    /** Tunings that rescued a channel that kept reconnecting. */
    val fixes = com.fitztv.player.StreamFixes(platform)
    /** When provider categories tend to stall (weekday / time of day). */
    val peaks = PeakMemory(platform)

    @Volatile var matcher: GameMatcher = GameMatcher(emptyList(), emptyMap())
        private set

    private val loaded = CompletableDeferred<Unit>()
    private val loadLock = Mutex()
    private val refreshing = AtomicBoolean(false)

    suspend fun loadFromDisk() = loadLock.withLock {
        if (loaded.isCompleted) return@withLock
        withContext(Dispatchers.IO) { readAll() }
        loaded.complete(Unit)
        Unit
    }

    private fun readAll() {
        read<Channel>("channels")?.let { _channels.value = it.items; channelsSavedAt = it.savedAt }
        read<Game>("games-v3")?.let { _games.value = it.items; gamesSavedAt = it.savedAt }
        read<VodItem>("vod")?.let { c -> _vod.value = c.items.map { v -> com.fitztv.sports.Text.classify(v.title, v.category)?.let { sp -> if (sp != v.sport) v.copy(sport = sp) else v } ?: v } }
        read<EpgProgram>("epg")?.let { c -> _epg.value = c.items.groupBy { it.channelEpgId }.mapValues { (_, v) -> v.sortedBy { it.startMillis } }; epgSavedAt = c.savedAt }
        rebuildMatcher()
    }

    /** Refreshes whatever is stale. Called on launch, on resume and by the daily worker. */
    suspend fun refreshIfStale(force: Boolean = false) {
        loadFromDisk()
        // While a stream plays, leave the provider alone: no background guide refresh (it can count as an extra connection).
        if (!force && QualityScout.activePlayers.get() > 0) return
        // A forced refresh (Settings) always runs, even if an earlier one is still going.
        if (!refreshing.compareAndSet(false, true) && !force) return
        refreshing.set(true)
        try {
            val now = System.currentTimeMillis()
            // The guide refreshes every time the app is opened or comes back from the background
            // (at most every 10 minutes); it runs in the background and never blocks the UI.
            // Launch / resume: the sports guide only (today first). Channels and the TV guide
            // (big provider downloads) refresh daily at 5am, when missing, or when forced.
            if (force || now - gamesSavedAt > TimeUnit.MINUTES.toMillis(10) || isNewDay(gamesSavedAt)) refreshSchedule(force = force)
            else refreshLiveScores()
            // Event channels are renamed through the day ("A-LEAGUE 01: Victory v Adelaide United"),
            // so the channel list (small) stays under an hour old; the programme guide (big) twice a day.
            when {
                force || _channels.value.isEmpty() || now - epgSavedAt > TimeUnit.HOURS.toMillis(12) || isNewDay(epgSavedAt) -> refreshChannels(quiet = !force)
                now - channelsSavedAt > TimeUnit.HOURS.toMillis(1) -> refreshChannelList()
            }
            teams.load(force)
        } finally {
            refreshing.set(false)
        }
    }

    private fun isNewDay(t: Long): Boolean {
        val zone = settings.value.zone()
        return java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate() != LocalDate.now(zone)
    }

    private val scheduleLock = Mutex()
    private val mergeLock = Any()

    @Volatile private var fullScheduleAt = 0L

    /**
     * Sports guide, in two passes so today's games are never stuck behind the rest:
     *  1. today (yesterday → tomorrow) from the fast feeds, each league capped at 20 s; the
     *     "Updating…" message clears as soon as this is done
     *  2. the rest of the week and recent results, quietly, at most every 3 hours (or when forced)
     * Each league is merged in as soon as it arrives; a league that fails or times out keeps its
     * previous fixtures. Logos are looked up afterwards without holding up the next refresh.
     */
    suspend fun refreshSchedule(full: Boolean = true, force: Boolean = false) {
        val ran = scheduleLock.withLock {
            withContext(Dispatchers.IO) {
                val today = LocalDate.now(settings.value.zone())
                _status.value = "Updating today's games…"
                val todayResults = pass(Leagues.all.map { Triple(it, today.minusDays(1), 3) }, gapFill = false, timeoutMs = 20_000, replaceWindow = false)
                _status.value = if (todayResults.any { it.second.isNotEmpty() } || _games.value.isNotEmpty()) null
                    else "Couldn't update the guide — showing the last saved one"
                _guideReport.value = guideLine("Today: ", todayResults, lastTimedOut) + "  — loading the week…"
                val now = System.currentTimeMillis()
                val week = if (full && (force || now - fullScheduleAt > TimeUnit.HOURS.toMillis(3) || isNewDay(fullScheduleAt))) {
                    pass(Leagues.all.map { lg ->
                        // Featured leagues keep a week of results for the Replays tab.
                        val back = when {
                            lg.featured || lg.favouritesOnly -> if (lg.espnPath != null) 6L else 2L
                            else -> if (lg.espnPath != null) 3L else 0L
                        }
                        Triple(lg, today.minusDays(1 + back), 9 + back.toInt())
                    }, gapFill = true, timeoutMs = 90_000, replaceWindow = true).also { r -> if (r.any { it.second.isNotEmpty() }) fullScheduleAt = now }
                } else emptyList()
                _guideReport.value = if (week.isNotEmpty()) guideLine("", week, lastTimedOut) else guideLine("Today: ", todayResults, emptyList())
                if ((todayResults + week).any { it.second.isNotEmpty() }) {
                    gamesSavedAt = System.currentTimeMillis()
                    write("games-v3", Cache(gamesSavedAt, _games.value))
                    true
                } else false
            }
        }
        if (ran) {
            fillLogos()
            runSuspendCatching { withTimeoutOrNull(180_000) { art.refresh(_games.value) } }
        }
    }

    /** Network fetches run here, outside the refresh's own coroutines. */
    private val fetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Runs a blocking fetch and gives up after [timeoutMs]. A call stuck in DNS or a slow socket ignores interrupts,
     * and with runInterruptible inside withTimeout the caller would wait for it anyway: one stuck league then held the
     * schedule lock for ever ("Updating today's games…" with Refresh doing nothing). Here the stuck thread is abandoned.
     */
    private suspend fun <T> detached(timeoutMs: Long, block: () -> List<T>): List<T>? {
        val job = fetchScope.async { runInterruptible { runCatching(block).getOrDefault(emptyList()) } }
        return withTimeoutOrNull(timeoutMs) { job.await() } ?: run { job.cancel(); null }
    }

    /** Leagues that gave no answer in the last [pass] (shown in Settings › Guide status). */
    @Volatile private var lastTimedOut: List<String> = emptyList()

    private fun guideLine(label: String, results: List<Pair<String, List<Game>>>, timedOut: List<String>): String =
        label + results.filter { Leagues.byName(it.first)?.featured == true || (it.second.isNotEmpty() && Leagues.byName(it.first)?.favouritesOnly != true) }
            .joinToString("  ·  ") { (name, g) ->
                val err = if (g.isEmpty()) ScheduleClient.lastError[name] else null
                if (err != null) "$name 0 ($err)" else "$name ${g.size}"
            } +
            (if (timedOut.isNotEmpty()) "  ·  no answer: ${timedOut.joinToString(", ")}" else "") +
            "   (updated ${java.time.LocalTime.now(settings.value.zone()).withNano(0).withSecond(0)})"

    /** One pass over the leagues, at most 6 at a time; each league merged as soon as it arrives. */
    /** [replaceWindow]: drop this league's old fixtures in the fetched dates (full pass); otherwise only update / add. */
    private suspend fun pass(jobs: List<Triple<League, LocalDate, Int>>, gapFill: Boolean, timeoutMs: Long, replaceWindow: Boolean): List<Pair<String, List<Game>>> {
        val gate = Semaphore(6)
        val zone = settings.value.zone()
        val missed = ArrayList<String>()
        return coroutineScope {
            jobs.map { (lg, from, days) ->
                async {
                    val raw = gate.withPermit { detached(timeoutMs) { ScheduleClient.fetch(lg, from, days, gapFill) } }
                    if (raw == null) synchronized(missed) { missed += lg.name }
                    val got = raw.orEmpty()
                    if (got.isNotEmpty() && !replaceWindow) mergeLeague(lg.name, got, 0L, 0L)
                    else if (got.isNotEmpty()) {
                        val fromMs = from.atStartOfDay(zone).minusHours(12).toInstant().toEpochMilli()
                        val toMs = from.plusDays(days.toLong()).atStartOfDay(zone).plusHours(12).toInstant().toEpochMilli()
                        mergeLeague(lg.name, got, fromMs, toMs)
                    }
                    lg.name to got
                }
            }.awaitAll()
        }.also { lastTimedOut = synchronized(missed) { missed.toList() } }
    }

    @Volatile private var fillingLogos = false

    /** Missing team logos, after the guide is on screen (TheSportsDB lookups are slow). */
    private suspend fun fillLogos() {
        if (fillingLogos) return
        fillingLogos = true
        try {
            val missing = _games.value.flatMap { g -> listOfNotNull(g.home.takeIf { g.homeLogo == null }, g.away.takeIf { g.awayLogo == null }) }
            if (missing.isEmpty()) return
            withTimeoutOrNull(120_000) { logos.resolve(missing) }
            synchronized(mergeLock) { _games.value = logos.fill(_games.value) }
            write("games-v3", Cache(gamesSavedAt, _games.value))
        } finally {
            fillingLogos = false
        }
    }

    /** Replace one league's fixtures in the live game list (the UI updates immediately). */
    private fun mergeLeague(league: String, games: List<Game>, fromMs: Long = Long.MIN_VALUE, toMs: Long = Long.MAX_VALUE) {
        logos.learn(games)
        val filled = logos.fill(games)
        synchronized(mergeLock) {
            val ids = filled.map { it.id }.toSet()
            // Only this league's fixtures inside the fetched window are replaced; the rest of the week stays.
            fun replaced(g: Game) = g.id in ids || (g.league == league && g.startUtcMillis in fromMs until toMs)
            _games.value = infer(_games.value.filterNot(::replaced) + filled)
        }
    }

    /** Live state / start times from your TV guide for feeds that don't report them (see LiveInference). */
    private fun infer(games: List<Game>): List<Game> {
        val now = System.currentTimeMillis()
        val inferred = runCatching { LiveInference.apply(games, _channels.value, _epg.value, now) }
            .getOrElse { games.sortedBy { it.startUtcMillis } }
        // A game still "upcoming" 6 h after kick-off is a leftover from an old cache (its result never arrived):
        // drop it so it can't show as a future fixture with a past date.
        return inferred.filterNot { it.gameState == GameState.PRE && it.startUtcMillis < now - TimeUnit.HOURS.toMillis(6) }
    }

    /** Re-applies guide inference. The work happens outside the lock; only the swap is locked. */
    private fun reinfer() {
        val before = _games.value
        val after = infer(before)
        synchronized(mergeLock) { if (_games.value === before) _games.value = after else _games.value = infer(_games.value) }
    }

    /**
     * Quick refresh of live scores, and of games that should have started by now, so new
     * games appear in "Live now" within a couple of minutes of kick-off.
     */
    @Volatile private var lastLiveRefresh = 0L

    suspend fun refreshLiveScores() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        // Home screen, alerts and the screensaver all ask for this: at most once every 45 s.
        if (now - lastLiveRefresh < 25_000) return@withContext
        lastLiveRefresh = now
        // Never let one slow feed stall live scores: the whole refresh is capped at 30 s.
        withTimeoutOrNull(30_000) { liveRefresh(now) }
        Unit
    }

    private suspend fun liveRefresh(now: Long) {
        reinfer()   // guide-driven live state moves on even when no feed has live scores
        val today = LocalDate.now(settings.value.zone())
        val active = _games.value.filter {
            it.gameState == GameState.LIVE ||
                (it.gameState == GameState.PRE && it.startUtcMillis in (now - TimeUnit.HOURS.toMillis(4))..(now + TimeUnit.MINUTES.toMillis(10)))
        }.map { it.league }.toSet()
        if (active.isEmpty()) return
        val fresh = coroutineScope {
            Leagues.all.filter { it.name in active }.map { lg ->
                async { detached(15_000) { ScheduleClient.fetch(lg, today.minusDays(1), 2, gapFill = false, live = true) }.orEmpty() }
            }.awaitAll()
        }.flatten().let { logos.fill(it) }.associateBy { it.id }
        if (fresh.isEmpty()) return
        synchronized(mergeLock) {
            val known = _games.value.map { it.id }.toSet()
            _games.value = _games.value.map { fresh[it.id] ?: it } + fresh.values.filter { it.id !in known }
        }
        reinfer()
    }

    /** Live games from every league, favourites and featured leagues first. */
    fun liveNow(sport: Sport?): List<Game> = _games.value
        .filter { it.gameState == GameState.LIVE && (sport == null || it.sport == sport) && (!it.favouritesOnly || settings.value.isFavourite(it)) }
        // Only the sports you have switched on (Settings › Sports).
        .filter { settings.value.sportVisible(it.sport) }
        // A feed that stopped updating can't keep a long-finished game in Live now.
        .filter { System.currentTimeMillis() < LiveInference.liveUntil(it) }
        .sortedWith(
            compareByDescending<Game> { settings.value.isFavourite(it) }
                .thenByDescending { it.featured }
                .thenBy { it.startUtcMillis }
        )

    /**
     * Background art for the team theme. Rotates through favourite teams once an hour
     * ([hourIndex] = hours since epoch), cycling through each team's photos.
     */
    suspend fun themeArt(hourIndex: Long): ThemeArt? {
        val favs = settings.value.favoriteTeams.sorted()
        if (favs.isEmpty()) return null
        for (i in favs.indices) {
            val team = favs[((hourIndex + i) % favs.size).toInt()]
            val photos = logos.fanart(team)
            if (photos.isNotEmpty()) {
                val photo = photos[((hourIndex / favs.size) % photos.size).toInt()]
                return ThemeArt(team, photo, logos.get(team))
            }
        }
        return null
    }

    data class TeamSchedule(val live: Game?, val upcoming: List<Game>, val results: List<Game>)

    /** A team's live game, its next 7 days and its last few results. */
    fun teamSchedule(team: String): TeamSchedule {
        val now = System.currentTimeMillis()
        val mine = _games.value.filter { isTeam(team, it.home, it.sport) || isTeam(team, it.away, it.sport) }
        return TeamSchedule(
            live = mine.firstOrNull { it.gameState == GameState.LIVE },
            upcoming = mine.filter { it.gameState == GameState.PRE && it.startUtcMillis < now + TimeUnit.DAYS.toMillis(7) }
                .sortedBy { it.startUtcMillis },
            results = mine.filter { it.gameState == GameState.FINAL }.sortedByDescending { it.startUtcMillis }.take(5),
        )
    }

    /** Finished games available to replay, newest first (favourites first within a day). */
    fun replayGames(sport: Sport?): List<Game> {
        val now = System.currentTimeMillis()
        return _games.value.filter {
            it.gameState == GameState.FINAL && (sport == null || it.sport == sport) &&
                now - it.startUtcMillis < TimeUnit.DAYS.toMillis(8) && settings.value.showInGuide(it)
        }.sortedWith(compareByDescending<Game> { it.startUtcMillis / 86_400_000 }
            .thenByDescending { settings.value.isFavourite(it) }.thenByDescending { it.startUtcMillis })
    }

    data class ReplayOption(val label: String, val detail: String, val channel: Channel, val startOffsetMs: Long = 0)

    /** Full replays of a finished game: the provider's replay library only. */
    suspend fun replayOptions(game: Game): List<ReplayOption> = withContext(Dispatchers.Default) {
        // Replay library (provider VOD): both teams named — full names, nicknames, cities,
        // abbreviations or short forms ("SOC - Aston Villa - Manchester United").
        val others = teams.teams.value.filter { it.sport == game.sport }.map { it.name } +
            _games.value.filter { it.sport == game.sport }.flatMap { listOf(it.home, it.away) }
        val rt = ReplayTitles.ForGame(game, others)
        // Replay library only (catch-up archives are not replays), and only this game: titles with
        // an older date are other fixtures. No recent copy means no "Full replay" section at all.
        _vod.value.asSequence().filter { v -> v.sport == game.sport || v.sport == Sport.GENERAL }
            .filter { v -> rt.matches(v.title + " " + v.category) }
            .sortedByDescending { it.eventMillis }
            .take(5)
            .map { v ->
                val date = VodLibrary.dateLabel(v)
                ReplayOption(v.shortTitle, "Replay library" + (if (date.isNotBlank()) " • $date" else ""), v.asChannel())
            }.toList()
    }

    /** Next game to start (for the "nothing live" message). */
    fun nextUp(sport: Sport?): Game? {
        val now = System.currentTimeMillis()
        return _games.value.filter { it.gameState == GameState.PRE && it.startUtcMillis > now && (sport == null || it.sport == sport) && settings.value.showInGuide(it) }
            .minByOrNull { it.startUtcMillis }
    }

    /** Channel list only (no programme guide, no replay library) — quick, silent, used often. */
    suspend fun refreshChannelList() {
        if (!listLock.tryLock()) return
        try { refreshChannels(withEpg = false, quiet = true) } finally { listLock.unlock() }
    }

    /** The channel list again if it's over an hour old (event channels get renamed during the day). */
    suspend fun refreshChannelListIfStale() {
        if (QualityScout.activePlayers.get() > 0) return
        if (System.currentTimeMillis() - channelsSavedAt > TimeUnit.HOURS.toMillis(1)) refreshChannelList()
    }

    suspend fun refreshChannels(withEpg: Boolean = true, quiet: Boolean = false) = lock.withLock {
        withContext(Dispatchers.IO) {
            val s = settings.value
            if (s.sources.isEmpty()) {
                _channels.value = emptyList(); rebuildMatcher(); return@withContext
            }
            if (!quiet) _status.value = "Loading channels…"
            val errors = ArrayList<String>()
            val epgUrls = LinkedHashSet<String>()
            val all = ArrayList<Channel>()
            val vodItems = ArrayList<VodItem>()
            for (src in s.sources) {
                runCatching {
                    when (src.type) {
                        SourceType.XTREAM -> {
                            all += XtreamClient.loadSportsChannels(src, s.userAgent, s.xtreamFormat)
                            epgUrls += XtreamClient.epgUrl(src)
                            if (withEpg) vodItems += runCatching { XtreamClient.loadSportsVod(src, s.userAgent) }.getOrDefault(emptyList())
                        }
                        SourceType.M3U -> {
                            val r = M3uParser.load(src, s.userAgent)
                            all += r.channels
                            vodItems += r.vod
                            (src.epgUrl.ifBlank { r.epgUrl.orEmpty() }).takeIf { it.isNotBlank() }?.let { epgUrls += it }
                        }
                    }
                }.onFailure { e ->
                    errors += "${src.name}: ${e.message}"
                    // A provider that is briefly down keeps what it had, instead of vanishing from the guide.
                    all += _channels.value.filter { it.sourceId == src.id }
                    if (withEpg) vodItems += _vod.value.filter { it.id.startsWith("${src.id}:") }
                }
            }
            if (all.isNotEmpty() || errors.isEmpty()) {
                _channels.value = all
                channelsSavedAt = System.currentTimeMillis()
                write("channels", Cache(channelsSavedAt, all))
            }
            if (withEpg && (vodItems.isNotEmpty() || errors.isEmpty())) {
                val sorted = vodItems.distinctBy { it.id }.sortedByDescending { it.addedMillis }
                _vod.value = sorted
                write("vod", Cache(System.currentTimeMillis(), sorted))
            }
            rebuildMatcher()
            if (!withEpg) {
                if (!quiet) _status.value = errors.takeIf { it.isNotEmpty() }?.joinToString("\n")
                return@withContext
            }

            if (!quiet) _status.value = "Loading programme guide…"
            val wanted = all.mapNotNull { it.epgId }.toSet()
            epgUrls += s.extraEpgUrls
            if (wanted.isNotEmpty() && epgUrls.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val programs = epgUrls.flatMap { url ->
                    runCatching {
                        XmltvParser.load(url, s.userAgent, wanted, now - TimeUnit.DAYS.toMillis(3), now + TimeUnit.DAYS.toMillis(7))
                    }.getOrElse { errors += "EPG: ${it.message}"; emptyList() }
                }
                if (programs.isNotEmpty()) {
                    _epg.value = programs.groupBy { it.channelEpgId }.mapValues { (_, v) -> v.sortedBy { it.startMillis } }
                    write("epg", Cache(now, programs))
                    epgSavedAt = now
                    rebuildMatcher()
                }
            }
            if (!quiet) _status.value = errors.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }
    }

    private fun rebuildMatcher() {
        matcher = GameMatcher(_channels.value, _epg.value) { _games.value }
        reinfer()
    }

    /**
     * Every stream that looks like it's showing [game], best first. Streams are grouped by how
     * sure we are they carry this game (so a 4K channel showing something else never beats the
     * right game), then sorted by resolution, then frame rate. Recently failed streams go last.
     */
    suspend fun rankedStreams(game: Game, fromPrewarm: Boolean = false): List<Channel> {
        // A fresh result (e.g. from prewarm while the card was highlighted) starts playback at once,
        // unless one of its top streams has failed since.
        rankedCache[game.id]?.let { (at, list) ->
            if (System.currentTimeMillis() - at < 45_000 && list.take(3).none { probe.recentlyFailed(it) }) return list
        }
        val out = computeRankedStreams(game, probeNetwork = !fromPrewarm)
        // A background ranking has not checked anything, so it is never served as the answer.
        if (out.isNotEmpty() && !fromPrewarm) rankedCache[game.id] = System.currentTimeMillis() to out
        return out
    }

    private val rankedCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Channel>>>()

    /** Re-measure a game's top streams now ("Re-check streams"), then rank them again. */
    suspend fun recheckStreams(game: Game, top: List<Channel>): List<Channel> {
        probe.recheck(top.take(8), settings.value.userAgent)
        rankedCache.remove(game.id)
        return rankedStreams(game)
    }
    private val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)
    @Volatile private var prewarmJob: kotlinx.coroutines.Job? = null

    /**
     * Rank a live game's streams in the background while its card is highlighted, so selecting it
     * starts straight away. Waits until the highlight rests (so moving across cards costs nothing),
     * and one game at a time.
     */
    fun prewarm(game: Game) {
        if (game.gameState != GameState.LIVE) return
        if (rankedCache[game.id]?.let { System.currentTimeMillis() - it.first < 30_000 } == true) return
        prewarmJob?.cancel()
        prewarmJob = bg.launch { delay(600); runSuspendCatching { rankedStreams(game, fromPrewarm = true) } }
    }

    private suspend fun computeRankedStreams(game: Game, probeNetwork: Boolean = true): List<Channel> {
        val now0 = System.currentTimeMillis()
        // Nothing names this game and the channel list is over 15 min old: event channels may have
        // been renamed for today — fetch the list again (max ~20 s) before ranking.
        if (game.startUtcMillis - now0 < TimeUnit.HOURS.toMillis(2) && now0 - channelsSavedAt > TimeUnit.MINUTES.toMillis(15)) {
            val m0 = matcher
            val anyLikely = m0.scoredFor(game).any { (c, sc) -> m0.verdict(c, game, now0).let { it != GameMatcher.Verdict.CONTRADICTED && GameMatcher.matchTier(sc, it) < 2 } }
            if (!anyLikely) withTimeoutOrNull(20_000) { refreshChannelList() }
            // An old list can still name this game on a slot that has since moved to another one.
            else if (probeNetwork && now0 - channelsSavedAt > TimeUnit.HOURS.toMillis(1)) withTimeoutOrNull(8_000) { refreshChannelList() }
        }
        val matched = withContext(Dispatchers.Default) { matcher.scoredFor(game) }
        // Channels that showed this league / these teams well before join the candidates.
        val hintRank = runCatching { hints.ranked(game, _channels.value) }.getOrDefault(emptyMap())
        val matchedIds = matched.map { it.first.id }.toSet()
        val hinted = _channels.value.filter { it.id in hintRank && it.id !in matchedIds }.map { it to 50 }
        val scored = matched + hinted
        if (scored.isEmpty()) return emptyList()
        // Unmeasured HLS master playlists (a few KB each, no video, ~2s max) so their real
        // resolution counts before we rank. Xtream /live/ URLs are skipped: they hold a connection.
        // Background pre-ranking (prewarm) never contacts the provider: it ranks from what is already known.
        if (probeNetwork) runSuspendCatching { probe.probe(scored.map { it.first }, settings.value.userAgent) }
        // What is each channel actually showing at game time? (name + TV guide)
        val now = System.currentTimeMillis()
        val m = matcher
        val verdicts = scored.associate { (c, _) -> c.id to m.verdict(c, game, now) }
        // Only streams whose name or guide says they have this game. Guesses (the broadcaster, a league
        // channel, one that worked before) are never started by themselves: the stream list offers them.
        // Events without teams (a race, a golf round) are rarely named, so there guesses stay.
        val kept = scored.filterNot { (c, sc) ->
            val v = verdicts[c.id] ?: GameMatcher.Verdict.UNKNOWN
            m.isPlaceholder(c.name) || v == GameMatcher.Verdict.CONTRADICTED || (game.home.isNotBlank() && GameMatcher.matchTier(sc, v) == 2)
        }
        val catLevel = runCatching { hints.categoryLevels(game, kept.map { it.first }) }.getOrDefault(emptyMap())
        val order = streamOrder({ verdicts[it.id] ?: GameMatcher.Verdict.UNKNOWN }, { hintRank[it.id] ?: 0 }, { catLevel[it.id] ?: 0 }, { peaks.troubled(it) })
        return if (probeNetwork) verifyTop(kept, order) else usable(kept.sortedWith(order))
    }

    /** Known-bad streams are left out; if that would leave nothing, show them all. */
    private fun usable(list: List<Pair<Channel, Int>>): List<Channel> =
        list.map { it.first }.let { all -> all.filterNot { probe.isBad(it) }.ifEmpty { all } }

    private val verifying = kotlinx.coroutines.sync.Mutex()

    /**
     * Checks that the stream about to be first really shows video, and at the quality its name
     * claims, before anything plays: a failure or a lesser picture drops it down the list and the
     * next one is checked. One at a time (one provider connection), for about 9 seconds at most,
     * and not while something is playing.
     */
    suspend fun verifyTop(streams: List<Pair<Channel, Int>>, order: Comparator<Pair<Channel, Int>> = streamOrder()): List<Channel> {
        if (QualityScout.activePlayers.get() == 0) verifying.withLock {
            QualityScout.activePlayers.incrementAndGet()   // the background scout waits
            try {
                probe.cancelInFlight()
                val tried = HashSet<String>()
                val refused = ArrayList<Channel>()
                var busy = 0
                val deadline = System.currentTimeMillis() + 9_000
                while (tried.size < 8 && busy < 2 && System.currentTimeMillis() < deadline && QualityScout.activePlayers.get() == 1) {
                    val top = streams.sortedWith(order).firstOrNull { !probe.isBad(it.first) }?.first ?: break
                    // The same stream is still on top after its check (or was checked a moment ago): done.
                    if (top.id in tried || probe.verifiedRecently(top)) break
                    tried += top.id
                    val health = withContext(Dispatchers.IO) { probe.probeOne(top, settings.value.userAgent) }
                    if (health == StreamHealth.BUSY) { busy++; refused += top; probe.markFailed(top) }
                    // Another stream then answered, so those refusals were the streams, not the account.
                    else if (health == StreamHealth.OK) { refused.forEach { probe.markDead(it) }; refused.clear() }
                }
                probe.save()
            } finally { QualityScout.activePlayers.decrementAndGet() }
        }
        return usable(streams.sortedWith(order))
    }

    /** Channels to offer when nothing matches a game: its broadcaster and ones that worked before, then by what's on now. */
    fun fallbackChannels(game: Game): List<Channel> = runCatching {
        val m = matcher
        val now = System.currentTimeMillis()
        val hinted = hints.ranked(game, _channels.value)
        val scores = m.scoredFor(game).associate { it.first.id to it.second }
        m.fallback(game, now).map { c ->
            val guess = maxOf(scores[c.id] ?: 0, if (c.id in hinted) 50 else 0)
            c to if (guess == 0 || language(c) == StreamLanguage.OTHER || m.verdict(c, game, now) == GameMatcher.Verdict.CONTRADICTED) 0 else -guess
        }.sortedBy { it.second }.map { it.first }
    }.getOrDefault(emptyList())

    /** Commentary language: from the name and group, the stream's own audio tag, and the guide's wording. */
    fun language(c: Channel): Int =
        if (probe.foreignAudio(c) || nowPlaying(c)?.let { StreamLanguage.spanishText(it.title + " " + it.desc) } == true) StreamLanguage.OTHER
        else StreamLanguage.tier(c)

    /** Is [c] showing [game] right now / at kick-off, going by its name and TV guide listing? */
    fun verdict(c: Channel, game: Game): GameMatcher.Verdict =
        runCatching { matcher.verdict(c, game, System.currentTimeMillis()) }.getOrDefault(GameMatcher.Verdict.UNKNOWN)

    /**
     * Stream ranking, best first: showing this game, then not failed in the last 10 minutes, then not in another
     * language, then SD below HD, then match confidence, then resolution (4K, 1080p, 720p / unknown, SD) and 50/60 fps.
     * Favourite categories and history only order streams of equal quality.
     * A stream that is slow or sends a still / black card ranks with SD; dead ones are left out.
     */
    fun isPriority(c: Channel) = PriorityGroups.matches(c, settings.value.priorityGroups)

    fun streamOrder(
        verdict: (Channel) -> GameMatcher.Verdict = { GameMatcher.Verdict.UNKNOWN },
        hint: (Channel) -> Int = { 0 },
        category: (Channel) -> Int = { 0 },
        peakTrouble: (Channel) -> Boolean = { false },
    ): Comparator<Pair<Channel, Int>> =
        // Showing something else right now (name / TV guide) — last, whatever its quality.
        compareBy<Pair<Channel, Int>> { verdict(it.first) == GameMatcher.Verdict.CONTRADICTED }
            // Weak guesses stay below everything that is probably this game, even one that just failed.
            .thenBy { GameMatcher.matchTier(it.second, verdict(it.first)) == 2 }
            .thenBy { probe.recentlyFailed(it.first) }
            // English (or no language given) before any other language; then SD below any HD.
            .thenBy { language(it.first) == StreamLanguage.OTHER }
            .thenBy { if (probe.rank(it.first) < 2) 1 else 0 }
            // Match confidence: confirmed this game, then likely, then weak guesses.
            .thenBy { GameMatcher.matchTier(it.second, verdict(it.first)) }
            // Highest resolution first: 4K, 1080p, then 720p / unknown, then SD.
            .thenByDescending { probe.rank(it.first) }
            // Within a resolution: seen working just now beats a name that only claims it.
            .thenByDescending { probe.verifiedRecently(it.first) }
            // Then the ones that have stalled least here, and at this time of the week.
            .thenBy { probe.stallClass(it.first) }
            .thenBy { peakTrouble(it.first) }
            // Then measured or tagged before guesses, smooth 50/60 fps, and the richer picture.
            .thenByDescending { probe.isMeasured(it.first) || com.fitztv.sports.Text.qualityTag(it.first.name) != null }
            .thenByDescending { if (probe.fps(it.first) >= 48f) 1 else 0 }
            .thenByDescending { probe.effectiveKbps(it.first) / 2_000 }
            // Channel metadata: HEVC / RAW feeds up, backup / low-quality feeds down.
            .thenByDescending { probe.metaScore(it.first) }
            .thenBy { if (isPriority(it.first)) 0 else 1 }
            // The provider category you have actually watched most for this league (from watch time).
            .thenByDescending { category(it.first) }
            .thenByDescending { hint(it.first) }
            .thenByDescending { probe.effectiveKbps(it.first) }
            .thenByDescending { probe.fps(it.first) }
            .thenBy { StreamLanguage.tier(it.first) }
            .thenByDescending { it.second }

    sealed interface Route {
        data class Streams(val ranked: List<Channel>) : Route
        data object None : Route
    }

    /** How to watch a game: every matching IPTV stream, best resolution / frame rate first. */
    suspend fun route(game: Game): Route {
        val ranked = rankedStreams(game)
        return if (ranked.isNotEmpty()) Route.Streams(ranked) else Route.None
    }

    data class QuickChannel(val label: String, val channels: List<Channel>)

    /**
     * Pinned channels, always shown in their sections: Fox Footy & Fox Sports News (All),
     * Fox Footy (AFL), NBA TV & the Houston Rockets' channel (NBA), NFL Network & RedZone (NFL).
     * Best copy in your sources first.
     */
    fun quickChannels(sport: Sport?): List<QuickChannel> {
        val wanted = buildList {
            if (sport == null || sport == Sport.AFL) add("Fox Footy" to listOf("fox footy"))
            if (sport == null) add("Fox Sports News" to listOf("fox sports news"))
            if (sport == Sport.NBA) {
                add("NBA TV" to listOf("nba tv", "nba network", "nbatv"))
                add("Houston Rockets" to listOf("space city home network", "schn", "rockets tv", "houston rockets", "rockets"))
            }
            if (sport == Sport.NFL) {
                add("NFL Network" to listOf("nfl network", "nfl net", "nfln"))
                add("NFL RedZone" to listOf("nfl redzone", "redzone", "red zone"))
            }
        }
        val all = _channels.value
        return wanted.map { (label, keys) ->
            // Keys are in priority order (e.g. the Rockets' regional network before event channels).
            val matches = keys.flatMap { k ->
                all.filter { c -> val n = com.fitztv.sports.Text.norm(c.label); n.contains(" $k ") }
                    .sortedWith(compareByDescending<Channel> { probe.rank(it) }.thenByDescending { probe.fps(it) })
            }.distinctBy { it.id }
            QuickChannel(label, matches)
        }
    }

    fun channelsFor(sport: Sport?): List<Channel> =
        _channels.value.filter { sport == null || it.sport == sport }

    /** Lower-quality alternatives for the same feed, best first (excluding [channel]). */
    fun variantsOf(channel: Channel): List<Channel> =
        _channels.value.filter { it.variantKey == channel.variantKey && it.id != channel.id }
            .sortedByDescending { it.quality }

    /** The live (or about to start) game a channel is most likely showing, for live stats. */
    fun gameFor(channel: Channel): Game? {
        val now = System.currentTimeMillis()
        return _games.value.asSequence()
            .filter { it.gameState == GameState.LIVE || (it.gameState == GameState.PRE && it.startUtcMillis - now < 30 * 60_000) }
            .mapNotNull { g -> matcher.scoredFor(g).firstOrNull { it.first.id == channel.id }?.let { g to it.second } }
            .filter { it.second >= 60 }
            .maxByOrNull { it.second }?.first
    }

    fun channel(id: String): Channel? = _channels.value.firstOrNull { it.id == id }
    fun game(id: String): Game? = _games.value.firstOrNull { it.id == id }

    fun nowPlaying(channel: Channel, at: Long = System.currentTimeMillis()): EpgProgram? =
        channel.epgId?.let { id -> _epg.value[id]?.firstOrNull { at in it.startMillis until it.stopMillis } }

    @OptIn(ExperimentalSerializationApi::class)
    private inline fun <reified T> read(name: String): Cache<T>? = runCatching {
        File(dir, "$name.json").inputStream().buffered().use { json.decodeFromStream<Cache<T>>(it) }
    }.getOrNull()

    @OptIn(ExperimentalSerializationApi::class)
    private inline fun <reified T> write(name: String, cache: Cache<T>) {
        runCatching {
            // Streamed: the guide cache is large, so don't build it as one String first.
            File(dir, "$name.json").writeAtomic { json.encodeToStream(cache, it) }
        }
    }
}

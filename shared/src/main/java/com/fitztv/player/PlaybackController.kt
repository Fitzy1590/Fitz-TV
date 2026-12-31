package com.fitztv.player

import com.fitztv.data.Catchup
import com.fitztv.data.Channel
import com.fitztv.data.Game
import com.fitztv.data.PriorityGroups
import com.fitztv.data.Engine
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlayerState(
    val channel: Channel? = null,
    val engine: PlaybackEngine? = null,
    val buffering: Boolean = true,
    val message: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Float = -1f,
    val decoder: String? = null,
    /** True after we stepped down to protect playback. */
    val degraded: Boolean = false,
    val paused: Boolean = false,
    val mode: PlayMode = PlayMode.LIVE,
    /** Wall-clock time the archive (catch-up) stream starts at, when [mode] is ARCHIVE. */
    val archiveStartMs: Long = 0,
    val timeline: Timeline = Timeline(),
)

/** LIVE = live stream; ARCHIVE = provider catch-up of a live channel (timeshift); VOD = replay video. */
enum class PlayMode { LIVE, ARCHIVE, VOD }

/**
 * Owns the active engine and keeps the stream alive:
 *  - reconnects instantly on network drops and "behind live window" errors,
 *  - detects frozen video (position not advancing),
 *  - on a stall, holds the picture to build a buffer (3 s, then 5 s); the third stall holds
 *    10 s and moves to the next stream. Five smooth minutes start the count again,
 *  - falls back from ExoPlayer to VLC on unsupported streams.
 */
class PlaybackController(
    private val host: EngineHost,
    private val repo: Repository,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    /** One tile of multiview: independent of the main player queue. */
    private val multiview: Boolean = false,
    private val spareStream: suspend (Channel) -> Boolean = { hasSpareStream(settings.value, it) },
) : EngineCallback {

    private var warm: WarmPlayer? = null
    private var warmJob: Job? = null
    private var warmTried = false
    /** Which way the last zap went in the queue: the warm player follows it. */
    private var zapStep = 1
    private var lastIndex = -1

    private var volume = 1f

    fun setVolume(v: Float) { volume = v; engine?.setVolume(v) }

    /** Is the category of the playing channel one of your priority categories? */
    fun isUpvoted(): Boolean = playing?.let { it.group.isNotBlank() && PriorityGroups.isOn(it.group, settings.value.priorityGroups) } == true

    /**
     * Thumbs-up prefers the playing channel's CATEGORY (e.g. "AU| ESPN"), not the channel itself:
     * the next game puts that category first among streams of equal quality.
     * Pressing again removes it. Returns a message.
     */
    fun toggleUpvote(): String {
        val ch = playing ?: return "Nothing playing"
        if (ch.group.isBlank()) return "This channel has no category"
        val on = PriorityGroups.isOn(ch.group, settings.value.priorityGroups)
        settings.update { it.copy(priorityGroups = PriorityGroups.toggle(ch.group, it.priorityGroups)) }
        return if (on) "Removed ${ch.group} from priority categories" else "Priority category: ${ch.group} wins ties between equal-quality streams"
    }

    private var handleAudioFocus = true
    /** Off while in picture-in-picture so another app's audio doesn't pause this stream. */
    fun setHandleAudioFocus(h: Boolean) { handleAudioFocus = h; engine?.setHandleAudioFocus(h); if (!h) dropWarm() }

    /** Channel identity for per-channel settings (stable across playlist refreshes). */
    private fun syncKey(c: Channel) = c.sourceId + "|" + com.fitztv.sports.Text.norm(c.name).trim()

    /** Current audio offset for the playing channel (ms; + = audio later). */
    fun audioOffsetMs(): Int = playing?.let { settings.value.audioOffsets[syncKey(it)] } ?: settings.value.audioOffsetDefault

    /** Nudge audio sync for this channel by [deltaMs] (0 resets); remembered per channel. */
    fun adjustAudioOffset(deltaMs: Int) {
        val ch = playing ?: return
        val next = if (deltaMs == 0) 0 else (audioOffsetMs() + deltaMs).coerceIn(-1000, 1000)
        settings.update { s -> s.copy(audioOffsets = if (next == 0) s.audioOffsets - syncKey(ch) else s.audioOffsets + (syncKey(ch) to next)) }
        engine?.setAudioOffsetMs(next)
        flash(if (next == 0) "Audio sync reset" else "Audio ${if (next > 0) "+" else ""}$next ms (${if (next > 0) "later" else "earlier"})")
    }

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    private var engine: PlaybackEngine? = null
    private var requested: Channel? = null      // what the user picked (best quality)
    private var playing: Channel? = null        // what we're actually playing (may be a lower variant)
    private var watchdog: Job? = null
    private var retryJob: Job? = null

    private var bufferingSince = 0L
    private var playingSince = 0L
    private var lastPos = -1L
    /** Since when the picture has been completely black (0 = it isn't), and switches made for that. */
    private var blackSince = 0L
    private var blackSwitches = 0
    private var lastPosChange = 0L
    private var retries = 0
    private var vlcFallbackUsed = false
    private var currentUrl: String? = null
    private var altFormatTried = false
    /** Stalls on this stream since the last smooth stretch. */
    private var strikes = 0
    private var lastStallAt = 0L
    /** Set while we keep the player paused so it can build a buffer. */
    private var holdJob: Job? = null

    /** Ranked alternatives (best first) to fall back through if this stream fails. */
    private var candidates: List<Channel> = emptyList()

    fun play(channel: Channel, candidates: List<Channel> = emptyList()) {
        requested = channel
        upgradedFrom = null
        this.candidates = candidates
        vlcFallbackUsed = false
        autoUpgrades = 0
        blackSwitches = 0
        upgradeCheckedFor = null
        start(channel, preferVlc = settings.value.engine == Engine.VLC)
    }

    private var hintRecorded = false

    /** A frame has been drawn for the current stream. */
    private var frameSeen = false
    /** As [frameSeen], but not set by the watchdog giving up: did a picture really arrive? */
    private var frameSeenEver = false
    /** Smooth live viewing not yet handed to the category learner. */
    private var watchedMs = 0L
    private var watchedChannel: Channel? = null

    private fun flushWatch() {
        val ch = watchedChannel; val ms = watchedMs
        watchedMs = 0
        if (ch == null || ms < 10_000 || multiview) return
        val g = PlaybackQueue.gameId?.let { repo.game(it) } ?: return
        runCatching { repo.hints.addWatch(g, ch, (ms / 1000).toInt()) }
    }
    /** The stream we left for an automatic upgrade: go back to it if the new one shows nothing. */
    private var upgradedFrom: Channel? = null

    /** Current escalation (User-Agent / buffers) and the one the running engine was built with. */
    private var tuning = StreamTuning()
    private var engineTuning = StreamTuning()
    private val troubles = ArrayDeque<Long>()
    private var lastEscalationAt = 0L
    private var fixRecorded = false
    private var streamStartedAt = 0L

    /**
     * Count a reconnect / stall / freeze. Three within 2.5 minutes escalate: another User-Agent,
     * a bigger buffer and a longer wait after stalls, then rebuild the player. Returns true when
     * it restarted the stream, so the caller should stop what it was doing.
     */
    private fun noteTrouble(): Boolean {
        if (!settings.value.selfHeal || mode != PlayMode.LIVE) return false
        val now = System.currentTimeMillis()
        // Streams settle in their first seconds: nothing in that time counts.
        if (now - streamStartedAt < 25_000) return false
        playing?.let { runCatching { repo.peaks.record(it, now) } }
        troubles.addLast(now)
        while (troubles.isNotEmpty() && now - troubles.first() > 180_000) troubles.removeFirst()
        // Four real troubles in three minutes: rebuilding the player is a visible break, so be sure.
        if (troubles.size < 4 || now - lastEscalationAt < 45_000 || tuning.level >= StreamTuning.MAX_LEVEL) return false
        // A provider refusing connections isn't fixed by another User-Agent or a bigger buffer.
        if (providerBusyLately()) return false
        val cur = playing ?: return false
        lastEscalationAt = now
        troubles.clear()
        tuning = tuning.next(keepAgent = multiview)
        start(cur, engine?.isVlc == true, keepTuning = true)
        flash("Unstable stream – steadier connection (buffer ×${"%.1f".format(tuning.bufferFactor)}, step ${tuning.level})")
        return true
    }

    private fun start(channel: Channel, preferVlc: Boolean, keepTuning: Boolean = false) {
        if (!keepTuning) { tuning = repo.fixes.get(channel) ?: StreamTuning(); troubles.clear() }
        fixRecorded = false
        streamStartedAt = System.currentTimeMillis()
        flushWatch()
        watchedChannel = channel
        hintRecorded = false
        frameSeen = false
        frameSeenEver = false
        blackSince = 0
        retryJob?.cancel()
        upgradeJob?.cancel(); upgradeJob = null
        endHold()
        playing = channel
        retries = 0
        if (!keepTuning) strikes = 0
        val wantVlc = preferVlc || tuning.vlc
        val startUrl = if (tuning.altFormat) (altUrl(channel.streamUrl) ?: channel.streamUrl) else channel.streamUrl
        currentUrl = startUrl
        altFormatTried = tuning.altFormat
        val current = engine
        if (current == null) {
            com.fitztv.data.QualityScout.activePlayers.incrementAndGet()
            host.acquireWifiBoost()
            repo.probe.cancelInFlight()   // never compete with a quality check for the provider's connection
        }
        // A warm player on this channel takes over; any other one must free its connection first.
        val ready = warm?.takeIf { it.channel.id == channel.id && !wantVlc && !keepTuning && tuning.isDefault }
        warmJob?.cancel(); warmJob = null
        warmTried = false
        if (ready == null) dropWarm() else warm = null
        val e = if (ready != null) {
            current?.release()
            engineTuning = tuning
            ready.engine
        } else if (current != null && current.isVlc == wantVlc && engineTuning.sameBuild(tuning)) current else {
            current?.release()
            engineTuning = tuning
            host.createEngine(wantVlc, if (wantVlc) settings.value.copy(
                userAgent = tuning.userAgent(settings.value.userAgent),
                bufferSeconds = (settings.value.bufferSeconds * tuning.bufferFactor).toInt().coerceAtMost(60),
            ) else settings.value, this, multiview, tuning)
        }
        engine = e
        if (!multiview) PlaybackQueue.channels.indexOfFirst { it.id == channel.id }.takeIf { it >= 0 }?.let {
            PlaybackQueue.index = it
            if (lastIndex >= 0 && it != lastIndex) zapStep = if (it == (lastIndex - 1).mod(PlaybackQueue.channels.size)) -1 else 1
            lastIndex = it
        }
        e.setVolume(volume)
        if (!handleAudioFocus) e.setHandleAudioFocus(false)
        e.setAudioOffsetMs(settings.value.audioOffsets[syncKey(channel)] ?: settings.value.audioOffsetDefault)
        mode = if (channel.vod) PlayMode.VOD else PlayMode.LIVE
        pendingSeekMs = 0
        _state.value = PlayerState(channel = channel, engine = e, buffering = true,
            degraded = requested?.let { it.id != channel.id } ?: false, mode = mode)
        markBuffering(true)
        if (ready == null) e.play(startUrl) else {
            ready.handOver(this)
            e.setHandleAudioFocus(handleAudioFocus)
            if (ready.ready) onPlaying()
            ready.video?.invoke()
        }
        startWatchdog()
    }

    /** Show a transient message on the player. */
    fun flash(msg: String) {
        _state.update { it.copy(message = msg) }
        scope.launch { delay(4_000); _state.update { if (it.message == msg) it.copy(message = null) else it } }
    }

    fun retry() { playing?.let { start(it, engine?.isVlc == true) } }

    // ---- transport: pause / skip / from start / live -------------------------------------

    private var mode = PlayMode.LIVE
    private var archiveStartMs = 0L
    private var pendingSeekMs = 0L

    fun togglePause() {
        val e = engine ?: return
        dropWarm()
        if (holdJob != null) { holdJob?.cancel(); holdJob = null; _state.update { it.copy(paused = true, message = null) }; return }
        if (_state.value.paused) { e.resume(); _state.update { it.copy(paused = false) }; lastPosChange = System.currentTimeMillis() }
        else { e.pause(); _state.update { it.copy(paused = true) } }
    }

    /** Skip back (negative) or forward. Uses the stream's own window, else the provider's catch-up. */
    fun skip(deltaMs: Long) {
        val e = engine ?: return
        val t = e.timeline()
        val now = System.currentTimeMillis()
        when {
            mode == PlayMode.ARCHIVE -> {
                val target = archiveStartMs + t.positionMs + deltaMs
                if (target >= now - 5_000) { goLive(); return }
                if (t.seekable && (t.durationMs == 0L || t.positionMs + deltaMs in 0..t.durationMs)) e.seekTo(t.positionMs + deltaMs)
                else openArchive(target)
            }
            t.seekable -> {
                val target = t.positionMs + deltaMs
                if (t.live && t.durationMs > 0 && target >= t.durationMs - 1_000) { flash("You're watching live"); e.seekToLive(); return }
                if (target < 0 && t.live && playing?.hasCatchup == true) { openArchive(now - (t.durationMs - t.positionMs) + deltaMs); return }
                e.seekTo(target)
            }
            mode == PlayMode.LIVE && playing?.hasCatchup == true -> {
                if (deltaMs > 0) { flash("You're watching live"); return }
                openArchive(now + deltaMs)
            }
            deltaMs > 0 && mode == PlayMode.LIVE -> flash("You're watching live")
            else -> flash("This stream can't rewind (no catch-up). Pause still works.")
        }
    }

    /** Scoring-play times for the game being replayed from the start (see [Moments]). */
    val moments = kotlinx.coroutines.flow.MutableStateFlow<List<Long>>(emptyList())

    /** Jump to the next or previous key moment of a catch-up stream. */
    fun jumpMoment(forward: Boolean) {
        val e = engine ?: return
        if (mode != PlayMode.ARCHIVE) { flash("Key moments work with From start"); return }
        val cur = archiveStartMs + e.timeline().positionMs
        val target = Moments.target(moments.value, cur, forward)
        if (target == null) flash(if (forward) "No later key moments" else "No earlier key moments") else skip(target - cur)
    }

    /** Restart the game (or current programme) from the beginning. */
    fun playFromStart(game: Game?) {
        val e = engine ?: return
        moments.value = emptyList()
        if (game != null) scope.launch { moments.value = com.fitztv.sports.ScoreWatcher.moments(game) }
        val ch = playing ?: return
        val now = System.currentTimeMillis()
        if (mode == PlayMode.VOD) { e.seekTo(0); return }
        val start = game?.startUtcMillis?.takeIf { it < now }
            ?: repo.nowPlaying(ch)?.startMillis
        when {
            ch.hasCatchup && start != null -> { openArchive(start); flash("Playing from the start") }
            e.timeline().seekable && e.seekTo(0) -> flash("Playing from the start of the stream's window")
            else -> flash("Play from start needs a channel with catch-up (TV archive)")
        }
    }

    /** Back to the live edge. */
    fun goLive() {
        val e = engine ?: return
        endHold()
        if (_state.value.paused) { e.resume(); _state.update { it.copy(paused = false) } }
        when (mode) {
            PlayMode.ARCHIVE -> {
                mode = PlayMode.LIVE
                playing?.let { ch -> currentUrl = ch.streamUrl; markBuffering(true); e.play(ch.streamUrl) }
                _state.update { it.copy(mode = PlayMode.LIVE, archiveStartMs = 0, message = "Back to live") }
            }
            PlayMode.LIVE -> { e.seekToLive(); flash("Live") }
            PlayMode.VOD -> Unit
        }
    }

    fun seekTo(positionMs: Long) { engine?.seekTo(positionMs) }

    /** Switch the current live channel to its catch-up archive at wall-clock [targetMs]. */
    private fun openArchive(targetMs: Long) {
        val e = engine ?: return
        val ch = playing ?: return
        endHold()
        val now = System.currentTimeMillis()
        val oldest = now - ch.archiveDays * 86_400_000L
        val target = targetMs.coerceIn(oldest, now - 10_000)
        val startMin = target - target % 60_000   // archives are addressed by the minute
        val duration = ((now - startMin) / 60_000 + 240).toInt()
        val url = Catchup.url(ch, startMin, duration) ?: run { flash("Catch-up isn't available on this channel"); return }
        mode = PlayMode.ARCHIVE
        archiveStartMs = startMin
        pendingSeekMs = target - startMin
        currentUrl = url
        retries = 0
        markBuffering(true)
        e.play(url)
        val zone = settings.value.zone()
        _state.update {
            it.copy(mode = PlayMode.ARCHIVE, archiveStartMs = startMin, paused = false,
                message = "Watching from ${com.fitztv.ui.components.Fmt.time(target, zone, settings.value.use24h)}")
        }
    }

    fun release() {
        flushWatch()
        watchdog?.cancel(); retryJob?.cancel(); upgradeJob?.cancel(); holdJob?.cancel(); holdJob = null
        if (engine != null) { com.fitztv.data.QualityScout.activePlayers.decrementAndGet(); host.releaseWifiBoost() }
        dropWarm()
        engine?.release(); engine = null
        _state.update { it.copy(engine = null) }
        repo.probe.save()
    }

    // ---- EngineCallback ------------------------------------------------------------------

    override fun onBuffering(buffering: Boolean) {
        if (buffering && !_state.value.buffering && !_state.value.paused && holdJob == null && playingSince > 0) {
            markBuffering(true)
            stalled()
            return
        }
        markBuffering(buffering)
    }

    private var countedPlayFor: String? = null

    override fun onPlaying() {
        retries = 0
        playing?.let { ch -> if (countedPlayFor != ch.id) { countedPlayFor = ch.id; repo.probe.recordPlay(ch) } }
        if (pendingSeekMs > 0) { val p = pendingSeekMs; pendingSeekMs = 0; engine?.seekTo(p) }
        markBuffering(false)
        _state.update { it.copy(message = null) }
    }

    override fun onError(kind: ErrorKind, message: String) {
        com.fitztv.data.Diagnostics.log("player", "error $kind ${playing?.label ?: ""}: $message")
        dropWarm()
        when (kind) {
            ErrorKind.ENDED -> when (mode) {
                PlayMode.VOD -> _state.update { it.copy(message = "Replay finished", buffering = false) }
                PlayMode.ARCHIVE -> goLive()        // caught up with live
                PlayMode.LIVE -> engine?.reconnect()
            }
            ErrorKind.BEHIND_LIVE -> engine?.reconnect()
            ErrorKind.UNSUPPORTED -> {
                if (engine?.isVlc == false && settings.value.engine == Engine.AUTO && !vlcFallbackUsed) {
                    vlcFallbackUsed = true
                    _state.update { it.copy(message = "Switching to VLC engine…") }
                    tuning = tuning.copy(vlc = true)
                    playing?.let { start(it, preferVlc = true, keepTuning = true) }
                } else if (!failover("Stream won't play")) scheduleRetry(message)
            }
            ErrorKind.NETWORK -> {
                if (isBusy(message)) {
                    busyAt.addLast(System.currentTimeMillis())
                    if (providerBusyLately() && multiview) flash("Provider refusing streams – too many open for your plan. Close a window or stop another device.")
                }
                scheduleRetry(friendly(message))
            }
        }
    }

    override fun onFirstFrame() {
        if (!frameSeen) com.fitztv.data.Diagnostics.log("zap", "${System.currentTimeMillis() - streamStartedAt} ms to picture: ${playing?.label ?: ""}")
        frameSeen = true; frameSeenEver = true; upgradedFrom = null
    }

    override fun onVideoInfo(width: Int, height: Int, fps: Float, decoder: String?) {
        playing?.let { repo.probe.record(it, height, fps); engine?.bitrateKbps()?.let { b -> repo.probe.recordBitrate(it, b) } }
        if (height > 0 && !multiview && PlaybackQueue.fromStartPending) {
            PlaybackQueue.fromStartPending = false
            scope.launch { delay(500); playFromStart(PlaybackQueue.gameId?.let { repo.game(it) }) }
        }
        if (height > 0) playing?.let { cur ->
            if (upgradeCheckedFor != cur.id && upgradeJob == null) upgradeJob = scope.launch {
                delay(8_000)   // let adaptive HLS ramp up before judging the resolution
                upgradeJob = null
                if (playing?.id == cur.id) maybeUpgrade(cur)
            }
        }
        _state.update { it.copy(width = width, height = height, fps = fps, decoder = decoder ?: it.decoder) }
    }

    // ---- recovery --------------------------------------------------------------------------

    /** HTTP statuses providers answer with when too many streams are open on the account. */
    private fun isBusy(code: String): Boolean = code.contains("BAD_HTTP_STATUS") && Regex("""\b(403|429|458|509|511|5\d\d)\b""").containsMatchIn(code)
    private val busyAt = ArrayDeque<Long>()

    /** True when the provider has refused us twice in 90 s: the shared limit, not a flaky stream. */
    private fun providerBusyLately(): Boolean {
        val now = System.currentTimeMillis()
        while (busyAt.isNotEmpty() && now - busyAt.first() > 90_000) busyAt.removeFirst()
        return busyAt.size >= 2
    }

    private fun friendly(code: String): String = when {
        isBusy(code) -> "provider busy"
        code.contains("BAD_HTTP_STATUS") -> "stream unavailable"
        code.contains("TIMEOUT") -> "network slow"
        code.contains("NETWORK_CONNECTION_FAILED") -> "connection dropped"
        code.contains("FILE_NOT_FOUND") -> "stream offline"
        else -> "connection hiccup"
    }

    private fun scheduleRetry(reason: String) {
        retryJob?.cancel()
        if (noteTrouble()) return
        retries++
        // Never showed a picture and two quick retries failed: it's dead, don't wait for the 10 s check.
        if (retries == 3 && !frameSeen && mode == PlayMode.LIVE && !providerBusyLately() && failover("Stream unavailable")) return
        if (mode == PlayMode.ARCHIVE && retries >= 3) {
            flash("Catch-up unavailable – back to live")
            goLive()
            return
        }
        // Xtream serves every channel as both HLS and MPEG-TS: if one keeps failing, try the other.
        if (retries == 3 && !altFormatTried) {
            altUrl(currentUrl)?.let { alt ->
                altFormatTried = true
                tuning = tuning.copy(altFormat = true)
                currentUrl = alt
                _state.update { it.copy(message = "Trying ${if (alt.endsWith(".ts")) "MPEG-TS" else "HLS"} stream…") }
                engine?.play(alt)
                return
            }
        }
        // After a few failed reconnects, try a different variant of the same channel.
        if (retries == 5 && failover("Stream unavailable")) return
        // The first couple of retries are quick and silent: providers often take a moment to free a slot.
        val wait = if (retries <= 2) 400L else minOf(500L * (1L shl minOf(retries - 1, 4)), 8_000L)
        if (retries > 2) _state.update { it.copy(message = "Reconnecting… ($reason)") }
        retryJob = scope.launch {
            delay(wait)
            if (retries > 6 && engine?.isVlc == false && settings.value.engine == Engine.AUTO && !vlcFallbackUsed) {
                vlcFallbackUsed = true
                tuning = tuning.copy(vlc = true)
                playing?.let { start(it, preferVlc = true, keepTuning = true) }
            } else {
                engine?.reconnect()
            }
        }
    }

    private fun altUrl(url: String?): String? {
        if (url == null || !url.contains("/live/")) return null
        return when {
            url.endsWith(".m3u8") -> url.removeSuffix(".m3u8") + ".ts"
            url.endsWith(".ts") -> url.removeSuffix(".ts") + ".m3u8"
            else -> null
        }
    }

    /**
     * The picture stopped for data. Pause, let the buffer build and carry on from the same spot
     * (a little behind live); the third time, give up on this stream after 10 s.
     */
    private fun stalled() {
        val e = engine ?: return
        val now = System.currentTimeMillis()
        dropWarm()   // the stream on screen needs the bandwidth
        playing?.let { repo.probe.recordStall(it) }
        if (mode != PlayMode.LIVE) return
        if (now - lastStallAt > 5 * 60_000L) strikes = 0
        lastStallAt = now
        strikes++
        com.fitztv.data.Diagnostics.log("player", "stall $strikes on ${playing?.label ?: ""}")
        e.pause()
        _state.update { it.copy(message = if (strikes < 3) "Buffering – will resume where it paused" else "Stream keeps stalling – switching soon") }
        holdJob = scope.launch {
            if (strikes >= 3) {
                delay(10_000)
                holdJob = null
                strikes = 0
                e.resume()   // not every engine un-pauses when the next stream loads
                if (failover("Stream keeps stalling")) return@launch
            } else {
                // Count the hold from when data is flowing again, so there is really that much buffered.
                var waited = 0
                while (bufferingSince > 0 && waited < 10_000) { delay(500); waited += 500 }
                delay(if (strikes == 1) 3_000 else 5_000)
                holdJob = null
            }
            e.resume()
            lastPosChange = System.currentTimeMillis()
            _state.update { it.copy(message = null) }
        }
    }

    /** Drop a buffering pause (the stream is being changed). */
    private fun endHold() {
        if (holdJob == null) return
        holdJob?.cancel(); holdJob = null
        engine?.resume()
    }

    private var upgradeCheckedFor: String? = null
    private var autoUpgrades = 0
    private var upgradeJob: kotlinx.coroutines.Job? = null

    /**
     * Seamless upgrade: once a stream shows its real resolution, if it is lower than another
     * candidate for this game (same or better language, measured — or this one is SD), switch
     * once to the sharper one. At most twice per game so it can't ping-pong.
     */
    private fun maybeUpgrade(cur: Channel) {
        if (upgradeCheckedFor == cur.id || mode != PlayMode.LIVE || candidates.size < 2 || autoUpgrades >= 2) return
        upgradeCheckedFor = cur.id
        val p = repo.probe
        val mine = p.resClass(cur)
        val lang = com.fitztv.data.StreamLanguage.tier(cur)
        val game = PlaybackQueue.gameId?.let { repo.game(it) }
        val curConfirmed = game != null && repo.verdict(cur, game) == com.fitztv.data.GameMatcher.Verdict.CONFIRMED
        val better = candidates.asSequence()
            .filter { it.id != cur.id && !p.recentlyFailed(it) }
            // Only to a stream we're as sure carries this game: never from a confirmed stream to a guess.
            .filter { c ->
                val v = game?.let { repo.verdict(c, it) } ?: com.fitztv.data.GameMatcher.Verdict.UNKNOWN
                v != com.fitztv.data.GameMatcher.Verdict.CONTRADICTED && (!curConfirmed || v == com.fitztv.data.GameMatcher.Verdict.CONFIRMED)
            }
            .filter { com.fitztv.data.StreamLanguage.tier(it) <= lang }
            .filter { !repo.isPriority(cur) || repo.isPriority(it) }   // never leave a priority category
            .filter { p.resClass(it) > mine && (p.isMeasured(it) || mine == 0) }   // a name alone is no reason to leave a working stream
            .maxWithOrNull(compareBy<Channel> { p.resClass(it) }.thenBy { p.isMeasured(it) }.thenBy { p.effectiveKbps(it) })
            ?: return
        autoUpgrades++
        start(better, engine?.isVlc == true)
        upgradedFrom = cur
        _state.update { it.copy(message = "Switched to a sharper stream – ${p.label(better)}") }
    }

    /** The current stream is dead: remember that and move to the next-ranked stream. */
    private fun failover(reason: String): Boolean {
        val cur = playing ?: return false
        com.fitztv.data.Diagnostics.log("player", "failover from ${cur.label}: $reason")
        // A black picture, or none at all, is the stream's fault and is remembered. Stalls and errors can be the network.
        repo.probe.markFailed(cur)
        if (reason == "Black screen") repo.probe.markBlack(cur) else if (reason == "No picture" && busyAt.isEmpty()) repo.probe.markDead(cur)
        dropWarm()
        val next = nextCandidate(cur) ?: return false
        vlcFallbackUsed = false
        // Next few streams in order; the first that really sends data wins (checked together, 3 s at most).
        val pool = run {
            val list = if (candidates.size > 1) candidates else repo.variantsOf(cur)
            val after = list.dropWhile { it.id != next.id }.filter { !repo.probe.recentlyFailed(it) }.take(3)
            after.ifEmpty { listOf(next) }
        }
        retryJob?.cancel()
        _state.update { it.copy(message = "$reason – checking other streams…") }
        retryJob = scope.launch {
            val pick = if (pool.size > 1 && !multiview) repo.probe.firstAlive(pool, settings.value.userAgent) ?: next else next
            start(pick, preferVlc = settings.value.engine == Engine.VLC)
            _state.update { it.copy(degraded = true, message = "$reason – trying ${pick.label}") }
        }
        return true
    }

    /**
     * Next stream down the ranking: the ranked game list when we have one, otherwise other
     * quality variants of this channel. Skips streams that failed recently.
     */
    private fun nextCandidate(cur: Channel): Channel? {
        val pool = if (candidates.size > 1) candidates
        else listOf(cur) + repo.variantsOf(cur).sortedWith(
            compareBy<Channel> { if (repo.probe.resClass(it) == 0) 1 else 0 }
                .thenBy { com.fitztv.data.StreamLanguage.tier(it) }
                .thenByDescending { repo.probe.rank(it) }.thenByDescending { repo.probe.fps(it) }
        )
        val i = pool.indexOfFirst { it.id == cur.id }
        val after = if (i >= 0) pool.drop(i + 1) else pool
        return after.firstOrNull { !repo.probe.recentlyFailed(it) }
            ?: pool.firstOrNull { it.id != cur.id && !repo.probe.recentlyFailed(it) }
    }

    // ---- warm player (fast zap) ----------------------------------------------------------

    private fun dropWarm() {
        warmJob?.cancel(); warmJob = null
        warm?.engine?.release(); warm = null
    }

    /** Once per stream, after it has played smoothly: warm up the next channel if it is safe to. */
    private fun warmNext() {
        val s = settings.value
        val queue = PlaybackQueue.channels
        if (warmTried || !host.canWarm || multiview || !s.fastZap || s.tunneling || s.engine == Engine.VLC) return
        if (mode != PlayMode.LIVE || !handleAudioFocus || providerBusyLately() || queue.size < 2) return
        val cur = playing ?: return
        val next = queue[(PlaybackQueue.index + zapStep).mod(queue.size)]
        if (next.id == cur.id || next.vod || repo.fixes.get(next) != null || repo.probe.recentlyFailed(next)) return
        warmTried = true
        warmJob = scope.launch {
            if (!spareStream(next) || playing?.id != cur.id) return@launch
            var made: WarmPlayer? = null
            made = WarmPlayer(next, host, settings.value) { scope.launch { if (warm === made) dropWarm() } }
            warm = made
            made.start()
        }
    }

    private fun markBuffering(b: Boolean) {
        val now = System.currentTimeMillis()
        if (b) { if (bufferingSince == 0L) bufferingSince = now; playingSince = 0 }
        else { bufferingSince = 0; if (playingSince == 0L) playingSince = now; lastPosChange = now }
        _state.update { it.copy(buffering = b) }
    }

    private fun startWatchdog() {
        watchdog?.cancel()
        lastPos = -1; lastPosChange = System.currentTimeMillis()
        watchdog = scope.launch {
            while (isActive) {
                delay(1_000)
                val e = engine ?: continue
                val now = System.currentTimeMillis()
                // Black screen: no picture at all 10 s after starting (buffering, erroring or blank) – next stream.
                if (!frameSeen && mode == PlayMode.LIVE && !_state.value.paused && now - streamStartedAt > 10_000 && !providerBusyLately()) {
                    frameSeen = true   // one decision per stream
                    val back = upgradedFrom
                    val cur = playing
                    upgradedFrom = null
                    if (back != null && cur != null && back.id != cur.id && !repo.probe.recentlyFailed(back)) {
                        repo.probe.markFailed(cur)
                        start(back, e.isVlc)
                        _state.update { it.copy(message = "Sharper stream showed no picture – back to ${back.label}") }
                    } else if (!failover("No picture")) e.reconnect()
                    continue
                }
                if (bufferingSince > 0 && now - bufferingSince > 10_000 && retryJob?.isActive != true && holdJob == null) {
                    // Stuck buffering: reconnect at the live edge; it counts as another stall.
                    bufferingSince = now
                    stalled()
                    if (strikes < 3) { endHold(); e.reconnect() }
                    continue
                }
                if (_state.value.paused || holdJob != null) {
                    lastPosChange = now
                    _state.update { it.copy(timeline = e.timeline()) }
                    continue
                }
                _state.update { it.copy(timeline = e.timeline()) }
                // Time spent watching (picture on screen, not buffering) teaches which category works.
                if (playingSince > 0 && frameSeen && mode == PlayMode.LIVE && !multiview) {
                    watchedMs += 1_000
                    if (watchedMs >= 60_000) flushWatch()
                }
                // A stream that draws nothing but black for 10 s: next one. At most 3 times per selection,
                // so a device that can't read its video surface doesn't work through the whole list.
                if (playingSince > 0 && frameSeen && mode == PlayMode.LIVE && blackSwitches < 3) {
                    val sampled = playing
                    e.sampleBlack { black ->
                        if (engine === e && playing === sampled) blackSince = if (!black) 0L else if (blackSince == 0L) System.currentTimeMillis() else blackSince
                    }
                    if (blackSince > 0 && now - blackSince >= 10_000) {
                        blackSince = 0
                        blackSwitches++
                        if (failover("Black screen")) continue
                    }
                } else blackSince = 0
                if (playingSince > 0 && frameSeen && now - playingSince > 5_000) warmNext()
                // Half a minute of picture that isn't black: it works, whatever was recorded before.
                if (playingSince > 0 && frameSeenEver && blackSince == 0L && now - playingSince in 30_000..30_999) playing?.let { repo.probe.markPlayed(it) }
                if (playingSince > 0) {
                    val pos = e.positionMs()
                    if (pos != lastPos) { lastPos = pos; lastPosChange = now }
                    else if (now - lastPosChange > 6_000) {
                        // Frozen picture without a buffering event: kick the stream.
                        lastPosChange = now
                        if (noteTrouble()) continue
                        markBuffering(true)   // so the reconnect isn't counted a second time
                        stalled()
                        if (strikes < 3) { endHold(); _state.update { it.copy(message = "Picture froze – reconnecting") }; e.reconnect() }
                        continue
                    }
                    // An escalated tuning that then played smoothly for 2 minutes is remembered for this channel.
                    if (!fixRecorded && !tuning.isDefault && now - playingSince > 120_000) {
                        fixRecorded = true
                        playing?.let { runCatching { repo.fixes.remember(it, tuning) } }
                    }
                    // Played smoothly for 3 minutes: remember this channel for the league / teams.
                    if (!hintRecorded && !multiview && mode == PlayMode.LIVE && !_state.value.degraded && now - playingSince > 90_000) {
                        hintRecorded = true
                        val ch = playing
                        val g = PlaybackQueue.gameId?.let { repo.game(it) }
                        if (ch != null && g != null) runCatching {
                            repo.hints.record(g, ch, _state.value.height, _state.value.fps, repo.matcher.looksLikeEvent(ch.name))
                        }
                    }
                }
            }
        }
    }
}

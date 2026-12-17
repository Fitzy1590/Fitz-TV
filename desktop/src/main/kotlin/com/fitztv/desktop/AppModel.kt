package com.fitztv.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.type
import com.fitztv.data.Channel
import com.fitztv.data.Game
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import com.fitztv.player.EngineCallback
import com.fitztv.player.EngineHost
import com.fitztv.player.GameCycle
import com.fitztv.player.KeyMap
import com.fitztv.player.OverlayState
import com.fitztv.player.PlaybackController
import com.fitztv.player.PlaybackEngine
import com.fitztv.player.PlaybackQueue
import com.fitztv.player.StreamTuning
import com.fitztv.player.WatchAction
import com.fitztv.player.WatchMenu
import com.sun.jna.Native
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Canvas
import java.io.File

enum class Screen { WATCH, SETTINGS }

/** Creates the mpv engine on the video canvas. libVLC fallback is not wired on desktop yet, so a "VLC" request still gets mpv. */
class MpvHost(private val canvas: Canvas) : EngineHost {
    override fun createEngine(vlc: Boolean, settings: com.fitztv.data.AppSettings, callback: EngineCallback, multiview: Boolean, tuning: StreamTuning): PlaybackEngine =
        MpvEngine(Native.getComponentID(canvas), callback, System.getenv("LOCALAPPDATA")?.let { File(it, "FitzTV/mpv.log") })
}

/** Everything the watch screen, overlay and settings share: what plays, which menus are open, keys, refresh. */
class AppModel(val platform: DesktopPlatform, val settings: SettingsStore, val repo: Repository, private val scope: CoroutineScope, private val canvas: Canvas) {
    private val prefs = platform.prefs("desktop")
    val ctl = PlaybackController(MpvHost(canvas), repo, settings, scope)

    var keys by mutableStateOf(KeyMap.decode(prefs.getString("keys")))
    var overlay by mutableStateOf(OverlayState())
    var screen by mutableStateOf(Screen.WATCH)
    var game by mutableStateOf<Game?>(null)
    var streams by mutableStateOf<List<Channel>>(emptyList())
    var streamIdx by mutableStateOf(0)
    var notice by mutableStateOf<String?>(null)
    var busy by mutableStateOf<String?>(null)
    var typing by mutableStateOf(false)
    var rebinding by mutableStateOf<WatchAction?>(null)
    var rebindNote by mutableStateOf<String?>(null)
    var diag by mutableStateOf(false)
    var isFullscreen = false
    /** true = enter fullscreen, false = leave, null = toggle. Set by the window. */
    var fullscreenHook: (Boolean?) -> Unit = {}
    private var lastGameId: String? = null

    fun start() {
        scope.launch(Dispatchers.IO) { runCatching { repo.loadFromDisk() } }
        scope.launch { while (true) { delay(45_000); withContext(Dispatchers.IO) { runCatching { repo.refreshLiveScores() } } } }
    }

    /** Sports refresh: matched sports channels and today's games. Runs on launch. */
    fun sportsRefresh() {
        if (busy != null || settings.value.sources.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            busy = "Sports refresh…"
            runCatching { repo.refreshChannelList(); repo.refreshSchedule() }.onFailure { notice = "Refresh failed: ${it.message}" }
            busy = null
        }
    }

    /** Full refresh: whole playlist, guide and replay library. */
    fun fullRefresh() {
        if (busy != null || settings.value.sources.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            busy = "Full refresh…"
            runCatching { repo.refreshIfStale(force = true) }.onFailure { notice = "Refresh failed: ${it.message}" }
            busy = null
        }
    }

    fun openSettings() { stop(); screen = Screen.SETTINGS }

    fun stop() { ctl.release(); game = null; streams = emptyList(); overlay = OverlayState() }

    fun shutdown() { runCatching { ctl.release() } }

    private suspend fun awaitCanvas() { while (!canvas.isDisplayable) delay(50) }

    private fun begin(c: Channel, candidates: List<Channel>) {
        scope.launch { awaitCanvas(); ctl.play(c, candidates) }
    }

    fun playGame(g: Game, goFullscreen: Boolean = true) {
        scope.launch {
            notice = "Finding streams for ${g.matchup}…"
            val route = withContext(Dispatchers.IO) { runCatching { repo.route(g) }.getOrNull() }
            val ranked = (route as? Repository.Route.Streams)?.ranked
            if (ranked.isNullOrEmpty()) { notice = "No stream found for ${g.matchup} yet. Try Full refresh, or closer to kick-off."; return@launch }
            game?.takeIf { it.id != g.id }?.let { lastGameId = it.id }
            game = g; streams = ranked; streamIdx = 0; notice = null
            PlaybackQueue.replace(ranked, 0, g.id)
            begin(ranked[0], ranked.drop(1))
            if (goFullscreen) fullscreenHook(true)
            overlay = OverlayState().input(System.currentTimeMillis())
        }
    }

    fun playChannel(c: Channel, goFullscreen: Boolean = true) {
        val g = repo.gameFor(c)
        game?.takeIf { it.id != g?.id }?.let { lastGameId = it.id }
        game = g; streams = listOf(c); streamIdx = 0; notice = null
        PlaybackQueue.replace(listOf(c), 0, g?.id)
        begin(c, repo.variantsOf(c))
        if (goFullscreen) fullscreenHook(true)
        overlay = OverlayState().input(System.currentTimeMillis())
    }

    fun stepStream(delta: Int) {
        if (streams.size < 2) { notice = "No other stream for this game"; return }
        streamIdx = Math.floorMod(streamIdx + delta, streams.size)
        val c = streams[streamIdx]
        begin(c, streams.filter { it.id != c.id })
    }

    private fun liveList() = repo.liveNow(null)

    fun stepGame(delta: Int) {
        val cur = game ?: return
        val next = GameCycle.step(liveList(), cur, delta)
        if (next == null) notice = "No other live game in this sport" else playGame(next, goFullscreen = false)
    }

    fun jumpLive(i: Int) { liveList().getOrNull(i)?.let { playGame(it, goFullscreen = false) } }

    fun lastGame() { lastGameId?.let { repo.game(it) }?.let { playGame(it, goFullscreen = false) } ?: run { notice = "No previous game" } }

    fun toggleMute() { (ctl.state.value.engine as? MpvEngine)?.let { it.setMuted(!it.info.value.muted) } }

    fun resetKeys() { keys = KeyMap.DEFAULT; prefs.putString("keys", keys.encode()); rebindNote = null }

    fun onPad(a: PadAction) {
        val t = System.currentTimeMillis()
        when (a) {
            PadAction.MENU -> overlay = overlay.toggle(WatchMenu.POPUP, t)
            PadAction.BACK -> { val (s, closed) = overlay.back(t); overlay = s; if (!closed && isFullscreen) fullscreenHook(false) }
            else -> overlay = overlay.input(t)
        }
    }

    /** Shared by the main window and the overlay window (either may hold focus). */
    fun onKey(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        val text = java.awt.event.KeyEvent.getKeyText(e.key.nativeKeyCode)
        rebinding?.let { a ->
            if (text != "Escape") {
                val (k, displaced) = keys.rebind(a, text)
                keys = k; prefs.putString("keys", k.encode())
                rebindNote = displaced?.let { "$text was ${it.label}: that action is now unbound." }
            }
            rebinding = null
            return true
        }
        if (screen != Screen.WATCH || typing || e.isCtrlPressed || e.isAltPressed) return false
        if (text == "F3") { diag = !diag; return true }
        val t = System.currentTimeMillis()
        if (text.length == 1 && text[0] in '1'..'9' && keys.actionFor(text) == null) { overlay = overlay.input(t); jumpLive(text[0] - '1'); return true }
        val a = keys.actionFor(text) ?: return false
        overlay = overlay.input(t)
        when (a) {
            WatchAction.QUICK_MENU -> overlay = overlay.toggle(WatchMenu.POPUP, t)
            WatchAction.TRAY -> overlay = overlay.toggle(WatchMenu.TRAY, t)
            // Esc closes one menu and never touches the stream; with no menu open it leaves fullscreen.
            WatchAction.BACK -> { val (s, closed) = overlay.back(t); overlay = s; if (!closed) { if (isFullscreen) fullscreenHook(false) else return false } }
            WatchAction.MUTE -> toggleMute()
            WatchAction.FULLSCREEN -> fullscreenHook(null)
            WatchAction.PAUSE -> ctl.togglePause()
            WatchAction.NEXT_GAME -> stepGame(1)
            WatchAction.PREV_GAME -> stepGame(-1)
            WatchAction.NEXT_STREAM -> stepStream(1)
            WatchAction.PREV_STREAM -> stepStream(-1)
            WatchAction.LAST_GAME -> lastGame()
        }
        return true
    }
}

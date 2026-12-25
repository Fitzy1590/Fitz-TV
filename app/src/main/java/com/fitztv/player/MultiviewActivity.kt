package com.fitztv.player

import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import com.fitztv.ui.screens.focusRestorerCompat
import com.fitztv.FitzApp
import com.fitztv.data.Game
import com.fitztv.data.GameState
import com.fitztv.ui.components.NeonSurface
import com.fitztv.ui.components.Pill
import com.fitztv.ui.theme.FitzTheme
import com.fitztv.ui.theme.Neon
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the multiview overlay is doing. */
data class MvUi(
    val focus: Int = 0,
    val audio: Int = 0,
    /** Shown briefly after input; hidden = completely clean full screen. */
    val chrome: Boolean = true,
    val menu: Boolean = false,
    val picker: Boolean = false,
    /** "Move" mode: arrows swap the focused window with its neighbour. */
    val moving: Boolean = false,
    val tick: Int = 0,
    /** e.g. the provider only allows 1 stream at once. */
    val warning: String? = null,
)

/**
 * Full-screen multiview: 1–4 games at once. Arrows move between windows, OK puts the sound on
 * that window, MENU / long-press OK opens the window menu (move, make big, change game,
 * remove, full screen). Each window is its own player with the same anti-buffering logic.
 */
class MultiviewActivity : ComponentActivity() {
    private val app get() = FitzApp.instance
    private val controllers = HashMap<String, PlaybackController>()
    private val ui = MutableStateFlow(MvUi())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            FitzTheme {
                MultiviewScreen(controllers = { id -> controllerFor(id) }, uiFlow = ui, onPick = ::addGame, onRestore = ::restoreGames, onClose = ::finish)
            }
        }
        lifecycleScope.launch { Multiview.slots.collect { syncPlayers() } }
        // A game in a window has ended: say so, so it can be swapped (window menu › Change game).
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                app.repo.games.collect { gs ->
                    val over = Multiview.slots.value.filter { s -> s.id !in endedSeen && s.game != null && gs.firstOrNull { it.id == s.game?.id }?.gameState == GameState.FINAL }
                    if (over.isEmpty()) return@collect
                    endedSeen += over.map { it.id }
                    val msg = "${over.first().title} has ended – select it, press OK, then Change game"
                    ui.update { it.copy(warning = msg) }
                    launch { delay(12_000); ui.update { if (it.warning == msg) it.copy(warning = null) else it } }
                }
            }
        }
    }

    private val endedSeen = HashSet<String>()

    /** Brings back the last multiview's games that are still live (up to 4 windows). */
    private fun restoreGames(list: List<Game>) {
        ui.update { it.copy(picker = false, menu = false) }
        lifecycleScope.launch {
            list.forEach { g -> Multiview.slotFor(g, app.repo.rankedStreams(g))?.let { Multiview.add(it) } }
        }
    }

    private fun controllerFor(id: String): PlaybackController? = controllers[id]

    private fun syncPlayers() {
        val slots = Multiview.slots.value
        if (slots.isEmpty()) { finish(); return }
        // Stop windows that were removed, start new ones.
        (controllers.keys - slots.map { it.id }.toSet()).forEach { controllers.remove(it)?.release() }
        slots.forEach { s ->
            if (s.id !in controllers) {
                val c = PlaybackController(com.fitztv.player.AndroidEngineHost(this), app.repo, app.settings, lifecycleScope, multiview = true)
                controllers[s.id] = c
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) c.play(s.channels.first(), s.channels)
            }
        }
        ui.update { it.copy(focus = it.focus.coerceIn(0, slots.lastIndex), audio = it.audio.coerceIn(0, slots.lastIndex), tick = it.tick + 1) }
        applyAudio()
    }

    private fun applyAudio() {
        val slots = Multiview.slots.value
        slots.forEachIndexed { i, s -> controllers[s.id]?.setVolume(if (i == ui.value.audio) 1f else 0f) }
    }

    override fun onStart() {
        super.onStart()
        Multiview.slots.value.forEach { s -> controllers[s.id]?.play(s.channels.first(), s.channels) }
        applyAudio()
    }

    override fun onStop() {
        super.onStop()
        controllers.values.forEach { it.release() }
    }

    override fun onDestroy() {
        super.onDestroy()
        controllers.values.forEach { it.release() }
        controllers.clear()
    }

    private fun addGame(game: Game) {
        val replacing = ui.value.menu          // "Change game" opens the picker with the menu flag set
        val focus = ui.value.focus
        ui.update { it.copy(picker = false, menu = false) }
        lifecycleScope.launch {
            val ranked = app.repo.rankedStreams(game)
            val slot = Multiview.slotFor(game, ranked) ?: return@launch
            if (replacing || Multiview.slots.value.size >= Multiview.MAX) Multiview.replace(focus, slot) else Multiview.add(slot)
        }
    }

    private fun neighbour(i: Int, keyCode: Int, n: Int): Int = when (n) {
        4 -> if (Multiview.bigLayout.value) when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (i == 0) 1 else i
            KeyEvent.KEYCODE_DPAD_UP -> if (i >= 2) i - 1 else i
            else -> if (i in 1..2) i + 1 else i
        } else when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (i % 2 == 1) i - 1 else i
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (i % 2 == 0) i + 1 else i
            KeyEvent.KEYCODE_DPAD_UP -> if (i >= 2) i - 2 else i
            else -> if (i < 2) i + 2 else i
        }
        3 -> when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (i == 0) 1 else i
            KeyEvent.KEYCODE_DPAD_UP -> if (i == 2) 1 else i
            else -> if (i == 1) 2 else i
        }
        else -> when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> (i - 1).coerceAtLeast(0)
            else -> (i + 1).coerceAtMost(n - 1)
        }
    }

    private var okArmed = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val u = ui.value
        if (u.menu || u.picker) { okArmed = false; return super.dispatchKeyEvent(event) }
        val n = Multiview.slots.value.size
        if (event.action == KeyEvent.ACTION_DOWN) {
            ui.update { it.copy(chrome = true, tick = it.tick + 1) }
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    val target = neighbour(u.focus, event.keyCode, n)
                    if (u.moving && target != u.focus) {
                        Multiview.swap(u.focus, target)
                        val audio = when (u.audio) { u.focus -> target; target -> u.focus; else -> u.audio }
                        ui.update { it.copy(focus = target, audio = audio) }
                        applyAudio()
                    } else {
                        // Selecting a window moves the sound to it.
                        ui.update { it.copy(focus = target, audio = target) }
                        applyAudio()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { if (event.repeatCount == 0) okArmed = true; return true }   // acted on at release

                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { ui.update { it.copy(menu = true) }; return true }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    Multiview.slots.value.getOrNull(u.audio)?.let { controllers[it.id]?.togglePause() }; return true
                }
            }
        }
        if (event.action == KeyEvent.ACTION_UP && event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER)) {
            // Only a press that started here (not the release of a menu selection) opens the menu.
            if (!okArmed) return true
            okArmed = false
            // A normal press of OK opens the window menu (on release, so the press doesn't also pick an item).
            if (u.moving) ui.update { it.copy(moving = false) } else ui.update { it.copy(menu = true, chrome = true) }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Window menu actions. */
    internal fun menuAction(action: String) {
        val u = ui.value
        val slots = Multiview.slots.value
        val slot = slots.getOrNull(u.focus)
        ui.update { it.copy(menu = false) }
        when (action) {
            "move" -> ui.update { it.copy(moving = true) }
            "big" -> { Multiview.swap(u.focus, 0); ui.update { it.copy(focus = 0, audio = if (it.audio == u.focus) 0 else if (it.audio == 0) u.focus else it.audio) }; applyAudio() }
            "audio" -> { ui.update { it.copy(audio = it.focus) }; applyAudio() }
            "change" -> ui.update { it.copy(picker = true, menu = true) }
            "add" -> ui.update { it.copy(picker = true) }
            "ticker" -> Multiview.ticker.update { !it }
            "layout" -> { Multiview.bigLayout.update { !it }; ui.update { it.copy(tick = it.tick + 1) } }
            "next" -> slot?.let { s -> controllers[s.id]?.let { c -> val list = s.channels; val cur = c.state.value.channel; val i = list.indexOfFirst { it.id == cur?.id }; c.play(list[(i + 1).mod(list.size)], list) } }
            "remove" -> Multiview.remove(u.focus)
            "full" -> slot?.let { s ->
                PlaybackQueue.launch(this, s.channels, 0, s.game?.id)
                Multiview.clear(); finish()
            }
        }
    }

    internal val uiState get() = ui
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MultiviewScreen(
    controllers: (String) -> PlaybackController?,
    uiFlow: MutableStateFlow<MvUi>,
    onPick: (Game) -> Unit,
    onRestore: (List<Game>) -> Unit,
    onClose: () -> Unit,
) {
    val slots by Multiview.slots.collectAsStateWithLifecycle()
    val u by uiFlow.collectAsStateWithLifecycle()
    val bigLayout by Multiview.bigLayout.collectAsStateWithLifecycle()
    val activity = androidx.compose.ui.platform.LocalContext.current as MultiviewActivity
    LaunchedEffect(u.tick, u.chrome) { if (u.chrome) { delay(3_500); uiFlow.update { it.copy(chrome = false) } } }
    BackHandler(enabled = u.menu || u.picker || u.moving) { uiFlow.update { it.copy(menu = false, picker = false, moving = false) } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val tile: @Composable (Int, Modifier) -> Unit = { i, m ->
            val s = slots[i]
            val c = controllers(s.id)
            val st = c?.state?.collectAsStateWithLifecycle()?.value
            Box(m.background(Color.Black)) {
                st?.engine?.let { e ->
                    key(e) { AndroidView(factory = { e.view.also { v -> (v.parent as? ViewGroup)?.removeView(v) } }, modifier = Modifier.fillMaxSize()) }
                }
                val focused = u.focus == i
                if (u.chrome || u.moving) {
                    Box(Modifier.fillMaxSize().border(if (focused) 3.dp else 0.dp, if (u.moving && focused) Neon.Text else if (focused) Neon.Purple else Color.Transparent))
                    Row(Modifier.align(Alignment.TopStart).padding(8.dp).background(Neon.Bg.copy(alpha = 0.7f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (u.audio == i) { androidx.tv.material3.Icon(com.fitztv.ui.components.Glyph.Sound, "Sound on", tint = Neon.Text, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)) }
                        val g = s.game
                        Text(
                            if (g != null && g.gameState != GameState.PRE && g.home.isNotBlank()) "${g.awayShort} ${g.awayScore ?: ""}–${g.homeScore ?: ""} ${g.homeShort}" else s.title,
                            color = Neon.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, style = com.fitztv.ui.components.Tabular,
                        )
                    }
                } else {
                    // Clean view: score stays visible; channel windows show only the sound mark.
                    Row(Modifier.align(Alignment.TopStart).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (u.audio == i && slots.size > 1) { androidx.tv.material3.Icon(com.fitztv.ui.components.Glyph.Sound, "Sound on", tint = Neon.Text, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)) }
                        com.fitztv.ui.components.ScorePill(s.game, compact = true)
                    }
                }
                // Score cards only in the window with sound.
                if (u.audio == i) com.fitztv.ui.components.ScoreAnimationHost(s.game, Modifier.align(Alignment.BottomStart).padding(8.dp), compact = slots.size > 1)
                if (st?.buffering == true) {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        androidx.compose.material3.CircularProgressIndicator(color = Neon.Purple, modifier = Modifier.width(36.dp).height(36.dp))
                        Text(st.message ?: "Connecting…", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                } else st?.message?.let { m ->
                    Text(m, color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
        }
        // Layouts: 1 = full, 2 = side by side, 3 = one big + two stacked, 4 = 2×2. No gaps, truly full screen.
        when (slots.size) {
            0 -> Unit
            1 -> tile(0, Modifier.fillMaxSize())
            2 -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                tile(0, Modifier.weight(1f).fillMaxHeight()); tile(1, Modifier.weight(1f).fillMaxHeight())
            }
            3 -> Row(Modifier.fillMaxSize()) {
                tile(0, Modifier.weight(2f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight()) { tile(1, Modifier.weight(1f).fillMaxWidth()); tile(2, Modifier.weight(1f).fillMaxWidth()) }
            }
            else -> if (bigLayout) Row(Modifier.fillMaxSize()) {
                tile(0, Modifier.weight(2f).fillMaxHeight())   // 2:1 keeps the three small windows 16:9
                Column(Modifier.weight(1f).fillMaxHeight()) { (1..3).forEach { tile(it, Modifier.weight(1f).fillMaxWidth()) } }
            } else Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f)) { tile(0, Modifier.weight(1f).fillMaxHeight()); tile(1, Modifier.weight(1f).fillMaxHeight()) }
                Row(Modifier.weight(1f)) { tile(2, Modifier.weight(1f).fillMaxHeight()); tile(3, Modifier.weight(1f).fillMaxHeight()) }
            }
        }

        val games by FitzApp.instance.repo.games.collectAsStateWithLifecycle()
        val tickerOn by Multiview.ticker.collectAsStateWithLifecycle()
        val tickerText = remember(games, slots) { Multiview.tickerText(games) }
        if (tickerOn && tickerText.isNotBlank()) {
            Text(
                tickerText, color = Neon.Text, fontSize = 14.sp, maxLines = 1, style = com.fitztv.ui.components.Tabular,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Neon.Bg.copy(alpha = 0.85f))
                    .padding(horizontal = 48.dp, vertical = 8.dp).basicMarquee(iterations = Int.MAX_VALUE),
            )
        }

        if (u.chrome && !u.menu && !u.picker) {
            Text(
                if (u.moving) "Move mode: arrows swap this window · OK when done"
                else "Arrows select a window and its sound · OK opens the window menu",
                color = Neon.TextDim, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = if (tickerOn && tickerText.isNotBlank()) 52.dp else 12.dp).background(Neon.Bg.copy(alpha = 0.75f), RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        u.warning?.let { w ->
            Text(w, color = Color.White, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.TopCenter).padding(12.dp).background(Neon.Live.copy(alpha = 0.85f), RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 8.dp))
        }

        if (u.menu && !u.picker) {
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            Column(
                Modifier.align(Alignment.Center).width(380.dp).background(Neon.Bg2.copy(alpha = 0.96f), RoundedCornerShape(16.dp)).border(1.dp, Neon.Line, RoundedCornerShape(16.dp)).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(slots.getOrNull(u.focus)?.title ?: "", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Neon.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val items = buildList {
                    // Order: add a game, move, change game, then the rest.
                    if (slots.size < Multiview.MAX) add(Triple("add", com.fitztv.ui.components.Glyph.Multiview, "Add another game"))
                    add(Triple("move", com.fitztv.ui.components.Glyph.Move, "Move this window"))
                    add(Triple("change", com.fitztv.ui.components.Glyph.Swap, "Change game in this window"))
                    add(Triple("audio", com.fitztv.ui.components.Glyph.Sound, "Sound on this window"))
                    add(Triple("ticker", com.fitztv.ui.components.Glyph.Stats, if (Multiview.ticker.value) "Hide live scores bar" else "Show live scores bar"))
                    if (slots.size == Multiview.MAX) add(Triple("layout", com.fitztv.ui.components.Glyph.Multiview, if (bigLayout) "Show as 2×2 grid" else "Show one big + three"))
                    if (slots.size >= 3 && u.focus != 0) add(Triple("big", com.fitztv.ui.components.Glyph.Big, "Make this the big window"))
                    add(Triple("next", com.fitztv.ui.components.Glyph.NextStream, "Try next stream for this game"))
                    add(Triple("full", com.fitztv.ui.components.Glyph.Fullscreen, "Watch this one full screen"))
                    add(Triple("remove", com.fitztv.ui.components.Glyph.Remove, "Remove this window"))
                }
                items.forEachIndexed { i, (k, icon, label) ->
                    NeonSurface(onClick = { activity.menuAction(k) }, modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier), radius = 8.dp) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            androidx.tv.material3.Icon(icon, null, tint = Neon.TextDim, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(label, fontSize = 15.sp)
                        }
                    }
                }
            }
        }

        // "Change game" (menu flag set) replaces one window: no restore offer there.
        if (u.picker) GamePicker(onPick = onPick, onRestore = if (u.menu) null else onRestore, modifier = Modifier.align(Alignment.Center))
    }
}

/** Live and upcoming games (favourites first) plus quick channels, for filling a window. */
@Composable
private fun GamePicker(onPick: (Game) -> Unit, onRestore: ((List<Game>) -> Unit)?, modifier: Modifier) {
    val app = FitzApp.instance
    val games by app.repo.games.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val now = System.currentTimeMillis()
    val list = remember(games) {
        // Games already on screen are left out.
        val shown = Multiview.slots.value.mapNotNull { it.game?.id }.toSet()
        games.filter { it.id !in shown && (it.gameState == GameState.LIVE || (it.gameState == GameState.PRE && it.startUtcMillis - now < 6 * 3_600_000L)) }
            .sortedWith(compareByDescending<Game> { settings.isFavourite(it) }.thenBy { it.gameState != GameState.LIVE }.thenBy { it.startUtcMillis })
    }
    // The last multiview's games that are live and not on screen yet.
    val last = remember(games) {
        val shown = Multiview.slots.value.mapNotNull { it.game?.id }.toSet()
        settings.multiviewGames.mapNotNull { id -> games.firstOrNull { it.id == id } }.filter { it.gameState == GameState.LIVE && it.id !in shown }
    }
    val restore = onRestore?.takeIf { last.isNotEmpty() }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(50); runCatching { first.requestFocus() } }
    Column(modifier.width(560.dp).background(Neon.Bg2.copy(alpha = 0.97f), RoundedCornerShape(16.dp)).border(1.dp, Neon.Line, RoundedCornerShape(16.dp)).padding(20.dp)) {
        Text("Choose a game", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Neon.Text)
        Spacer(Modifier.height(12.dp))
        if (restore != null) {
            NeonSurface(onClick = { restore(last) }, modifier = Modifier.fillMaxWidth().focusRequester(first), radius = 10.dp) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.tv.material3.Icon(com.fitztv.ui.components.Glyph.Multiview, null, tint = Neon.Purple, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Bring back your last multiview: " + last.joinToString(", ") { it.matchup }, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (list.isEmpty()) Text("No live or upcoming games", color = Neon.TextDim)
        LazyColumn(Modifier.heightIn(max = 460.dp).focusRestorerCompat(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list.withIndex().toList(), key = { it.value.id }) { (i, g) ->
                NeonSurface(onClick = { onPick(g) }, modifier = Modifier.fillMaxWidth().then(if (i == 0 && restore == null) Modifier.focusRequester(first) else Modifier), radius = 10.dp) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (settings.isFavourite(g)) { androidx.tv.material3.Icon(com.fitztv.ui.components.Glyph.Star, "My team", tint = Neon.Purple, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)) }
                        Pill(g.league, Neon.TextDim)
                        Spacer(Modifier.width(8.dp))
                        Text(g.matchup, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (g.gameState == GameState.LIVE) "Live" else com.fitztv.ui.components.Fmt.time(g.startUtcMillis, settings.zone(), settings.use24h),
                            color = if (g.gameState == GameState.LIVE) Neon.Live else Neon.TextDim, fontSize = 13.sp, style = com.fitztv.ui.components.Tabular)
                    }
                }
            }
        }
    }
}

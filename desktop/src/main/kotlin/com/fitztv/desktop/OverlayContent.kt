package com.fitztv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fitztv.data.GameState
import com.fitztv.player.WatchMenu
import kotlinx.coroutines.flow.MutableStateFlow

private val blankCursor: java.awt.Cursor = java.awt.Toolkit.getDefaultToolkit()
    .createCustomCursor(java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB), java.awt.Point(0, 0), "blank")

/**
 * Drawn in the see-through window over the video. Layout is one vertical stack, never overlapping parts:
 * top = score pill + stream info, middle = quick popup (left), bottom = tray above the control bar.
 * Idle: nothing but the picture (pointer hidden); any input shows the HUD for 1.5 s.
 */
@Composable
fun OverlayContent(m: AppModel, pad: XInputPad) {
    val st by m.ctl.state.collectAsState()
    val games by m.repo.games.collectAsState()
    val set by m.settings.state.collectAsState()
    val eng = st.engine as? MpvEngine
    val info by (eng?.info ?: remember { MutableStateFlow(MpvInfo()) }).collectAsState()
    val focus = LocalFocusManager.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(100) } }
    LaunchedEffect(pad) {
        pad.actions.collect { a ->
            when (a) {
                PadAction.LEFT -> focus.moveFocus(FocusDirection.Left)
                PadAction.RIGHT -> focus.moveFocus(FocusDirection.Right)
                PadAction.UP -> focus.moveFocus(FocusDirection.Up)
                PadAction.DOWN -> focus.moveFocus(FocusDirection.Down)
                PadAction.SELECT -> {}
                else -> m.onPad(a)
            }
        }
    }

    val ov = m.overlay
    val playing = st.channel != null
    val menus = ov.menus.isNotEmpty()
    val hud = ov.hudVisible(now) || menus || !playing || st.paused
    val g = m.game?.let { cur -> games.firstOrNull { it.id == cur.id } ?: cur }
    val zone = set.zone()

    Box(
        Modifier.fillMaxSize()
            .then(if (hud) Modifier else Modifier.pointerHoverIcon(PointerIcon(blankCursor)))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Final)
                        val t = System.currentTimeMillis()
                        m.overlay = m.overlay.input(t)
                        // A press nothing else used = left click on the picture: open the guide tray.
                        if (e.type == PointerEventType.Press && e.changes.none { it.isConsumed } && m.overlay.menus.isEmpty()) m.overlay = m.overlay.toggle(WatchMenu.TRAY, t)
                    }
                }
            }
            .onPreviewKeyEvent { m.onKey(it) },
    ) {
        // Centre: state of the stream.
        val centre = m.notice ?: st.message ?: if (!playing) "Pick a game from the menu (G) or the guide (Tab)." else if (st.buffering) "Buffering…" else null
        centre?.let {
            Text(it, color = Color.White, fontSize = 16.sp, modifier = Modifier.align(Alignment.Center).padding(32.dp).background(Slate.copy(alpha = 0.8f), RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 10.dp))
        }

        if (hud) {
            // Top row: score pill left, stream info right. Separate boxes in one Row so they can never overlap.
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                if (g != null && set.scorePill) {
                    val away = g.awayShort.ifBlank { g.away }; val home = g.homeShort.ifBlank { g.home }
                    val line = g.scoreText()?.let { "$away  ${g.awayScore}  –  ${g.homeScore}  $home" } ?: g.matchup
                    Column(Modifier.background(Slate.copy(alpha = 0.85f), RoundedCornerShape(10.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(line, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(if (g.gameState == GameState.LIVE) g.statusText.ifBlank { "LIVE" } else g.league, color = Emerald, fontSize = 12.sp)
                    }
                } else Box {}
                st.channel?.let { c ->
                    val q = if (st.height > 0) "${st.height}p" + (if (st.fps > 0) "${Math.round(st.fps)}" else "") else ""
                    Column(Modifier.background(Slate.copy(alpha = 0.85f), RoundedCornerShape(10.dp)).padding(horizontal = 14.dp, vertical = 8.dp), horizontalAlignment = Alignment.End) {
                        Text(c.label, color = Color.White, fontSize = 14.sp, maxLines = 1)
                        Text(listOf(if (m.streams.size > 1) "stream ${m.streamIdx + 1}/${m.streams.size}" else "", q, if (st.degraded) "lower quality" else "").filter { it.isNotBlank() }.joinToString(" · "), color = Dim, fontSize = 12.sp)
                    }
                }
            }
        }

        if (WatchMenu.POPUP in ov.menus) {
            val live = remember(games, set) { m.repo.liveNow(null) }
            Column(
                Modifier.align(Alignment.CenterStart).padding(start = 24.dp, top = 96.dp, bottom = 120.dp).width(340.dp).fillMaxHeight()
                    .background(Slate.copy(alpha = 0.92f), RoundedCornerShape(12.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("LIVE NOW", color = Teal, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                if (live.isEmpty()) Text("No live games right now.", color = Dim, fontSize = 13.sp)
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(live, key = { it.id }) { x -> GameRow(x, m.game?.id == x.id, zone, set.use24h) { m.playGame(x, goFullscreen = false); m.overlay = m.overlay.back(System.currentTimeMillis()).first } }
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (WatchMenu.TRAY in ov.menus) Tray(m, games, g?.sport, zone, set.use24h)
            if (hud) Row(
                Modifier.align(Alignment.CenterHorizontally).background(Slate.copy(alpha = 0.85f), RoundedCornerShape(12.dp)).padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Btn(if (st.paused || info.paused) "Play" else "Pause") { m.ctl.togglePause() }
                Btn(if (info.muted) "Unmute" else "Mute") { m.toggleMute() }
                Btn("◀ Stream") { m.stepStream(-1) }
                Btn("Stream ▶") { m.stepStream(1) }
                Btn("Games", WatchMenu.POPUP in ov.menus) { m.overlay = m.overlay.toggle(WatchMenu.POPUP, System.currentTimeMillis()) }
                Btn("Guide", WatchMenu.TRAY in ov.menus) { m.overlay = m.overlay.toggle(WatchMenu.TRAY, System.currentTimeMillis()) }
                Btn(if (m.isFullscreen) "Exit full screen" else "Full screen") { m.fullscreenHook(null) }
            }
        }

        if (m.diag) Column(
            Modifier.align(Alignment.TopStart).padding(top = 90.dp, start = 16.dp).widthIn(max = 520.dp)
                .background(Slate.copy(alpha = 0.85f), RoundedCornerShape(8.dp)).padding(10.dp),
        ) {
            mono("hwdec ${info.hwdec.ifBlank { "-" }} · vo ${info.vo.ifBlank { "-" }}")
            mono("video ${info.width}x${info.height} @ ${"%.2f".format(info.fps)}${if (info.buffering) " (buffering)" else ""}")
            mono("pad ${if (pad.connected >= 0) "pad ${pad.connected}" else "none"} · engine ${eng?.name ?: "-"}")
        }
    }
}

/** Full bottom tray: sport chips, then one row of game cards (live first, then by kick-off). Esc closes it; 1-9 jump to live games. */
@Composable
private fun Tray(m: AppModel, games: List<com.fitztv.data.Game>, current: com.fitztv.sports.Sport?, zone: java.time.ZoneId, h24: Boolean) {
    val set by m.settings.state.collectAsState()
    val now = System.currentTimeMillis()
    val pool = remember(games, set) { games.filter { it.gameState != GameState.FINAL && it.startUtcMillis < now + 36 * 3_600_000 && set.showInGuide(it) } }
    val sports = remember(pool) { pool.map { it.sport }.distinct() }
    var pick by remember(current, sports) { mutableStateOf(current?.takeIf { it in sports } ?: sports.firstOrNull()) }
    val cards = remember(pool, pick) {
        pool.filter { pick == null || it.sport == pick }.sortedWith(compareBy<com.fitztv.data.Game>({ it.gameState != GameState.LIVE }, { it.startUtcMillis }))
    }
    Column(Modifier.fillMaxWidth().background(Slate.copy(alpha = 0.92f), RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("GUIDE", color = Teal, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(sports) { s -> Btn(s.label, s == pick) { pick = s } } }
        }
        if (cards.isEmpty()) Text("No games for this sport in the next 36 hours.", color = Dim, fontSize = 13.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(cards, key = { it.id }) { g -> GameRow(g, m.game?.id == g.id, zone, h24, Modifier.width(260.dp)) { m.playGame(g, goFullscreen = false); m.overlay = m.overlay.copy(menus = emptyList()) } }
        }
        Text("Esc back · 1-9 live games · Left/Right games · Up/Down streams", color = Dim, fontSize = 12.sp)
    }
}

@Composable
private fun mono(t: String) = Text(t, color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 12.sp)

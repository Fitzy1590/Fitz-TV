package com.fitztv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import com.fitztv.platform.KeyValueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import java.awt.Canvas

/** Window state the app reopens in: floating size and position (kept while fullscreen), and whether it was fullscreen or maximised. */
private fun savedPlacement(p: KeyValueStore) = when (p.getString("placement")) {
    "Fullscreen" -> WindowPlacement.Fullscreen
    "Maximized" -> WindowPlacement.Maximized
    else -> WindowPlacement.Floating
}

private fun onAnyScreen(x: Float, y: Float): Boolean =
    java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { it.defaultConfiguration.bounds.contains(x.toInt() + 40, y.toInt() + 40) }

fun main() {
    // Compose's default Direct3D 12 renderer crashed in skiko-windows-x64.dll (makeDirectXSurface) on an AMD Ryzen AI MAX+ 395 /
    // Radeon 8060S at startup. The UI is light, so default to Skiko's software renderer; override with SKIKO_RENDER_API=OPENGL.
    if (System.getProperty("skiko.renderApi") == null && System.getenv("SKIKO_RENDER_API") == null) System.setProperty("skiko.renderApi", "SOFTWARE_FAST")
    val platform = DesktopPlatform()
    val settings = SettingsStore(platform)
    val repo = Repository(platform, settings)
    val pad = XInputPad().also { it.start() }
    val prefs = platform.prefs("desktop")
    application {
        val w = prefs.getString("w")?.toFloatOrNull() ?: 1280f
        val h = prefs.getString("h")?.toFloatOrNull() ?: 720f
        val x = prefs.getString("x")?.toFloatOrNull()
        val y = prefs.getString("y")?.toFloatOrNull()
        val state = rememberWindowState(
            placement = savedPlacement(prefs), size = DpSize(w.dp, h.dp),
            position = if (x != null && y != null && onAnyScreen(x, y)) WindowPosition(x.dp, y.dp) else WindowPosition.Aligned(Alignment.Center),
        )
        val canvas = remember { Canvas().apply { background = java.awt.Color.BLACK } }
        val scope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
        val model = remember { AppModel(platform, settings, repo, scope, canvas).also { it.start() } }
        var before by remember { mutableStateOf(WindowPlacement.Floating) }
        model.isFullscreen = state.placement == WindowPlacement.Fullscreen
        model.fullscreenHook = { want ->
            val enter = want ?: (state.placement != WindowPlacement.Fullscreen)
            if (enter && state.placement != WindowPlacement.Fullscreen) { before = state.placement; state.placement = WindowPlacement.Fullscreen }
            else if (!enter && state.placement == WindowPlacement.Fullscreen) state.placement = before
        }
        LaunchedEffect(state) {
            snapshotFlow { Triple(state.placement, state.size, state.position) }.collect { (p, s, pos) ->
                prefs.putString("placement", p.name)
                if (p == WindowPlacement.Floating) {
                    prefs.putString("w", s.width.value.toString()); prefs.putString("h", s.height.value.toString())
                    (pos as? WindowPosition.Absolute)?.let { a -> prefs.putString("x", a.x.value.toString()); prefs.putString("y", a.y.value.toString()) }
                }
            }
        }
        val sources by settings.state.collectAsState()
        // Sports refresh runs by itself at launch and whenever a source is added.
        LaunchedEffect(sources.sources) { if (sources.sources.isNotEmpty()) model.sportsRefresh() }

        Window(
            onCloseRequest = { model.shutdown(); exitApplication() },
            state = state, title = "Fitz TV", onPreviewKeyEvent = { model.onKey(it) },
        ) {
            if (sources.sources.isEmpty()) SettingsScreen(model, firstRun = true)
            else if (model.screen == Screen.SETTINGS) SettingsScreen(model, firstRun = false)
            else WatchScreen(model, state, canvas, pad)
        }
    }
}

/** Docked menu + video while windowed; video alone (overlay on top) while a game plays fullscreen. */
@Composable
private fun FrameWindowScope.WatchScreen(m: AppModel, state: WindowState, canvas: Canvas, pad: XInputPad) {
    val st by m.ctl.state.collectAsState()
    val fullscreen = state.placement == WindowPlacement.Fullscreen
    val showSide = !(fullscreen && st.channel != null)
    var bounds by remember { mutableStateOf(java.awt.Rectangle(0, 0, 640, 360)) }
    var windowVisible by remember { mutableStateOf(true) }
    Row(Modifier.fillMaxSize().background(Color.Black)) {
        if (showSide) SidePanel(m, Modifier.width(360.dp).fillMaxHeight())
        Box(Modifier.weight(1f).fillMaxHeight().background(Color.Black)) { SwingPanel(factory = { canvas }, modifier = Modifier.fillMaxSize()) }
    }
    // Keep the overlay glued to the video area.
    LaunchedEffect(Unit) {
        while (true) {
            if (canvas.isShowing) {
                val p = canvas.locationOnScreen
                val r = java.awt.Rectangle(p.x, p.y, canvas.width, canvas.height)
                if (r != bounds) bounds = r
            }
            windowVisible = (window.extendedState and java.awt.Frame.ICONIFIED) == 0 && window.isShowing
            delay(100)
        }
    }
    // An undecorated, transparent, modeless dialog OWNED by the main window: no taskbar entry, minimises with it, stays above it.
    val owner = window
    DialogWindow(
        visible = windowVisible && bounds.width > 50,
        create = {
            ComposeDialog(owner, java.awt.Dialog.ModalityType.MODELESS).apply {
                isUndecorated = true; isTransparent = true; isResizable = false
                bounds = java.awt.Rectangle(bounds)
            }
        },
        dispose = ComposeDialog::dispose,
        update = { it.bounds = java.awt.Rectangle(bounds) },
    ) { OverlayContent(m, pad) }
}

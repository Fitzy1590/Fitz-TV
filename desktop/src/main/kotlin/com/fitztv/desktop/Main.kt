package com.fitztv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.window.application
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.runtime.collectAsState
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import com.fitztv.player.EngineCallback
import com.fitztv.player.WatchAction
import com.fitztv.player.ErrorKind
import com.sun.jna.Native
import kotlinx.coroutines.delay
import java.awt.Canvas
import java.io.File

/** D1 spike (windows/SPEC.md section 7.4): one window, mpv in a native child, an owned see-through overlay, XInput. */
fun main() {
    // Compose's default Direct3D 12 renderer crashed in skiko-windows-x64.dll (makeDirectXSurface) on an AMD Ryzen AI MAX+ 395 /
    // Radeon 8060S at startup. The UI is light, so default to Skiko's software renderer; override with SKIKO_RENDER_API=OPENGL.
    if (System.getProperty("skiko.renderApi") == null && System.getenv("SKIKO_RENDER_API") == null) System.setProperty("skiko.renderApi", "SOFTWARE_FAST")
    val platform = DesktopPlatform()
    val settings = SettingsStore(platform)
    val repo = Repository(platform, settings)
    val pad = XInputPad().also { it.start() }
    application {
        val state = rememberWindowState(size = DpSize(1280.dp, 720.dp), position = WindowPosition.Aligned(Alignment.Center))
        var engine by remember { mutableStateOf<MpvEngine?>(null) }
        var failure by remember { mutableStateOf<String?>(null) }
        val canvas = remember { Canvas().apply { background = java.awt.Color.BLACK } }
        var bounds by remember { mutableStateOf(java.awt.Rectangle(0, 0, 640, 360)) }
        val ctl = remember { WatchController() }
        val act: (WatchAction) -> Unit = { a ->
            val e = engine
            when (a) {
                WatchAction.MUTE -> e?.setMuted(!e.info.value.muted)
                WatchAction.PAUSE -> e?.let { if (it.info.value.paused) it.resume() else it.pause() }
                WatchAction.FULLSCREEN -> state.placement = if (state.placement == WindowPlacement.Fullscreen) WindowPlacement.Floating else WindowPlacement.Fullscreen
                WatchAction.BACK -> if (state.placement == WindowPlacement.Fullscreen) state.placement = WindowPlacement.Floating
                else -> {}
            }
        }
        var windowVisible by remember { mutableStateOf(true) }
        // The app plays only what the user adds: nothing until a source exists, then the first channel found (D2 replaces this with the guide).
        val sources by settings.state.collectAsState()
        val channels by repo.channels.collectAsState()
        val url = channels.firstOrNull { !it.vod }?.streamUrl
        LaunchedEffect(sources.sources) { if (sources.sources.isNotEmpty()) runCatching { repo.refreshChannelList() } }

        Window(
            onCloseRequest = { engine?.release(); engine = null; exitApplication() },
            state = state, title = "Fitz TV", onPreviewKeyEvent = { ctl.onKey(it, act) },
        ) {
            if (sources.sources.isEmpty()) { SourcesScreen(settings); return@Window }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                SwingPanel(factory = { canvas }, modifier = Modifier.fillMaxSize())
                if (url == null) Text("Loading channels…", color = Color.White, modifier = Modifier.align(Alignment.Center))
                failure?.let { Text(it, color = Color(0xFFF59E0B), modifier = Modifier.align(Alignment.Center).padding(32.dp)) }
            }

            // Start mpv once the Canvas has a native window and a channel is known; later channels reuse the engine.
            LaunchedEffect(url) {
                if (url == null) return@LaunchedEffect
                while (!canvas.isDisplayable) delay(50)
                engine?.let { it.play(url); return@LaunchedEffect }
                val hwnd = Native.getComponentID(canvas)
                engine = try {
                    MpvEngine(hwnd, object : EngineCallback {
                        override fun onBuffering(buffering: Boolean) {}
                        override fun onPlaying() {}
                        override fun onError(kind: ErrorKind, message: String) {}
                        override fun onVideoInfo(width: Int, height: Int, fps: Float, decoder: String?) {}
                    }, System.getenv("LOCALAPPDATA")?.let { File(it, "FitzTV/mpv.log") }).also { it.play(url) }
                } catch (t: Throwable) { failure = t.message ?: t.toString(); null }
            }
            // Keep the overlay glued to the video area.
            LaunchedEffect(Unit) {
                while (true) {
                    if (canvas.isShowing) {
                        val p = canvas.locationOnScreen
                        val r = java.awt.Rectangle(p.x, p.y, canvas.width, canvas.height)
                        if (r != bounds) bounds = r
                    }
                    windowVisible = !window.isMinimized() && window.isShowing
                    delay(100)
                }
            }

            // The overlay: an undecorated, transparent, modeless dialog OWNED by the main window, so it has no
            // taskbar entry, minimises with it and stays above it. To the user it is part of the one window.
            val owner = window
            DialogWindow(
                visible = windowVisible && url != null,
                create = {
                    ComposeDialog(owner, java.awt.Dialog.ModalityType.MODELESS).apply {
                        isUndecorated = true; isTransparent = true; isResizable = false
                        bounds = java.awt.Rectangle(bounds)
                    }
                },
                dispose = ComposeDialog::dispose,
                update = { it.bounds = java.awt.Rectangle(bounds) },
            ) { OverlayContent(engine, pad, url.orEmpty(), ctl, act) }
        }
    }
}

private fun java.awt.Frame.isMinimized() = (extendedState and java.awt.Frame.ICONIFIED) != 0

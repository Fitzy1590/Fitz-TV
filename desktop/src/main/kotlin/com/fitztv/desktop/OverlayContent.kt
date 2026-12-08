package com.fitztv.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Teal = Color(0xFF00F2FE)
private val Slate = Color(0xFF0F172A)

/**
 * What the spike must prove: this text and these buttons are visible over the video, and the controller moves
 * focus between the buttons (D-pad or stick), A presses the focused one.
 */
@Composable
fun OverlayContent(engine: MpvEngine?, pad: XInputPad, url: String) {
    val info by (engine?.info ?: remember { kotlinx.coroutines.flow.MutableStateFlow(MpvInfo()) }).collectAsState()
    val focus = LocalFocusManager.current
    val first = remember { FocusRequester() }
    var press by remember { mutableStateOf<(() -> Unit)?>(null) }
    var lastPad by remember { mutableStateOf("none yet") }
    var presses by remember { mutableStateOf(0) }

    LaunchedEffect(Unit) { first.requestFocus() }
    LaunchedEffect(pad) {
        pad.actions.collect { a ->
            lastPad = a.name
            when (a) {
                PadAction.LEFT -> focus.moveFocus(FocusDirection.Left)
                PadAction.RIGHT -> focus.moveFocus(FocusDirection.Right)
                PadAction.UP -> focus.moveFocus(FocusDirection.Up)
                PadAction.DOWN -> focus.moveFocus(FocusDirection.Down)
                PadAction.SELECT -> press?.invoke()
                else -> {}
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.TopStart).padding(16.dp).widthIn(max = 560.dp)
                .background(Slate.copy(alpha = 0.78f), RoundedCornerShape(8.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("D1 SPIKE OVERLAY", color = Teal, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            mono("hwdec-current : ${info.hwdec.ifBlank { "(none yet)" }}")
            mono("vo            : ${info.vo.ifBlank { "(none yet)" }}")
            mono("video         : ${info.width}x${info.height} @ ${"%.2f".format(info.fps)} fps")
            mono("position      : ${info.positionMs / 1000.0} s${if (info.buffering) "  (buffering)" else ""}")
            mono("pad           : ${if (pad.connected >= 0) "pad ${pad.connected}" else "not found"}, last ${lastPad}")
            mono("button presses: $presses")
            mono("url           : ${url.take(60)}")
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(24.dp)
                .background(Slate.copy(alpha = 0.78f), RoundedCornerShape(12.dp)).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SpikeButton("Pause / Play", Modifier.focusRequester(first), onPress = { presses++; if (info.paused) engine?.resume() else engine?.pause() }) { press = it }
            SpikeButton("Mute", onPress = { presses++; engine?.setMuted(!info.muted) }) { press = it }
            SpikeButton("Back 10 s", onPress = { presses++; engine?.seekTo((info.positionMs - 10_000).coerceAtLeast(0)) }) { press = it }
        }
    }
}

@Composable
private fun mono(t: String) = Text(t, color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 13.sp)

/** 44 dp minimum target; focus = 2 dp teal border (project rule). */
@Composable
private fun SpikeButton(label: String, modifier: Modifier = Modifier, onPress: () -> Unit, onFocused: (() -> Unit) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.heightIn(min = 44.dp).widthIn(min = 120.dp)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused(onPress) }
            .border(BorderStroke(if (focused) 2.dp else 1.dp, if (focused) Teal else Color(0x66FFFFFF)), RoundedCornerShape(8.dp))
            .clickable { onPress() }
            .focusable()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, fontSize = 16.sp) }
}

package com.fitztv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fitztv.data.Game
import com.fitztv.data.GameState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val Slate = Color(0xFF0F172A)
val Teal = Color(0xFF00F2FE)
val Emerald = Color(0xFF10B981)
val Amber = Color(0xFFF59E0B)
val Dim = Color(0xFFA0B3B6)

/** 44 dp minimum target; focus or hover = 2 dp teal border (project rule). */
@Composable
fun Pressable(onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val src = remember { MutableInteractionSource() }
    val hover by src.collectIsHoveredAsState()
    val on = focused || hover || selected
    Box(
        modifier.heightIn(min = 44.dp)
            .onFocusChanged { focused = it.isFocused }
            .hoverable(src)
            .background(if (selected) Color(0xFF0A3A34) else Color.Transparent, RoundedCornerShape(8.dp))
            .border(if (on) 2.dp else 1.dp, if (on) Teal else Color(0x66FFFFFF), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center, content = content,
    )
}

@Composable
fun Btn(label: String, selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Pressable(onClick, modifier, selected) { Text(label, color = if (selected) Teal else Color.White, fontSize = 15.sp) }

fun fmtStart(ms: Long, zone: ZoneId, h24: Boolean): String =
    DateTimeFormatter.ofPattern(if (h24) "EEE HH:mm" else "EEE h:mm a", Locale.ENGLISH).format(Instant.ofEpochMilli(ms).atZone(zone))

fun Game.scoreText(): String? = if (homeScore != null && awayScore != null) "$awayScore - $homeScore" else null

@Composable
fun GameRow(g: Game, selected: Boolean, zone: ZoneId, h24: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Pressable(onClick, modifier.fillMaxWidth(), selected) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(g.matchup, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                val sub = if (g.gameState == GameState.LIVE) g.statusText.ifBlank { "LIVE" } else fmtStart(g.startUtcMillis, zone, h24)
                Text("${g.league} · $sub", color = Dim, fontSize = 12.sp, maxLines = 1)
            }
            g.scoreText()?.let { Text(it, color = if (g.gameState == GameState.LIVE) Emerald else Dim, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp)) }
        }
    }
}

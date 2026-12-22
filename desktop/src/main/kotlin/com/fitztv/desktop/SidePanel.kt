package com.fitztv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fitztv.data.GameState

/** Docked menu while windowed: Live now, Guide (upcoming), Channels (search). Fullscreen hides it; G and Tab bring the same lists back as overlays. */
@Composable
fun SidePanel(m: AppModel, modifier: Modifier = Modifier) {
    var tab by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    val games by m.repo.games.collectAsState()
    val channels by m.repo.channels.collectAsState()
    val st by m.settings.state.collectAsState()
    val status by m.repo.status.collectAsState()
    val zone = st.zone()
    DisposableEffect(Unit) { onDispose { m.typing = false } }

    Column(modifier.background(Slate).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("FITZ TV", color = Teal, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Btn("Settings") { m.openSettings() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Btn("Live now", tab == 0) { tab = 0 }
            Btn("Guide", tab == 1) { tab = 1 }
            Btn("Channels", tab == 2) { tab = 2 }
        }
        (m.busy ?: status)?.let { Text(it, color = Amber, fontSize = 12.sp) }
        m.notice?.let { Text(it, color = Amber, fontSize = 12.sp) }

        when (tab) {
            0 -> {
                val live = remember(games, st) { m.repo.liveNow(null) }
                if (live.isEmpty()) Empty(if (channels.isEmpty()) "No channels yet. Settings › Refresh › Full refresh." else "No live games right now. Check Guide, or browse Channels.")
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(live, key = { it.id }) { g -> GameRow(g, m.game?.id == g.id, zone, st.use24h) { m.playGame(g) } }
                }
            }
            1 -> {
                val now = System.currentTimeMillis()
                val upcoming = remember(games, st) {
                    games.filter { it.gameState == GameState.PRE && it.startUtcMillis > now - 600_000 && it.startUtcMillis < now + 36 * 3_600_000 && st.showInGuide(it) }
                        .sortedBy { it.startUtcMillis }
                }
                if (upcoming.isEmpty()) Empty("Nothing scheduled in the next 36 hours for your sports.")
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(upcoming, key = { it.id }) { g -> GameRow(g, m.game?.id == g.id, zone, st.use24h) { m.playGame(g) } }
                }
            }
            else -> {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, label = { Text("Search channels") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().onFocusChanged { m.typing = it.isFocused },
                )
                val found = remember(channels, query) {
                    val q = query.trim().lowercase()
                    channels.filter { !it.vod && (q.isEmpty() || it.label.lowercase().contains(q) || it.group.lowercase().contains(q)) }.take(200)
                }
                if (found.isEmpty()) Empty(if (channels.isEmpty()) "No channels loaded yet." else "No channel matches.")
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(found, key = { it.id }) { c ->
                        Pressable({ m.playChannel(c) }, Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(c.label, color = Color.White, fontSize = 15.sp, maxLines = 1)
                                Text(c.group, color = Dim, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Empty(text: String) { Text(text, color = Dim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp)); Spacer(Modifier) }

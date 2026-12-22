package com.fitztv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fitztv.player.WatchAction

/** Sources (first run shows only this), Keyboard rebinding and the two refreshes. */
@Composable
fun SettingsScreen(m: AppModel, firstRun: Boolean) {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize().background(Color(0xFF070B0F))) {
        if (!firstRun) Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("← Back to watching") { m.rebinding = null; m.screen = Screen.WATCH }
            Btn("Sources", tab == 0) { tab = 0 }
            Btn("Keyboard", tab == 1) { tab = 1 }
            Btn("Refresh", tab == 2) { tab = 2 }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (if (firstRun) 0 else tab) {
                0 -> SourcesScreen(m.settings)
                1 -> KeysTab(m)
                else -> RefreshTab(m)
            }
        }
    }
}

@Composable
private fun KeysTab(m: AppModel) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Keyboard", color = Teal, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Click an action, then press the key you want. Esc cancels. 1-9 jump to the nth live game unless you bind them.", color = Dim, fontSize = 13.sp)
        WatchAction.values().forEach { a ->
            val waiting = m.rebinding == a
            Pressable({ m.rebinding = a; m.rebindNote = null }, Modifier.fillMaxWidth(), waiting) {
                Row(Modifier.fillMaxWidth()) {
                    Text(a.label, color = Color.White, modifier = Modifier.weight(1f))
                    Text(if (waiting) "Press a key…" else m.keys.keyFor(a).ifBlank { "unbound" }, color = if (waiting) Amber else Teal, fontWeight = FontWeight.Bold)
                }
            }
        }
        m.rebindNote?.let { Text(it, color = Amber, fontSize = 13.sp) }
        Btn("Reset to defaults") { m.resetKeys() }
    }
}

@Composable
private fun RefreshTab(m: AppModel) {
    val report by m.repo.guideReport.collectAsState()
    val status by m.repo.status.collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Refresh", color = Teal, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Sports refresh runs by itself at launch: sports channels and today's games. Full refresh reloads the whole playlist, TV guide and replays (slower, uses a provider connection).", color = Dim, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Sports refresh") { m.sportsRefresh() }
            Btn("Full refresh") { m.fullRefresh() }
        }
        (m.busy ?: status)?.let { Text(it, color = Amber, fontSize = 14.sp) }
        report?.let { Text(it, color = Dim, fontSize = 12.sp) }
        m.notice?.let { Text(it, color = Amber, fontSize = 13.sp) }
    }
}

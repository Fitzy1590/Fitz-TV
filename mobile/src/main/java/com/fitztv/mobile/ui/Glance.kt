package com.fitztv.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.fitztv.data.Game
import com.fitztv.sports.Leagues
import com.fitztv.sports.StandingsClient
import com.fitztv.ui.components.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "At a glance" under the hero: next games with a countdown (tap for streams) and the top of the ladder. */
@Composable
fun GlancePanels(next: List<Game>, league: String?, now: Long, onPick: (Game) -> Unit) {
    if (next.isEmpty() && league == null) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (next.isNotEmpty()) Panel("Starting soon") {
            next.forEach { g ->
                NeonCard(onClick = { onPick(g) }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(g.league, color = Neon.TextDim, fontSize = 12.sp, maxLines = 1, modifier = Modifier.width(56.dp))
                        Text(g.matchup, color = Neon.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(Fmt.countdown(g.startUtcMillis, now), color = Neon.Purple, fontSize = 14.sp, fontWeight = FontWeight.Medium, style = Tabular)
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        if (league != null) Ladder(league)
    }
}

@Composable
private fun Ladder(league: String) {
    val table by produceState<StandingsClient.Table?>(null, league) {
        value = Leagues.byName(league)?.let { lg -> withContext(Dispatchers.IO) { runCatching { StandingsClient.fetch(lg).firstOrNull() }.getOrNull() } }
    }
    val t = table ?: return
    // One column: points where the league has them, else win %, else wins.
    val col = listOf("PTS", "P", "PCT", "W").firstNotNullOfOrNull { h -> t.headers.indexOf(h).takeIf { it >= 0 } } ?: (t.headers.size - 1)
    Panel("$league ladder · ${t.headers.getOrNull(col) ?: ""}") {
        t.rows.take(5).forEachIndexed { i, r ->
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", color = Neon.TextDim, fontSize = 13.sp, style = Tabular, modifier = Modifier.width(24.dp))
                r.logo?.let { AsyncImage(it, null, Modifier.size(20.dp), contentScale = ContentScale.Fit) } ?: Spacer(Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(r.team, color = Neon.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(r.values.getOrNull(col) ?: "", color = Neon.Text, fontSize = 14.sp, style = Tabular, textAlign = TextAlign.End, modifier = Modifier.width(56.dp))
            }
        }
    }
}

@Composable
private fun Panel(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Neon.Bg2, RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(title.uppercase(), color = Neon.TextDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

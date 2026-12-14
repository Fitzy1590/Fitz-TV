package com.fitztv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.fitztv.data.Game
import com.fitztv.sports.Leagues
import com.fitztv.sports.StandingsClient
import com.fitztv.ui.components.Fmt
import com.fitztv.ui.components.NeonSurface
import com.fitztv.ui.components.Tabular
import com.fitztv.ui.theme.Neon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "At a glance" panels under the hero: the next games with a countdown (select opens the stream
 * list) and, with one sport chosen, the top of its main league's ladder (display only).
 */
@Composable
fun GlanceRow(next: List<Game>, league: String?, now: Long, onPick: (Game) -> Unit) {
    if (next.isEmpty() && league == null) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (next.isNotEmpty()) Panel("Starting soon", Modifier.weight(1f)) {
            Column(Modifier.focusRestorerCompat(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                next.forEach { g ->
                    NeonSurface(onClick = { onPick(g) }, modifier = Modifier.fillMaxWidth(), radius = 8.dp) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(g.league, color = Neon.TextDim, fontSize = 13.sp, maxLines = 1, modifier = Modifier.width(72.dp))
                            Text(g.matchup, color = Neon.Text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(Fmt.countdown(g.startUtcMillis, now), color = Neon.Purple, fontSize = 15.sp, fontWeight = FontWeight.Medium, style = Tabular)
                        }
                    }
                }
            }
        }
        if (league != null) Ladder(league, Modifier.weight(1f))
    }
}

@Composable
private fun Ladder(league: String, modifier: Modifier) {
    val table by produceState<StandingsClient.Table?>(null, league) {
        value = Leagues.byName(league)?.let { lg -> withContext(Dispatchers.IO) { runCatching { StandingsClient.fetch(lg).firstOrNull() }.getOrNull() } }
    }
    val t = table ?: return
    // One column: points where the league has them, else win %, else wins.
    val col = listOf("PTS", "P", "PCT", "W").firstNotNullOfOrNull { h -> t.headers.indexOf(h).takeIf { it >= 0 } } ?: (t.headers.size - 1)
    Panel("$league ladder · ${t.headers.getOrNull(col) ?: ""}", modifier) {
        t.rows.take(5).forEachIndexed { i, r ->
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", color = Neon.TextDim, fontSize = 14.sp, style = Tabular, modifier = Modifier.width(28.dp))
                r.logo?.let { AsyncImage(it, null, Modifier.size(22.dp), contentScale = ContentScale.Fit) } ?: Spacer(Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(r.team, color = Neon.Text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(r.values.getOrNull(col) ?: "", color = Neon.Text, fontSize = 15.sp, style = Tabular, textAlign = TextAlign.End, modifier = Modifier.width(64.dp))
            }
        }
    }
}

@Composable
private fun Panel(title: String, modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.background(Neon.Surface, RoundedCornerShape(12.dp)).padding(16.dp)) {
        Text(title.uppercase(), color = Neon.TextDim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

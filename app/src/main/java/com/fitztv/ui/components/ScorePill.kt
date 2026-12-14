package com.fitztv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.fitztv.data.Game
import com.fitztv.data.GameState
import com.fitztv.ui.theme.Neon

/**
 * Small always-on score: team-colour bar, short name and score per side, then the clock.
 * Live and finished games with two teams only; otherwise nothing.
 */
@Composable
fun ScorePill(game: Game?, modifier: Modifier = Modifier, compact: Boolean = false) {
    if (game == null || game.home.isBlank() || game.gameState == GameState.PRE) return
    val size: TextUnit = if (compact) 13.sp else 18.sp
    val bar: Dp = if (compact) 14.dp else 20.dp
    Row(
        modifier.background(Neon.Bg.copy(alpha = 0.82f), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Side(game.awayShort.ifBlank { game.away }, game.awayScore, teamColor(game.awayColor, Neon.TextFaint), size, bar)
        Spacer(Modifier.width(12.dp))
        Side(game.homeShort.ifBlank { game.home }, game.homeScore, teamColor(game.homeColor, Neon.TextFaint), size, bar)
        Spacer(Modifier.width(12.dp))
        Text(
            if (game.gameState == GameState.LIVE) game.statusText.ifBlank { "Live" } else "Final",
            color = if (game.gameState == GameState.LIVE) Neon.Live else Neon.TextDim,
            fontSize = if (compact) 12.sp else 14.sp, maxLines = 1, style = Clock,
        )
    }
}

@Composable
private fun Side(name: String, score: String?, color: Color, size: TextUnit, bar: Dp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(bar).background(color, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(6.dp))
        Text(name, color = Neon.Text, fontSize = size, fontWeight = FontWeight.Medium, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Text(score ?: "0", color = Neon.Text, fontSize = size, fontWeight = FontWeight.SemiBold, style = Tabular)
    }
}

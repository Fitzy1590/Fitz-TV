package com.fitztv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Text
import com.fitztv.FitzApp
import com.fitztv.data.Game
import com.fitztv.ui.components.NeonSurface
import com.fitztv.ui.theme.Neon

/** Recent alerts, opened from the badge in the top bar. OK watches that game. */
@Composable
fun AlertsDialog(app: FitzApp, onGame: (Game) -> Unit, onDone: () -> Unit) {
    // The list as it was when opened: a new alert can't move the row under the highlight.
    val list = remember { app.alerts.inbox.value }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { app.alerts.markSeen(); runCatching { focus.requestFocus() } }
    Dialog(onDismissRequest = onDone) {
        Column(
            Modifier.width(640.dp).background(Neon.Bg2, RoundedCornerShape(16.dp)).border(1.dp, Neon.Line, RoundedCornerShape(16.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Alerts", fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = Neon.Text)
            LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(list) { i, a ->
                    NeonSurface(
                        onClick = { onDone(); onGame(a.game) },
                        modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(focus) else Modifier), radius = 10.dp,
                    ) { Text(a.text, fontSize = 16.sp, color = Neon.Text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
                }
            }
            Text("OK to watch · Back to close", fontSize = 13.sp, color = Neon.TextDim)
        }
    }
}

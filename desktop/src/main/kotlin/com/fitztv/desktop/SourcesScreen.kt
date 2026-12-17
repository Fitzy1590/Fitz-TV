package com.fitztv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fitztv.data.SettingsStore
import com.fitztv.data.Source
import com.fitztv.data.SourceType
import com.fitztv.sources.M3uParser
import com.fitztv.sources.XtreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private val Bg = Color(0xFF070B0F)
private val Surface = Color(0xFF0F161D)
private val Accent = Color(0xFF00E5C3)
private val Dim = Color(0xFFA0B3B6)
private val Text0 = Color(0xFFE6F4F4)
private val Bad = Color(0xFFE5484D)

/** First-run and Settings › Sources: the app only ever plays what you add here (Xtream Codes login or an M3U link). */
@Composable
fun SourcesScreen(settings: SettingsStore) {
    val s by settings.state.collectAsState()
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(SourceType.XTREAM) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    fun fail(m: String) { message = m; isError = true; busy = false }

    Box(Modifier.fillMaxSize().background(Bg), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("FITZ TV", color = Accent, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text(if (s.sources.isEmpty()) "Add your IPTV provider to start watching." else "Your sources", color = Text0, fontSize = 18.sp)

            s.sources.forEach { src ->
                Row(Modifier.fillMaxWidth().background(Surface, RoundedCornerShape(8.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(src.name, color = Text0, fontWeight = FontWeight.SemiBold)
                        Text(if (src.type == SourceType.XTREAM) "Xtream · ${src.url}" else "M3U playlist", color = Dim, fontSize = 12.sp)
                    }
                    TextButton(onClick = { settings.update { it.copy(sources = it.sources.filter { x -> x.id != src.id }) } }, modifier = Modifier.heightIn(min = 44.dp)) { Text("Remove", color = Bad) }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TypeChip("Xtream Codes", type == SourceType.XTREAM) { type = SourceType.XTREAM; message = null }
                TypeChip("M3U link", type == SourceType.M3U) { type = SourceType.M3U; message = null }
            }
            Field("Name (optional)", name) { name = it }
            if (type == SourceType.XTREAM) {
                Field("Server URL (http://host:port)", url) { url = it }
                Field("Username", user) { user = it }
                Field("Password", pass, secret = true) { pass = it }
            } else {
                Field("Playlist URL (.m3u / .m3u8)", url) { url = it }
                Field("XMLTV guide URL (optional)", epg) { epg = it }
            }

            Button(
                enabled = !busy,
                modifier = Modifier.heightIn(min = 44.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Bg),
                onClick = {
                    val u = url.trim()
                    if (u.isEmpty() || (type == SourceType.XTREAM && (user.isBlank() || pass.isBlank()))) {
                        fail(if (type == SourceType.XTREAM) "Enter the server URL, username and password." else "Enter the playlist URL.")
                        return@Button
                    }
                    if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) { fail("The URL must start with http:// or https://"); return@Button }
                    busy = true; isError = false; message = "Checking…"
                    val src = Source(UUID.randomUUID().toString(), name.trim().ifBlank { if (type == SourceType.XTREAM) "Xtream" else "Playlist" },
                        type, u, user.trim(), pass, epg.trim())
                    scope.launch {
                        val problem = withContext(Dispatchers.IO) {
                            if (type == SourceType.XTREAM) XtreamClient.verify(src, s.userAgent)
                            else runCatching { M3uParser.load(src, s.userAgent).channels.size.let { if (it == 0) "No channels found in that playlist." else null } }
                                .getOrElse { "Could not read the playlist (${it.message})" }
                        }
                        if (problem != null) fail(problem)
                        else {
                            settings.update { it.copy(sources = it.sources + src) }
                            name = ""; url = ""; user = ""; pass = ""; epg = ""
                            busy = false; isError = false; message = "Saved. Loading channels…"
                        }
                    }
                },
            ) { Text(if (busy) "Checking…" else "Check and save", fontSize = 16.sp) }

            message?.let { Text(it, color = if (isError) Bad else Dim, fontSize = 14.sp) }
            Text("Credentials are stored only on this PC and are sent only to your provider.", color = Dim, fontSize = 12.sp)
        }
    }
}

@Composable
private fun TypeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 44.dp).border(if (selected) 2.dp else 1.dp, if (selected) Accent else Dim, RoundedCornerShape(8.dp))
            .background(if (selected) Color(0xFF0A3A34) else Color.Transparent, RoundedCornerShape(8.dp))
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { TextButton(onClick = onClick) { Text(label, color = if (selected) Accent else Text0) } }
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth(),
    )
}

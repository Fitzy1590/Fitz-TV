package com.fitztv.mobile.ui

import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fitztv.FitzApp
import com.fitztv.data.AppSettings
import com.fitztv.data.Engine
import com.fitztv.data.Source
import com.fitztv.data.SourceType
import com.fitztv.data.XtreamFormat
import com.fitztv.sources.XtreamClient
import com.fitztv.sports.Sport
import com.fitztv.ui.components.SettingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val zones = listOf(
    "", "Australia/Adelaide", "Australia/Darwin", "Australia/Sydney", "Australia/Melbourne", "Australia/Brisbane",
    "Australia/Perth", "Pacific/Auckland", "Europe/London", "America/New_York", "America/Chicago", "America/Los_Angeles", "UTC",
)
private val userAgents = listOf(
    AppSettings.DEFAULT_UA,
    "Mozilla/5.0 (Linux; Android 14; SM-F956B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36",
    "IPTVSmartersPro",
    "okhttp/4.12.0",
)
private fun <T> List<T>.after(v: T): T = this[(indexOf(v) + 1).mod(size)]

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsTab(app: FitzApp, onEditFavs: () -> Unit) {
    val s by app.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf<SourceType?>(null) }
    var confirmRemove by remember { mutableStateOf<Source?>(null) }
    var editYt by remember { mutableStateOf(false) }
    var editPriority by remember { mutableStateOf(false) }
    var editToken by remember { mutableStateOf(false) }
    val upd by app.updates.state.collectAsStateWithLifecycle()
    fun update(block: (AppSettings) -> AppSettings) = app.settings.update(block)
    var choice by remember { mutableStateOf<Choice?>(null) }
    fun engineLabel(e: Engine) = when (e) { Engine.AUTO -> "Auto (ExoPlayer, VLC if a stream won't play)"; Engine.EXOPLAYER -> "ExoPlayer only"; Engine.VLC -> "VLC only" }
    fun formatLabel(f: XtreamFormat) = when (f) {
        XtreamFormat.AUTO -> "Auto — HLS when allowed, otherwise MPEG-TS"
        XtreamFormat.HLS -> "HLS (.m3u8) — best on mobile data / Wi-Fi blips"
        XtreamFormat.TS -> "MPEG-TS (.ts) — lowest delay"
    }

    // Same groups as the TV app, as a row of chips.
    var group by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SettingsGroup.SOURCES) }
    Column(Modifier.fillMaxSize()) {
    androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(SettingsGroup.entries) { g ->
            FilterChip(
                selected = g == group, onClick = { group = g }, label = { Text(g.label) },
                colors = FilterChipDefaults.filterChipColors(containerColor = Neon.Surface, labelColor = Neon.TextDim, selectedContainerColor = Neon.SurfaceHi, selectedLabelColor = Neon.Purple),
            )
        }
    }
    androidx.compose.runtime.key(group) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (group) {
            SettingsGroup.SOURCES -> {
                item {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    Row2("Copy settings for TV", "Copies a sync code (sources, favourites, tokens, preferences). On the Shield: Settings › Sources › Sync › scan the QR, paste it into “Sync code”.", "Copy") {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Fitz TV sync", com.fitztv.data.SyncCode.export(app.settings.value)))
                        android.widget.Toast.makeText(ctx, "Sync code copied — now scan the QR on the Shield", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
                item {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    Row2("Import from clipboard", "Paste the TV's settings: on the Shield scan the QR, tap “Copy this TV's settings”, Copy, then tap here.", "Import") {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        val code = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                        val ok = com.fitztv.data.SyncCode.import(code, app.settings) != null
                        android.widget.Toast.makeText(ctx, if (ok) "Settings imported" else "No Fitz TV sync code on the clipboard", android.widget.Toast.LENGTH_LONG).show()
                        if (ok) app.scope.launch { app.repo.refreshIfStale(force = true) }
                    }
                }
                if (s.sources.isEmpty()) item { Text("No sources yet.", color = Neon.TextDim) }
                items(s.sources, key = { it.id }) { src ->
                    Row2(src.name, (if (src.type == SourceType.XTREAM) "Xtream • " else "M3U • ") + src.url, "Remove") { confirmRemove = src }
                }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { adding = SourceType.XTREAM }, colors = ButtonDefaults.buttonColors(containerColor = Neon.Purple, contentColor = Neon.Bg)) { Text("Add Xtream login") }
                        Button(onClick = { adding = SourceType.M3U }, colors = ButtonDefaults.buttonColors(containerColor = Neon.Purple, contentColor = Neon.Bg)) { Text("Add M3U playlist") }
                        OutlinedButton(onClick = { scope.launch { app.repo.refreshIfStale(force = true) } }) { Icon(Glyph.Refresh, null, tint = Neon.Text, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Refresh", color = Neon.Text) }
                    }
                }
            }
            SettingsGroup.PLAYBACK -> {
                item {
                    Row2("Player engine", engineLabel(s.engine)) {
                        choice = Choice("Player engine", Engine.entries.map { e -> engineLabel(e) to { update { it.copy(engine = e) } } }, s.engine.ordinal)
                    }
                }
                item {
                    Row2("Xtream stream format", formatLabel(s.xtreamFormat)) {
                        choice = Choice("Xtream stream format", XtreamFormat.entries.map { f -> formatLabel(f) to {
                            update { it.copy(xtreamFormat = f) }; scope.launch { app.repo.refreshChannels() }; Unit
                        } }, s.xtreamFormat.ordinal)
                    }
                }
                item {
                    Row2(
                        "Priority categories",
                        if (s.priorityGroups.isEmpty()) "None — streams rank by match, resolution and language"
                        else "${s.priorityGroups.size} starred · first among equal-quality streams",
                        "Edit",
                    ) { editPriority = true }
                }
                item {
                    Row2("Buffer ahead", "${s.bufferSeconds}s (more = fewer stalls, slower switching)") {
                        val opts = listOf(15, 30, 45, 60)
                        choice = Choice("Buffer ahead", opts.map { b -> "$b seconds" + (if (b == 30) " (recommended)" else "") to { update { it.copy(bufferSeconds = b) } } }, opts.indexOf(s.bufferSeconds))
                    }
                }
                item {
                    Row2("Audio boost", if (s.audioBoostDb == 0) "Off" else "+${s.audioBoostDb} dB (for quiet streams)") {
                        val opts = listOf(0, 3, 6, 9, 12)
                        choice = Choice("Audio boost", opts.map { d -> (if (d == 0) "Off" else "+$d dB") to { update { it.copy(audioBoostDb = d) } } }, opts.indexOf(s.audioBoostDb))
                    }
                }
                item {
                    Row2(
                        "Fast zap",
                        if (s.fastZap) "On — the next channel is loaded in the background when your plan has a spare stream (Xtream only)" else "Off",
                        if (s.fastZap) "Turn off" else "Turn on",
                    ) { update { it.copy(fastZap = !it.fastZap) } }
                }
                item {
                    Row2("Catch-up to live", "${s.liveCatchUpPct.let { if (it <= 100) "Off — never changes speed" else "Up to ${it - 100}% faster" }} after buffering, to get back to the live edge. Applies from the next stream", "Change") {
                        update { it.copy(liveCatchUpPct = listOf(100, 103, 108, 112).let { l -> l.firstOrNull { v -> v > it.liveCatchUpPct } ?: l.first() }) }
                    }
                }
                item {
                    Row2(
                        "Fix unstable streams automatically",
                        if (s.selfHeal) "On — a stream that keeps reconnecting is retried with another player identity, a bigger buffer and a longer wait after stalls; a fix that works is remembered for that channel"
                        else "Off — streams reconnect the normal way",
                        if (s.selfHeal) "Turn off" else "Turn on",
                    ) { update { it.copy(selfHeal = !it.selfHeal) } }
                }
                item {
                    Row2(
                        "Tunnelled playback (experimental)",
                        if (s.tunneling) "On — video and audio hardware sync directly. Turn off if you see audio drop-outs, stutter or a black picture"
                        else "Off — few phones support it; mainly for Android TV. Applies from the next stream",
                        if (s.tunneling) "Turn off" else "Turn on",
                    ) { update { it.copy(tunneling = !it.tunneling) } }
                }
                item {
                    Row2("User agent", s.userAgent.take(50), "Change") {
                        choice = Choice("User agent", userAgents.map { ua -> ua.take(70) to { update { it.copy(userAgent = ua) } } }, userAgents.indexOf(s.userAgent))
                    }
                }
            }
            SettingsGroup.LOOK -> {
                item {
                    val pal = com.fitztv.ui.components.Palettes.byId(s.theme)
                    Row2("Colour theme", "${pal.name} — ${pal.description}") {
                        choice = Choice("Colour theme", com.fitztv.ui.components.Palettes.all.map { p -> "${p.name} — ${p.description}" to { update { it.copy(theme = p.id) } } },
                            com.fitztv.ui.components.Palettes.all.indexOf(pal))
                    }
                }
                item {
                    Row2(
                        "Score cards (who scored, with stats)",
                        if (s.scoreAnimations) "On — a short card with the scorer's stats; a flame when they're on fire. NBA, NFL and soccer" else "Off",
                        if (s.scoreAnimations) "Turn off" else "Turn on",
                    ) { update { it.copy(scoreAnimations = !it.scoreAnimations) } }
                    Row2("Score in the player corner", if (s.scorePill) "On — team colours, score and clock while a game is live" else "Off", if (s.scorePill) "Turn off" else "Turn on") { update { it.copy(scorePill = !it.scorePill) } }
                }
                if (s.scoreAnimations) item {
                    Row2(
                        "Score card delay", "${s.scoreDelaySeconds} seconds — hold cards back to match how far behind real time your stream is", "Change",
                    ) { update { it.copy(scoreDelaySeconds = listOf(0, 10, 20, 30, 45, 60, 90, 120).let { l -> l.firstOrNull { v -> v > it.scoreDelaySeconds } ?: l.first() }) } }
                }
            }
            SettingsGroup.GUIDE -> {
                item { Row2("Time zone", "Adelaide, Australia (ACST/ACDT) — all guide and game times use this") {} }
                item {
                    Row2("Clock", if (s.use24h) "24-hour" else "12-hour") {
                        choice = Choice("Clock", listOf("12-hour (7:30 pm)" to { update { it.copy(use24h = false) } }, "24-hour (19:30)" to { update { it.copy(use24h = true) } }), if (s.use24h) 1 else 0)
                    }
                }
                item {
                    val report by app.repo.guideReport.collectAsStateWithLifecycle()
                    Row2("Refresh games & scores (sports guide)", report ?: "Not refreshed since the app opened") { scope.launch { app.repo.refreshSchedule(force = true) } }
                }
                item { Row2("Refresh channels & TV guide", "Provider channel list and programme guide") { scope.launch { app.repo.refreshChannels(quiet = false) } } }
                item { Row2("Full refresh", "Games, scores, channels and TV guide (installed: build ${app.updates.currentBuild})") { scope.launch { app.repo.refreshIfStale(force = true) } } }
                item {
                    Row2(
                        "YouTube API key (optional)",
                        if (s.youtubeApiKey.isBlank()) "Not set — highlights open a YouTube search. Add a free key to open the exact video." else "Set — highlights open the video directly",
                        "Edit",
                    ) { editYt = true }
                }
                item { SectionHeader("Sports shown") }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Sport.tabs.forEach { sp ->
                            val shown = sp.name !in s.hiddenSports
                            FilterChip(
                                selected = shown, label = { Text(sp.label) }, leadingIcon = { Icon(Glyph.sport(sp), null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    update { it.copy(hiddenSports = if (shown) it.hiddenSports + sp.name else it.hiddenSports - sp.name) }
                                    scope.launch { app.repo.refreshSchedule() }
                                },
                                colors = FilterChipDefaults.filterChipColors(containerColor = Neon.Surface, labelColor = Neon.TextDim, selectedContainerColor = Neon.SurfaceHi, selectedLabelColor = Neon.Text),
                            )
                        }
                    }
                }
            }
            SettingsGroup.TEAMS -> {
                item { Row2("My teams", s.favoriteTeams.sorted().joinToString(", ").ifBlank { "None" }, "Edit", onEditFavs) }
                item {
                    Row2("Team theme", if (s.teamTheme) "On — background rotates hourly between your teams" else "Off — plain background") {
                        update { it.copy(teamTheme = !it.teamTheme) }
                    }
                }
            }
            SettingsGroup.ALERTS -> {
                item { Row2("My team is starting", if (s.teamStartAlerts) "On — alert when a favourite team's game begins" else "Off") { update { it.copy(teamStartAlerts = !it.teamStartAlerts) } } }
                item { Row2("Auto-switch to my team", if (s.autoSwitchToTeam) "On — jump straight into your team's game at kick-off" else "Off — just alert me") { update { it.copy(autoSwitchToTeam = !it.autoSwitchToTeam) } } }
                item { Row2("Score & close-game alerts", if (s.scoreAlerts) "On — when your team scores or a game goes down to the wire" else "Off") { update { it.copy(scoreAlerts = !it.scoreAlerts) } } }
            }
            SettingsGroup.UPDATES -> {
                item {
                    Row2("Check for updates", updateStatusText(app, upd), if (upd is com.fitztv.update.UpdateState.Available) "Update" else "Check") {
                        val st = upd
                        scope.launch { if (st is com.fitztv.update.UpdateState.Available) app.updates.downloadAndInstall(st.release) else app.updates.check() }
                    }
                }
                item { Row2("Check automatically on startup", if (s.autoUpdateCheck) "On" else "Off") { update { it.copy(autoUpdateCheck = !it.autoUpdateCheck) } } }
                item { Row2("Download and install updates automatically", if (s.autoUpdateInstall) "On" else "Off") { update { it.copy(autoUpdateInstall = !it.autoUpdateInstall) } } }
                item {
                    Row2("GitHub token", if (s.githubToken.isBlank()) "Not set — needed while the Fitz-TV repo is private" else "Set (stored only on this phone)", "Edit") { editToken = true }
                }
            }
            SettingsGroup.DIAGNOSTICS -> {
                item {
                    var result by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
                    var running by remember { androidx.compose.runtime.mutableStateOf(false) }
                    Row2("Test connection to provider", result ?: if (running) "Testing for about 15 seconds…" else "Measures speed and suggests a buffer size and how many streams you can run at once", if (running) null else "Run") {
                        if (!running) { running = true; scope.launch { result = com.fitztv.data.ConnectionTest.run(app.repo, app.settings.value); running = false } }
                    }
                }
                item {
                    var exported by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
                    Row2(
                        "Diagnostics",
                        if (s.diagnostics) "On — keeping the last 400 player and refresh events in memory. Nothing leaves this device" else "Off — nothing is recorded",
                        if (s.diagnostics) "Turn off" else "Turn on",
                    ) { update { it.copy(diagnostics = !it.diagnostics) } }
                    Row2("Export diagnostic file", exported ?: "One .txt in Downloads: device, settings (secrets redacted) and recent events", "Export") {
                        exported = com.fitztv.data.DiagnosticsExport.export(app, app.settings.value, app.repo.channels.value.size)
                    }
                }
                item {
                    val recs by com.fitztv.record.Recorder.recordings.collectAsStateWithLifecycle()
                    val free = com.fitztv.record.Recorder.dir(androidx.compose.ui.platform.LocalContext.current).usableSpace / 1e9
                    Row2("Recordings", "${recs.size} recordings • %.1f GB used • %.0f GB free (about 3–4 GB per hour of HD)".format(recs.sumOf { it.sizeBytes } / 1e9, free)) {}
                }
                item { SectionHeader("Privacy") }
                item {
                    Text(
                        "No analytics, no crash reporting, no logging. The only traffic is your IPTV provider and the public schedule feeds " +
                            "(ESPN, TheSportsDB) used for the guide and live stats.",
                        color = Neon.TextDim, fontSize = 13.sp,
                    )
                }
            }
        }
    }
    }
    }

    adding?.let { AddSourceDialog(app, it) { adding = null } }
    choice?.let { c ->
        AlertDialog(
            onDismissRequest = { choice = null }, containerColor = Neon.Bg2,
            title = { Text(c.title) },
            text = {
                Column {
                    c.options.forEachIndexed { i, (label, action) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { action(); choice = null }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.RadioButton(selected = i == c.selected, onClick = { action(); choice = null },
                                colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = Neon.Purple))
                            Text(label, color = Neon.Text, fontSize = 14.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choice = null }) { Text("Close") } },
        )
    }
    if (editToken) {
        var token by remember { mutableStateOf(s.githubToken) }
        AlertDialog(
            onDismissRequest = { editToken = false }, containerColor = Neon.Bg2,
            title = { Text("GitHub token for updates") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "github.com → Settings → Developer settings → Fine-grained tokens → Generate. Repository access: only Fitz-TV. " +
                            "Permissions: Contents → Read-only. Not needed if the repo is public.",
                        color = Neon.TextDim, fontSize = 13.sp,
                    )
                    Field("Token", token, password = true) { token = it }
                }
            },
            confirmButton = { TextButton(onClick = { update { it.copy(githubToken = token.trim()) }; editToken = false }) { Text("Save", color = Neon.Purple) } },
            dismissButton = { TextButton(onClick = { update { it.copy(githubToken = "") }; editToken = false }) { Text("Clear") } },
        )
    }
    if (editPriority) PriorityGroupsSheet(app, onDone = { editPriority = false })
    if (editYt) {
        var key by remember { mutableStateOf(s.youtubeApiKey) }
        AlertDialog(
            onDismissRequest = { editYt = false }, containerColor = Neon.Bg2,
            title = { Text("YouTube API key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Free from console.cloud.google.com → enable “YouTube Data API v3” → Credentials → API key. Stored only on this phone.", color = Neon.TextDim, fontSize = 13.sp)
                    Field("API key", key) { key = it }
                }
            },
            confirmButton = { TextButton(onClick = { update { it.copy(youtubeApiKey = key.trim()) }; editYt = false }) { Text("Save", color = Neon.Purple) } },
            dismissButton = { TextButton(onClick = { update { it.copy(youtubeApiKey = "") }; editYt = false }) { Text("Clear") } },
        )
    }
    confirmRemove?.let { src ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove ${src.name}?") },
            confirmButton = {
                TextButton(onClick = {
                    update { st -> st.copy(sources = st.sources.filter { it.id != src.id }) }
                    confirmRemove = null
                    scope.launch { app.repo.refreshChannels() }
                }) { Text("Remove", color = Neon.Live) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
            containerColor = Neon.Bg2,
        )
    }
}

@Composable
private fun Row2(title: String, value: String, action: String? = null, onClick: () -> Unit) {
    NeonCard(onClick, Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Neon.Text)
                Text(value, fontSize = 12.sp, color = Neon.TextDim)
            }
            if (action != null) Pill(action, Neon.Magenta)
        }
    }
}

@Composable
fun AddSourceDialog(app: FitzApp, type: SourceType, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(if (type == SourceType.XTREAM) "My IPTV" else "Playlist") }
    var url by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDone,
        containerColor = Neon.Bg2,
        modifier = Modifier.widthIn(max = 560.dp),
        title = { Text(if (type == SourceType.XTREAM) "Add Xtream Codes login" else "Add M3U playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field("Name", name) { name = it }
                Field(if (type == SourceType.XTREAM) "Server URL (http://host:port)" else "Playlist URL", url, KeyboardType.Uri) { url = it }
                if (type == SourceType.XTREAM) {
                    Field("Username", user) { user = it }
                    Field("Password", pass, password = true) { pass = it }
                }
                Field("EPG / XMLTV URL (optional)", epg, KeyboardType.Uri) { epg = it }
                error?.let { Text(it, color = Neon.Live, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (url.isBlank() || (type == SourceType.XTREAM && (user.isBlank() || pass.isBlank()))) {
                    error = "Please fill in all required fields"; return@TextButton
                }
                val src = Source(UUID.randomUUID().toString(), name.ifBlank { "Source" }, type, url.trim(), user.trim(), pass.trim(), epg.trim())
                busy = true
                scope.launch {
                    val err = if (type == SourceType.XTREAM) withContext(Dispatchers.IO) { XtreamClient.verify(src, app.settings.value.userAgent) } else null
                    busy = false
                    if (err != null) { error = err; return@launch }
                    app.settings.update { it.copy(sources = it.sources + src) }
                    onDone()
                    app.scope.launch { app.repo.refreshChannels() }
                }
            }) { Text(if (busy) "Checking…" else "Save", color = Neon.Purple) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

@Composable
private fun Field(label: String, value: String, keyboard: KeyboardType = KeyboardType.Text, password: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard, autoCorrectEnabled = false),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Neon.Text, unfocusedTextColor = Neon.Text, focusedBorderColor = Neon.Purple,
            unfocusedBorderColor = Neon.Line, focusedLabelColor = Neon.Purple, unfocusedLabelColor = Neon.TextDim, cursorColor = Neon.Purple,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}


/** A setting with a fixed list of options: pick one directly instead of cycling. */
private data class Choice(val title: String, val options: List<Pair<String, () -> Unit>>, val selected: Int)

/** Star the provider categories whose streams should be tried first. */
@Composable
private fun PriorityGroupsSheet(app: com.fitztv.FitzApp, onDone: () -> Unit) {
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val channels by app.repo.channels.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    val all = remember(channels, settings.priorityGroups) { com.fitztv.data.PriorityGroups.options(channels, settings.priorityGroups) }
    val list = remember(all, query) {
        val q = com.fitztv.data.PriorityGroups.key(query).trim()
        if (query.isBlank()) all else all.filter { com.fitztv.data.PriorityGroups.key(it).contains(q) }
    }
    AlertDialog(
        onDismissRequest = onDone, containerColor = Neon.Bg2,
        title = { Text("Priority categories") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Highest quality plays first. Starred categories win ties between equal-quality streams. ${settings.priorityGroups.size} starred.", color = Neon.TextDim, fontSize = 13.sp)
                Field("Filter categories", query) { query = it }
                androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(list.size) { i ->
                        val g = list[i]
                        val on = com.fitztv.data.PriorityGroups.isOn(g, settings.priorityGroups)
                        TextButton(
                            onClick = { app.settings.update { it.copy(priorityGroups = com.fitztv.data.PriorityGroups.toggle(g, it.priorityGroups)) } },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(if (on) Glyph.Star else Glyph.StarOff, null, tint = if (on) Neon.Purple else Neon.TextFaint, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(g, color = Neon.Text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("Done", color = Neon.Purple) } },
        dismissButton = { TextButton(onClick = { app.settings.update { it.copy(priorityGroups = com.fitztv.data.AppSettings.DEFAULT_PRIORITY_GROUPS) } }) { Text("Reset") } },
    )
}

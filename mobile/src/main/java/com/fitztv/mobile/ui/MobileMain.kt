package com.fitztv.mobile.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fitztv.FitzApp
import com.fitztv.data.Game
import com.fitztv.data.GameState
import com.fitztv.player.PlaybackQueue
import com.fitztv.sports.Sport
import com.fitztv.ui.components.Fmt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Outlined.Home),
    GUIDE("Guide", Icons.Outlined.DateRange),
    REPLAYS("Replays", Icons.Outlined.Replay),
    CHANNELS("Channels", Icons.Outlined.LiveTv),
    SETTINGS("Settings", Icons.Outlined.Settings),
}

/** True on the unfolded Fold screen, tablets and phones in landscape. */
@Composable
fun isWide(): Boolean = LocalConfiguration.current.screenWidthDp >= 600

@Composable
fun MobileMain(app: FitzApp) {
    val repo = app.repo
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val games by repo.games.collectAsStateWithLifecycle()
    val channels by repo.channels.collectAsStateWithLifecycle()
    val status by repo.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableStateOf(if (settings.sources.isEmpty()) Tab.SETTINGS else Tab.HOME) }
    var sport by rememberSaveable { mutableStateOf<Sport?>(null) }
    var pickerFor by remember { mutableStateOf<Game?>(null) }
    var showAlerts by remember { mutableStateOf(false) }
    var editFavs by remember { mutableStateOf(false) }
    var teamFor by remember { mutableStateOf<String?>(null) }
    var replayFor by remember { mutableStateOf<Game?>(null) }
    var leagueFor by remember { mutableStateOf<String?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(tab) { lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { while (tab == Tab.HOME || tab == Tab.GUIDE) { repo.refreshLiveScores(); scope.launch { repo.refreshChannelListIfStale() }; delay(30_000) } } }

    val playGame: (Game) -> Unit = { game ->
        scope.launch {
            finding = true
            val r = repo.route(game)
            finding = false
            when (r) {
                is com.fitztv.data.Repository.Route.Streams -> PlaybackQueue.launch(context, r.ranked, 0, game.id)
                com.fitztv.data.Repository.Route.None -> pickerFor = game
            }
        }
    }
    val wide = isWide()

    Box(Modifier.fillMaxSize().background(Neon.background)) {
    TeamBackdrop()
    Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            if (!wide) NavigationBar(containerColor = Neon.Bg2.copy(alpha = 0.92f)) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t && !searching, onClick = { tab = t; searching = false },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Color.White, indicatorColor = Neon.Purple, unselectedIconColor = Neon.TextDim, selectedTextColor = Neon.Purple, unselectedTextColor = Neon.TextDim),
                    )
                }
            }
        },
    ) { pad ->
        Row(Modifier.fillMaxSize().padding(pad)) {
            if (wide) NavigationRail(containerColor = Neon.Bg2.copy(alpha = 0.92f)) {
                Spacer(Modifier.padding(top = 8.dp))
                Tab.entries.forEach { t ->
                    NavigationRailItem(
                        selected = tab == t && !searching, onClick = { tab = t; searching = false },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                        colors = NavigationRailItemDefaults.colors(selectedIconColor = Color.White, indicatorColor = Neon.Purple, unselectedIconColor = Neon.TextDim, selectedTextColor = Neon.Purple, unselectedTextColor = Neon.TextDim),
                    )
                }
            }
            Column(Modifier.weight(1f).fillMaxSize()) {
                // Header
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("FITZ TV", fontFamily = SairaCondensed, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Neon.Text)
                    Spacer(Modifier.weight(1f))
                    AlertsBell(app) { showAlerts = true }
                    androidx.compose.material3.IconButton(onClick = { searching = !searching }) {
                        Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.Search, "Search", tint = Neon.Text)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(Fmt.time(now, settings.zone(), settings.use24h), fontSize = 17.sp, fontWeight = FontWeight.Medium, color = Neon.Text, style = Tabular)
                        Text("Adelaide time", fontSize = 11.sp, color = Neon.TextFaint)
                    }
                }
                (if (finding) "Finding the best stream…" else status)?.let {
                    Text(it, color = Neon.TextDim, fontSize = 12.sp, maxLines = 2, modifier = Modifier.padding(horizontal = 16.dp))
                }
                val liveBySport = remember(games) { games.filter { it.gameState == GameState.LIVE }.groupingBy { it.sport }.eachCount() }
                val sportLogo = remember(games) {
                    games.filter { it.leagueLogo != null }.sortedByDescending { it.featured }.groupBy { it.sport }.mapValues { (_, v) -> v.first().leagueLogo }
                }
                if (tab != Tab.SETTINGS && !searching) {
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { SportChip("All sports", sport == null, Glyph.Multiview) { sport = null } }
                        items(Sport.tabs.filter { s -> settings.sportVisible(s) || (liveBySport[s] ?: 0) > 0 }, key = { it.name }) { s ->
                            val live = liveBySport[s] ?: 0
                            SportChip(s.label + if (live > 0) " · $live live" else "", sport == s, Glyph.sport(s), sportLogo[s].takeUnless { com.fitztv.sports.SportLogos.useGeneric(s) }) { sport = s }
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    if (searching) SearchTab(app, onGame = playGame, onPick = { pickerFor = it }, onReplay = { replayFor = it }, onTeam = { teamFor = it })
                    else when (tab) {
                        Tab.HOME -> HomeTab(games, channels, sport, settings, now, playGame, onPick = { pickerFor = it }, onEditFavs = { editFavs = true }, onAddSource = { tab = Tab.SETTINGS }, onTeam = { teamFor = it })
                        Tab.GUIDE -> GuideTab(games, sport, settings, playGame, onPick = { pickerFor = it }, onReplay = { replayFor = it }, onLeague = { leagueFor = it })
                        Tab.REPLAYS -> ReplaysTab(app, sport) { replayFor = it }
                        Tab.CHANNELS -> ChannelsTab(channels.filter { settings.sportVisible(it.sport) }, sport)
                        Tab.SETTINGS -> SettingsTab(app, onEditFavs = { editFavs = true })
                    }
                }
            }
        }
    }
    }
    pickerFor?.let { g -> GameHub(app, g, startReplays = false, onGame = { pickerFor = null; playGame(it) }, onDismiss = { pickerFor = null }) }
    if (editFavs) FavouritesDialog(app) { editFavs = false }
    teamFor?.let { t ->
        TeamDialog(app, t, onPlay = { teamFor = null; playGame(it) }, onPick = { teamFor = null; pickerFor = it },
            onReplay = { teamFor = null; replayFor = it }, onDismiss = { teamFor = null })
    }
    leagueFor?.let { l -> LeagueHub(l, settings, onDismiss = { leagueFor = null }, onGame = { leagueFor = null; playGame(it) }, onPick = { pickerFor = it }, onReplay = { replayFor = it }) }
    replayFor?.let { g -> GameHub(app, g, startReplays = true, onGame = { replayFor = null; playGame(it) }, onDismiss = { replayFor = null }) }
    UpdatePrompt(app)
    AlertEffects(app)
    if (showAlerts) AlertsSheet(app, onGame = playGame, onDone = { showAlerts = false })
}

@Composable
private fun SportChip(text: String, selected: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector?, logo: String? = null, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, label = { Text(text) },
        leadingIcon = when {
            logo != null -> { {
                androidx.compose.foundation.layout.Box(Modifier.size(22.dp).background(Color(0xFFF3F4F7), androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                    coil.compose.SubcomposeAsyncImage(
                        model = logo, contentDescription = null, modifier = Modifier.size(17.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        loading = { }, error = { if (icon != null) Icon(icon, null, tint = Color(0xFF3A3D45), modifier = Modifier.size(14.dp)) },
                    )
                }
            } }
            icon != null -> { { Icon(icon, null, modifier = Modifier.size(16.dp)) } }
            else -> null
        },
        shape = RoundedCornerShape(8.dp),
        border = FilterChipDefaults.filterChipBorder(enabled = true, selected = selected, borderColor = Neon.Line, selectedBorderColor = Neon.Purple, borderWidth = 1.dp, selectedBorderWidth = 1.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Neon.Surface, labelColor = Neon.TextDim, iconColor = Neon.TextFaint,
            selectedContainerColor = Neon.SurfaceHi, selectedLabelColor = Neon.Text, selectedLeadingIconColor = Neon.Purple,
        ),
    )
}


/** Kick-off with auto-switch on: go straight to the team's game. Other alerts wait behind the bell. */
@Composable
private fun AlertEffects(app: FitzApp) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        app.alerts.events.collect { a ->
            if (a.kind == com.fitztv.alerts.AppAlert.Kind.TEAM_STARTING && app.settings.value.autoSwitchToTeam) com.fitztv.player.Launcher.play(context, a.game)
        }
    }
    // Android 13+: allow notifications so alerts also reach you outside the app.
    val permLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) {}
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) permLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** Bell in the header with the number of new alerts; hidden until there is one. */
@Composable
private fun AlertsBell(app: FitzApp, onOpen: () -> Unit) {
    val list by app.alerts.inbox.collectAsStateWithLifecycle()
    val unread by app.alerts.unread.collectAsStateWithLifecycle()
    if (list.isEmpty()) return
    androidx.compose.material3.IconButton(onClick = onOpen) {
        androidx.compose.material3.BadgedBox(badge = {
            if (unread > 0) androidx.compose.material3.Badge(containerColor = Neon.Purple, contentColor = Neon.Bg) { Text("$unread") }
        }) { Icon(if (unread > 0) Glyph.BellOn else Glyph.Bell, com.fitztv.alerts.AlertInbox.label(unread), tint = Neon.Text) }
    }
}

/** Recent alerts, newest first; tap one to watch that game. */
@Composable
private fun AlertsSheet(app: FitzApp, onGame: (Game) -> Unit, onDone: () -> Unit) {
    val list by app.alerts.inbox.collectAsStateWithLifecycle()
    LaunchedEffect(list) { app.alerts.markSeen() }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDone, containerColor = Neon.Bg2,
        title = { Text("Alerts") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list) { a ->
                    NeonCard({ onDone(); onGame(a.game) }, Modifier.fillMaxWidth()) {
                        Text(a.text, color = Neon.Text, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDone) { Text("Close", color = Neon.Purple) } },
    )
}

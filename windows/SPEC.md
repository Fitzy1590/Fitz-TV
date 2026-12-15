# Fitz TV Windows: Spec

Status legend: **[V]** verified, **[U]** unverified, must be checked before relying on it.

## 0. Approved decisions (vote)
- [x] 1A Multi-pane Fluent grid, docked channel list, Theater toggle (`F`)
- [x] 2A libmpv, D3D11 hardware decode
- [x] 3A Right slide-over stats drawer (Right Arrow / D-pad Right)
- [x] 4B Quick overlay bar only (no EPG grid)
- [x] 5A ESPN JSON + TheSportsDB crests + local `TimeZoneInfo` (WorldTimeAPI dropped)
- [x] Location: `windows/` subfolder. Framework: WinUI 3.

Consequence of 4B: XMLTV is still parsed, but only to show now/next on the overlay and the channel list.

## 1. Streaming and hardware
**Host.** WinUI 3 has no HWND for mpv's `wid`. Spike first: render libmpv into a `SwapChainPanel` using the
D3D11 route (custom device + swap chain from libmpv) **[U]**; the only known implementations are the
mpv-uwp / mpv-winui forks **[U]**. Fallback if the spike fails: host a Win32 child HWND via a
`Microsoft.UI` `ContentIsland`/native window and pass it as `wid`. Wrapper: try `LibMpv.NET`
(existence and maintenance **[U]**), else a thin P/Invoke layer over `libmpv-2.dll` (LGPL, ship next to the exe).

**mpv options** (documented mpv options):
```
hwdec=d3d11va          vo=gpu-next (fallback: gpu)    gpu-api=d3d11
cache=yes              demuxer-max-bytes=64MiB        demuxer-readahead-secs=10
network-timeout=15     user-agent=<playlist UA or "FitzTV/1.0">
stream-lavf-o=reconnect=1,reconnect_streamed=1,reconnect_delay_max=4
```
Multithread-protect the shared D3D11 device. The swap chain exists only after playback starts.

**Playback controller** (port of Android `PlaybackController`): watchdog on stalled `time-pos`,
failover to the next candidate stream, quality upgrade attempt. Dispose the mpv handle on window teardown.

**Playlist pipeline.** M3U/M3U8 playlist parser (`#EXTINF`, `tvg-id`, `tvg-logo`, `group-title`, UA/referrer
options), Xtream (`player_api.php` actions `get_live_streams`, `get_live_categories`; stream URL
`{host}/live/{user}/{pass}/{id}.m3u8` or `.ts`) and XMLTV. Stream playback itself, including HLS, is mpv's job;
we do not parse segment playlists. Parse off the UI thread, stream the XML, cache to local disk.

## 2. Zero-key data
**ESPN scoreboard [U, the fetch returned 403; recorded from memory, verify with curl]**
`GET https://site.api.espn.com/apis/site/v2/sports/{sport}/{league}/scoreboard`
(for example `basketball/nba`, `soccer/eng.1`, `football/nfl`, `hockey/nhl`). Unofficial, may change; no key.
Fields used: `events[].id`, `date` (UTC ISO), `name`, `shortName`, `status.type.state` (`pre|in|post`),
`status.displayClock`, `status.period`, `competitions[0].competitors[]` with `homeAway`, `score`,
`team.displayName`, `team.abbreviation`, `team.logo`, `team.color`. Poll live games every 15 s, others every 5 min.
Every field optional; a missing field hides that UI element, never crashes.

**TheSportsDB [V docs]** Free key `123`, 30 requests/min, 429 when exceeded. v1 `searchteams.php?t=` is limited
to "Arsenal" and `lookupteam.php?id=` to one result on the free tier; v2 needs a premium key (not used).
Crest field believed `strBadge` **[U]**; image suffix `/small` `/medium` `/tiny` gives smaller files.
Use: crests and fixture thumbnails only. Primary crest is ESPN `team.logo` when present; TheSportsDB is the
fallback. Cache every image on disk by URL hash; never fetch the same crest twice.

**Kickoff time.** No network call: `DateTimeOffset.Parse(iso).ToLocalTime()`, or
`TimeZoneInfo.ConvertTimeFromUtc(utc, TimeZoneInfo.Local)`. Format with the user's culture.

## 3. Windows UI
- **Shell:** one window, `MicaBackdrop`, left docked channel/category list (min 280 px, splitter), right video
  pane. Top tabs: Sports, Leagues, Fixtures. Collapse the list below 900 px width.
- **Theater (`F`):** hides list and tabs; only video and the OSD remain. `Esc` exits.
- **Stats drawer:** right-edge panel, about 34% width, over the video. Right Arrow / D-pad Right opens, Left
  or `Esc` closes. Content: status, clock, score, per-team stats. Visibility toggles instantly (no animation).
- **Quick overlay (Ctrl+K or G):** bottom bar with channel chips and Now/Next for the selected channel.
  Left/Right moves between channels, Enter switches, Esc closes. Also acts as the command palette for games.
- **Input:** Space pause, M mute, F Theater, Up/Down channel, Ctrl+K palette. Xbox: D-pad focus, A activate,
  B back, D-pad Right on video opens stats.
- **Motion:** none. No `*ThemeTransition`; `SuppressNavigationTransitionInfo` for every navigation.
- **Focus:** 2 px visible ring on every interactive control; `XYFocusKeyboardNavigation="Enabled"`.
- **Style:** system accent, Segoe Fluent Icons, theme brushes. No gradients, no emoji icons, no decorative glow.

## 3a. As built (deviations from the sections above)
- **Video host:** implemented the fallback route: libmpv renders into a native child HWND (`wid`) placed over the
  `VideoHost` XAML element. The SwapChainPanel route was not attempted. A child HWND always draws above XAML, so the
  stats drawer and quick overlay take their own layout space (right column, bottom row) instead of floating over video.
- **Tabs:** Channels and Fixtures only (Leagues dropped). Fixtures lists ESPN games across NBA, NFL, NHL, MLB, EPL, MLS.
- **Stats drawer:** lists live games with score, period and clock. Per-team stats and matching a game to the playing
  channel are not built.
- **Crests:** not shown in the UI yet. `ImageCache` and `TheSportsDbClient` exist and are tested for parsing only.
- **List pane:** fixed 340 px, no splitter, no auto-collapse below 900 px.

## 4. Open risks
1. libmpv in WinUI 3 (swap chain route unconfirmed). Spike this first.
2. ESPN endpoints unofficial and unverified here.
3. `LibMpv.NET` maintenance unknown.
4. `FitzTV.Windows` (WinUI) has never been compiled: the XAML compiler is a Windows exe. `FitzTV.Core` and tests build and pass on Linux.

## 6. Performance suite (vote 2026-11-16: Option A)
- **Timer** `Engine/NtTimerResolution`: `NtSetTimerResolution(5000, true, out _)` = 0.5 ms, set in `App.OnLaunched`, released on close.
- **OptiScaler** `Engine/OptiScalerProxyManager`: bundled `dxgi.dll` (`libs/OptiScaler/`, optional, not shipped yet) is copied beside the exe before the first
  D3D11 device; `OptiScaler.ini` is rewritten from the preset box (Quality 1.5 / Balanced 1.7 / Performance 2.0) and frame-gen switch. Applies on next start.
  Ini names are checked against OptiScaler's own `OptiScaler.ini`: `[Upscalers] Dx11Upscaler=fsr31`, `[QualityOverrides] QualityRatioOverrideEnabled/QualityRatio*`, `[FrameGen] Enabled/FGInput/FGOutput`.
  CI pins OptiScaler v0.9.5 and renames `OptiScaler.dll` to `dxgi.dll` (release asset names and licence not confirmed; check before redistributing).
  **Unverified:** OptiScaler targets game swapchains, so video may give it no motion data (FGInput=upscaler is a guess); effect on mpv output is untested.
  The Frame gen switch also drives mpv `interpolation` (works today).
- **Mpv tuning** `MpvEngine`: `video-sync=display-resample`, `interpolation`, 150 MiB RAM cache, persisted shader cache in `%LocalAppData%\FitzTV\shaders`.
- **Clutch Edge** `Core/Services/Media/ClutchEdgeLoadControl`: live + period >= 4 + score gap <= 8 -> 1.5 s read-ahead; halftime/end of period -> 12 s; else 4 s.
  The game is found by matching team names in the channel name or current programme; no match means 4 s. Evaluated every 20 s.
- **Drawer stats** `Core/.../EspnStats`: league standings (win-% bar; points for soccer) and a home win-probability line from the ESPN summary. Win-probability field names are unconfirmed.
- **Pre-warm** `Engine/StreamPrewarm`: HEAD requests to the next channels in the list on every channel start.

## 7. Vote 2026-12-08: Kotlin desktop rewrite (supersedes sections 1, 3, 3a and the WinUI stack)
Votes: **1B** libmpv + VLC fallback · **2A** mpv child window + see-through overlay window · **3B** Compose Desktop
app sharing the Android Kotlin core · **4A** poster Home + multi-pane Watch · **5B** zero motion (kept) ·
**6B** OptiScaler kept (target device: AMD handheld, no NVIDIA) · features **F1 F2 F3 F4 F5 F7 F8** (F6 mini player not chosen).

### 7.1 Architecture
- New Gradle module `:shared` (plain Kotlin/JVM, no Android): every Android-free class from `:core`, same packages
  (`com.fitztv.*`), so `:app` / `:mobile` imports do not change. `:core` keeps the Android parts and depends on `:shared`.
- New Gradle module `:desktop` (Compose Multiplatform, JVM, Windows target) depends on `:shared`. Lives at repo root
  `desktop/`. `windows/` (WinUI 3) stays frozen until `:desktop` reaches parity (phase D6), then is removed.
- Platform seams in `:shared` (interfaces, one Android and one desktop implementation each):
  `KeyValueStore` (replaces `SharedPreferences` in `Settings`, `ChannelHints`, `StreamTuning` …), `AppDirs`
  (replaces `context.filesDir` / cache dir), `EngineFactory` (replaces direct `ExoEngine` / `VlcEngine` construction
  in `PlaybackController`), `PlatformHooks` (Wi-Fi lock, toasts, launching the player).
- `PlaybackEngine.view: android.view.View` moves to an Android-only sub-interface; the shared interface keeps the
  playback contract only.
- Android-only today, to be split or replaced: `XmltvParser` (`android.util.Xml`, replace with a JVM pull parser),
  `TsSniffer` (media3 `NalUnitUtil`, port the few functions used), `Diagnostics` (MediaStore export stays Android;
  the log and redaction move to shared), `ConnectionGuard` (Handler/Toast behind `PlatformHooks`).
  Stays Android-only: `ExoEngine`, `VlcEngine` (Android), `Recorder`, `Updater`, `RefreshWorker`, `Alerts`, `WifiBoost`.
- Counted 2026-12-08: 22 of 48 `:core` source files import `android.*`/`androidx.*`; most only for `Context`.

### 7.1a One window (user request 2026-12-08)
Home, Guide/Fixtures, Watch, game page, Settings and the player all live in the one main window; no second
top-level window. The 2A overlay is an owned, borderless child of that window (not shown in the taskbar or
Alt+Tab), so it looks like part of the window. Multiview (F5) is a grid inside the window; one-window-per-monitor is dropped.
Theater (`F`) hides the list and tabs inside the same window; real fullscreen is the same window made borderless.

### 7.1b D0 as built (2026-12-08)
`:shared` holds data/, sources/, sports/, ui/components, `StreamTuning`, `Moments`, `Multiview`, `PlaybackQueue`, `Highlights`, and
`Diagnostics` (log + redaction). Seams: `Platform` (files dir, prefs, bundled assets), `VideoOpener` (Highlights), hook fields
`PlaybackQueue.launcher`, `Multiview.opener`, `Multiview.onWindowsChanged` (host passed as `Any`; Android passes its Context).
Replaced Android APIs: `XmltvParser` now uses `TinyXml` (own tokenizer), `TsSniffer` uses `H264Sps` (own SPS parser), Base64 and HTML-unescape via JDK.
D0b: `PlaybackController` and `PlaybackEngine` are in `:shared` too. `EngineHost` seam creates engines and the Wi-Fi lock; `PlaybackEngine.isVlc` replaces `is VlcEngine`; the `View` lives in Android-only `AndroidEngine` (`PlaybackEngine.view` extension).
Still in `:core` (Android): ExoEngine, VlcEngine, Recorder, Updater, Alerts, RefreshWorker, ConnectionGuard, `DiagnosticsExport`.
- **mpv engine:** `libmpv-2.dll` through JNA. Video renders into a heavyweight AWT `Canvas` (Compose `SwingPanel`);
  its HWND is passed as mpv `wid`. Options carry over from section 1 (`hwdec=d3d11va`, `gpu-api=d3d11`, reconnect flags).
- **VLC fallback:** vlcj 4 with bundled libVLC 3.x, same `Canvas` route. `PlaybackController`'s existing Auto
  switching (Exo first, then VLC) becomes mpv first, then VLC.
- **Overlay (2A):** an undecorated, transparent, always-on-top-of-owner Compose `Window` covering the video bounds,
  moved and resized with the main window. Holds the scorebug, score cards, controls and stream panels.
  [U] Transparent Compose windows over a D3D11 child HWND on Windows 11: spike first (D1 gate).
- **Input:** keyboard; gamepad through XInput (JNA, polled ~60 Hz, mapped to the same actions as the Android D-pad),
  because Compose Desktop has no gamepad API; touch for the handheld screen.
- **OptiScaler (6B):** keep the bundled `dxgi.dll` proxy, copied beside the bundled runtime's `java.exe`.
  [U] Whether a dxgi proxy loads into a JVM process, and whether it changes mpv video at all, are untested.
  mpv `interpolation` and `video-sync=display-resample` stay (work on AMD).

### 7.3 Desktop UI (4A, 5B)
- Same look as Android style D: Esports teal default + theme picker, Saira Condensed / Saira (`third_party/`), line icons,
  shared `Palettes`. Sizes tuned for a 7–8 in handheld at 1080p/800p: 44 dp minimum targets, focus = 2 dp accent
  border or 1.03× scale on every control.
- **Home:** hero, featured trio, Live now, matchup posters, league logos (as Android).
- **Watch:** docked channel list (left, collapsible) + video + overlay; `F` / View button = Theater.
  Vote 2026-12-15 (mockup B + A): windowed = icon rail + docked Live now list (`L` hides); Theater/fullscreen hides
  the list and `Tab` opens a bottom tray of live games (`1`–`9` jump, Enter watch). Score pill + scores ticker in both.
  Vote 2026-12-15: the app opens in its last state (windowed size/position/monitor or fullscreen); `F` toggles.
  Owner spec 2026-12-15 (keys, overlay, refresh):
  - Every shortcut is rebindable in Settings › Keyboard (stored per action; Reset to defaults). Defaults:
    `Left` / `Right` = previous / next game in the same sport, in schedule order (kick-off time); `Down` = next
    ranked stream of the current game, `Up` = previous stream; `Tab` or left click = overlay with the guide to pick a
    game by hand; `M` mute; `F` fullscreen; others (`Space` pause, `1`–`9`, `Backspace` last game) as in the mockups.
  - Vote 2026-12-15 (mockups A + C): both overlays exist in fullscreen. `G` (default, rebindable) = quick popup: the
    docked Live now menu as a small overlay on the video (swap / switch game, `Enter` watch). `Tab` or left click =
    full bottom tray with the guide. `Esc` closes the top-most menu and returns to the previous one (tray -> popup ->
    clean video); the stream keeps playing the whole time. `Esc` never stops playback or leaves fullscreen when a menu is open.
  - Playing a game = complete fullscreen, clean video. Moving the mouse (or any key) shows the minimal overlay
    (score pill + controls); it fades 1.5 s after the last input. Pointer hides with it.
  - Refresh: Sports refresh (only the channels matched to sports / the sports categories, plus their guide) and a
    separate Full refresh (whole playlist + guide). Sports refresh runs automatically on launch.
    Reuse `:shared` `Repository`: Sports refresh = `refreshChannelList()` + `refreshSchedule()`; Full refresh =
    `refreshIfStale(force = true)` (channels, guide, replay library). Layout note: the docked list and remembered
    window state apply while browsing; starting a game goes fullscreen, leaving it restores the previous state.
- **Fixtures:** day strip, dense rows, Join live / From start; game page with Streams / Box score / Replays tabs.
- **Motion (5B):** none. Screen, tab and carousel changes are instant cuts.

### 7.4 Phases (each ends with its gate; nothing advances on an unmet gate)
- **D0 Shared core split.** Gate: Android `testDebugUnitTest`, `assembleDebug`, `lintDebug` pass unchanged; `:shared` tests run on plain JVM.
- **D1 Desktop spike.** Window + mpv in `Canvas` + overlay window + XInput, one hard-coded stream.
  Gate (on the AMD handheld): picture plays with d3d11va, overlay draws over video, pad moves focus. Fail: record result here and re-vote 2A.
- **D2 Shell + data.** Sources setup (M3U / Xtream / XMLTV), Repository, Home, Watch, Fixtures, VLC fallback.
- **D3 F1 game page + F4 self-healing** (shared `GameMatcher`, ranking, `PlaybackController` escalation).
- **D4 F2 scorebug + score cards, F3 catch-up / From start / key moments** in the overlay.
- **D5 F5 multiview** (grid, or one window per monitor; connection-limit guard), **F7** favourites / Prefer / search,
  **F8** settings, themes, diagnostics export, auto-update from GitHub releases.
- **D6 Packaging + retire WinUI.** Compose `createDistributable` / MSI with bundled runtime, libmpv, libVLC, OptiScaler;
  carry over Clutch Edge, pre-warm, 0.5 ms timer; delete `windows/` once parity is checked.
  Vote 2026-12-15: ship as an MSI (Compose `packageMsi`, `targetFormats(TargetFormat.Msi)` already set); needs `upgradeUuid` fixed so new MSIs upgrade in place.

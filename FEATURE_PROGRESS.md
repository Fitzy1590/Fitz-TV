# Feature progress

Audit: 2026-11-09, build 45. Modules: `:core` (data/player), `:app` (TV), `:mobile` (phone).
Status key: `[x]` done and verified in CI · `[~]` done, needs device verification · `[ ]` pending.

## 1. Implemented

### Playlist parsing (`core/…/sources`, `core/…/data`)
- [x] Xtream Codes `player_api` live streams, sports filter, HLS/TS format choice (`XtreamClient`)
  - Verify: `./gradlew :core:testReleaseUnitTest` passes; adding an Xtream source in Settings lists channels.
- [x] M3U parsing with catch-up attributes (`M3uParser`, `Catchup`)
  - Verify: an M3U URL loads channels; catch-up channels open archive playback.
- [x] XMLTV guide, filtered to sports channel ids (`XmltvParser`)
  - Verify: the channel guide grid shows listings for channels that have an `epgId`.
- [x] Game→channel matching using names and the guide at kick-off, with verdicts (`GameMatcher`)
  - Verify: unit test `SameTeamTest` passes; a live game's stream list marks streams "Confirmed".

### Streaming (`core/…/player`)
- [x] Media3 ExoPlayer: hardware decoders first, async queueing, OkHttp, tuned load control (`ExoEngine`)
- [x] VLC fallback engine (`VlcEngine`); Auto engine switching
- [x] `PlaybackController`: watchdog, stall holds (3 s, 5 s, then switch), failover through ranked streams, HLS↔TS swap
- [x] Stream ranking: match confidence, resolution, 50/60 fps, then priority categories, language, history
- [~] Stream health: top stream checked for real video before playing; dead streams left out, black ones remembered for a day, slow or still-card ones ranked with SD (not device-tested)
- [~] Seamless upgrade to a sharper stream; channel memory (`ChannelHints`); tunnelled playback (experimental)
  - Verify: `./gradlew assembleRelease` passes; on the Shield, "Stream n/N" plus the resolution pill
    match the source; a failover happens within 10 s of a dead stream.

### TV UI (`app/…/ui`, `androidx.tv.material3`)
- [x] Screens: Home, Guide (games and channel grid), Replays, Channels, Search, Settings
- [x] Dialogs: stream picker, favourites, priority categories, QR setup, replays, updates
- [x] Player overlay: transport controls, Live now panel (◀), streams panel (▶), live stats, multiview
- [x] Live-scores screensaver (DreamService); Android TV home row
  - Verify: `./gradlew :app:compileReleaseKotlin` passes; every screen reachable by D-pad from Home.

## 2. Active work (built, needs device verification)
- [~] Kayo-style home: hero carousel, matchup posters, live channels, league logos (TV + phone)
  - Verify: hero advances every 8 s, stops on focus; ◀ ▶ at the button ends change game; posters show team colours/logos or the fixture thumbnail.
- [~] Fixtures screen + league hubs (ladder from ESPN standings)
  - Verify: day strip changes day; Join live / From start / Full replay work; ladder sorted by points / win %.
- [~] Player: full-width controls panel with scorebug; audio sync (per channel, ±20 ms steps)
  - Verify: offset persists after reopening the channel; no effect while tunnelled playback is on (expected).
- [~] Stream ranking: highest resolution first; abbreviations/cities/short names; other-opponent rule-out
  - Verify: `MatcherTest`, `QualityTagTest` pass; stream 1 is the highest tagged/measured resolution.
- [~] Fold two-pane Fixtures (≥700 dp)
  - Verify: unfolded, selecting a card fills the right pane; folded, single list.
- [~] Box score: phone stat columns slide left/right under a fixed player column (SofaScore style); TV shows key columns only
  - Verify: on the phone, swipe a box score sideways; header and rows move together and names read in full.
- [~] Home polish: channel logos on a light plate, team logos/flags on a soft plate, no-teams fixtures show league + title; TV hero focus scrolls list to top
  - Verify: no cropped/stretched channel logos; scroll down then back up on the Shield and the hero is fully visible.
- [~] Style: Esports teal default (Violet night selectable), Saira Condensed + Saira bundled (OFL, `third_party/`), uppercase condensed titles
  - Verify: Settings › Colour theme lists Esports teal first; scores, titles and section heads use the condensed face; existing amber users move to teal once.
- [~] Channel logos from tv-logo/tv-logos by name (provider logo as fallback); game previews are always the team-colour split
  - Verify: Live channels tiles show clean logos (e.g. SKY ESPN 2); no fixture banner images; similar team colours (Pacers v Mavericks) stay distinct.
- [~] Layout votes applied: featured trio on Home, dense Fixtures rows, game page with tabs (Streams / Box score / Replays), both apps
  - Verify: Home shows one big game plus two smaller; a Fixtures row opens the game page; tabs switch without closing; Back closes.
- [~] Replay library: list, newest game first, chosen sport only, clean titles with dates; replay lookup no longer hangs or matches other teams
  - Verify: Replays screen lists dated rows in reverse order; Soccer shows no American football; Aston Villa v Man Utd lookup finishes within seconds.
- [~] Replay sites row (both apps): nfl-video.com (NFL), basketball-video.com (NBA), r/footballhighlights (Soccer); All sports shows all three; opens in browser. Not built here (no Android SDK).
  - Verify: Replays > NFL shows only nfl-video.com; All sports shows 3 cards; select opens the browser.
- [~] Live now row on Home (both apps); remembered stream first (HD+); live cards pre-rank streams on highlight (TV)
  - Verify: Live now sits under the featured trio; highlighting a live card for a moment makes select-to-watch start without the "Finding the best stream" pause; moving across cards stays smooth.
- [~] Category learning: watch time per league teaches which provider category ranks first (after resolution, priority categories); 30-day half-life
  - Verify: watch NBA games for a few sessions on one category; its streams then lead among same-resolution streams.
- [~] Auto update on launch: downloads the new build and opens Android's installer; 3 tries, then skipped quietly (Settings › App updates toggle)
  - Verify: with a newer release out, launching shows a download progress box, then the system install confirmation; with the network off the app just opens normally.
- [~] TV picture-in-picture: only from the PiP button in the controls (Home no longer starts it); Mute / Pause actions; the corner window takes no remote keys
  - Verify: allow Fitz TV in Settings › Apps › Special app access › Picture-in-picture; play a game, press Home, open YouTube: the game stays in the corner; closing the corner window stops the stream.
- [~] Up-vote streams: Prefer button in the player (both apps) marks a working HD stream; it ranks first among HD streams and teaches the league's category; Settings lists / clears them
  - Verify: press Prefer on a 1080p stream; next game on that league lists it first; Settings › Preferred channels shows it.
- [~] Multiview: menu order (Add another game, Move, Change game, then the rest); same loudness boost as single view; windows without sound decode no audio
  - Verify: volume matches single view; a non-active window reconnecting no longer changes the loudness.
- [~] Self-healing streams: 3 reconnects in 2.5 min escalate (other User-Agent, buffer 1.5x/2x/3x, longer re-buffer wait); a working fix is remembered per channel; Settings switch
  - Verify: a flaky stream shows "Unstable stream – steadier connection"; the same channel starts steadier next time.
- [~] Stream fixing (voted): Wi-Fi performance lock; connection-limit guard (multiview warning from the plan's max_connections, no background guide refresh while playing, "provider refusing" detection); IPv4 + fresh connections at step 2+; remembered format/engine per channel; failover checks the next streams in parallel; stall-by-time-of-week memory; Settings › Test connection
  - Verify: multiview with more windows than the plan allows shows the warning; a channel that needed VLC / the other format starts that way next time; Test connection prints speed and a buffer suggestion.
- [~] Score cards (voted): a card on every scoring play with the scorer, points and current stats; flame + ON FIRE when hot (3 makes in a row or 10+ pts in 4 min); delay setting; NBA/NBL, NFL, soccer; only the window with sound in multiview
  - Verify: during a live NBA game a card appears bottom-left after each basket (after your delay); Settings › Score cards toggles it and changes the delay.
- [x] Release clean-up: numbered APKs dropped (build 45+)
  - Verify: release has 2 APK assets; Check for updates works.

## 3. Backlog

### D-pad focus (`FocusRequester`)
- [~] `Modifier.focusRestorer()` on Home / Fixtures rows (`focusRestorerCompat`); remaining lists pending
  - Verify: leave a row and come back; the same card has focus.
- [ ] Initial focus on every screen and dialog (11 files use `FocusRequester`; audit the rest)
  - Verify: opening each screen/dialog without input shows a focused element.
- [ ] Focus-trap audit: sport chips ↔ rows ↔ My teams rail ↔ top nav
  - Verify: from any element, ↑ reaches the top nav and Back returns, with no dead ends.

### 10-foot layouts (`androidx.tv.material3`)
- [ ] Replace remaining `material3` widgets on TV (text fields, progress) where tv-material has equivalents
  - Verify: `grep -r "androidx.compose.material3" app/src` returns only text fields.
- [ ] Overscan-safe padding (48dp horizontal / 27dp vertical) on all screens
  - Verify: no clipping on a TV with overscan on; screenshot at 1920×1080.
- [ ] Minimum text size 12sp; focus feedback = scale ≥1.03× or ≥2dp border on all interactive elements
  - Verify: `grep -rn "fontSize = 1[01].sp" app/src` returns nothing; manual pass over every screen.

### Channel guide grid navigation
- [ ] D-pad moves by programme cell; ◀ at the left edge pages earlier, ▶ at the right edge pages later
- [ ] Jump to now (key or button); visible current-time line; the focused row stays in view
  - Verify: navigate 50 rows × 6 h without losing focus; frame time <16 ms (Layout Inspector / `gfxinfo`).

### Channel switching
- [x] ▲▼ / CH± zap within the queue (`PlayerActivity.zap`), ◀ Live now, ▶ streams
- [ ] Number-key direct entry; last-channel (Back-Back) toggle
- [ ] Zap latency: first frame <1.5 s on a warm connection
  - Verify: measure over 10 switches on the Shield with logcat timestamps (`onRenderedFirstFrame`).

## Vote 2026-12-07
- Yes: A1 focus/10-foot audit · A2 Compose UI tests · A3 guide grid nav · A4 fast zapping · A5 jump-to-live + catch-up speed · B3 key-moments timeline · B7 diagnostic export (needs CLAUDE.md "no logging" amended: local, user-triggered, off by default, secrets redacted)
- Maybe: B2 smart multiview · Unvoted: A6 Engage SDK, B1 Send to TV, B4 spoiler-free, B5 record from Fixtures, B6 voice
- [~] A4 number keys on TV: digits pick queue position, commit 1.5 s after last digit. Last-channel (`KEYCODE_LAST_CHANNEL`) already existed. Zap latency still unmeasured.
  - Verify: in the player press 1 then 2; "Channel 12" shows, then queue item 12 plays; out-of-range numbers do nothing.
- [~] A1 (partial): TV text minimum raised to 12sp everywhere; `focusRestorerCompat()` on the remaining TV lists (Home, Guide, Grid, Fixtures, Replays, Search, dialogs). Not done: initial-focus audit per screen, overscan padding, focus-trap audit (need a TV).
  - Verify: `grep -rn "fontSize = 1[01].sp" app/src` is empty; leave a list and return, same item focused.
- [~] A3 (partial): grid guide now-line moves every 30 s (was frozen at open). Already existed: Earlier / Now / Later, now line.
  - [~] Edge paging: ◀ on a programme cut off at the left edge shows an hour earlier, ▶ at the right edge an hour later; focus stays on that programme.
  - Verify: in the grid, move ▶ to the last visible cell, press ▶ again: the window moves 1 h and the same cell keeps focus; same for ◀. Not checked: stopping at the end of EPG data.
- [~] A5: Settings › Catch-up to live (Off / 3% / 8% / 12%), applies from the next stream. "Go live" button and "behind live" label already existed.
- [~] B3: scoring-play markers on the From start seek bar plus Prev / Next moment (TV buttons, phone text buttons). Needs a play timestamp: basketball always; soccer only if ESPN sends `wallclock`; NFL none yet. Replays (VOD) have no start time, so no markers.
  - Verify: NBA game, From start: red ticks on the bar; Next moment lands 8 s before a basket.
- [~] B7: Settings › Diagnostics (off by default, 400-event memory log, secrets redacted) and Export diagnostic file to Downloads. `DiagnosticsTest` covers redaction. CLAUDE.md rule amended.
- [ ] A2 not started: needs an emulator CI job; `.github/workflows` is on the deny list for agents.
- Note A5: `goLive()` and `seekToLive()` already exist; remaining work is a visible button state and a speed setting.

## Audit 2026-12-14 (playback hardening; details in `SPEC.md`)
- [x] Audit: engines, surface path, AFR, audio, focus, memory, release pipeline (`SPEC.md` §3)
- [x] Governance: `SPEC.md`, CLAUDE.md working style, `.claude/settings.json` (`outputStyle: Concise`, deny
  `node_modules`/`build`/`*.lock`/`.env*`), `.claude/rules/{media-engine,audio-dsp,memory-reaper}.md`
- [~] Heap-capped media buffer: `setTargetBufferBytes` from `maxMemory`, time no longer overrides bytes,
  back buffer 60 s → 15 s (0 in multiview) (`ExoEngine`)
  - Verify: 4K stream 10 min, `dumpsys meminfo com.fitztv` stays flat; ±3 s rewinds still instant; no new stalls on HD.
- [~] Focus: `NeonSurface` 1.05× scale + 3 dp theme-accent border
  - Verify: posters in Home/Fixtures rows don't clip neighbours or the row edge when focused.
- [x] AFR (refresh-rate matching): already built (`ExoEngine` seamless strategy + `PlayerActivity.matchDisplayMode`)
- [x] Owner decision 2026-12-14: keep current keymap (▲▼ zap, ◀▶ panels, OK controls); brief keymap not built
- [ ] Owner decision: Obsidian HUD palette vs voted style D + theme picker (could be one more palette)
- [ ] Audible focus click (`AudioManager.playSoundEffect`)
- [ ] Speech EQ `AudioProcessor` (PCM only, off by default)
- [ ] VLC fallback passthrough (`--spdif`), gated by a setting
- [ ] Subtitle bottom margin (`SubtitleView`), low priority
- [ ] `collectAsState()` → `collectAsStateWithLifecycle()` (~20 files; CLAUDE.md rule)
- [ ] Owner: CI publishes every branch as latest release (edit `build.yml`, agent-denied)
- Not planned: custom demuxer ring buffer, 3-min WorkManager RAM reaper, scrub thumbnails (reasons in `SPEC.md` §4)

## 2026-12-14 UI / multiview / quality finder thread (local branch, not built here)
- [~] Multiview: silent windows cap adaptive (HLS) streams at 720p; the window with sound keeps full quality (`ExoEngine.setVolume`). Single-rendition TS streams are unaffected.
  - Verify: 4 windows on HLS sources; the window with sound shows its top rendition, others ≤ 720p (stats pill); move the sound and the new window climbs back up.
- [~] Multiview: with 4 windows the menu toggles 2×2 grid / one big + three (2:1, small windows 16:9); TV and phone. Picker hides games already on screen.
  - Verify: 4 windows, menu › Show one big + three; ◀ goes to the big window, ▲▼ move between the three.
- [~] Quality finder: a measurement that gets no answer waits 30 min before retrying (was every minute while idle); never-measured streams are checked before stale ones. `StreamProbeBackoffTest`.
  - Verify: `./gradlew :shared:test`; with Diagnostics on, idle on Home: a dead stream is not re-checked every minute.
- [~] Vote 2026-12-14 (items 1-6), both apps:
  - Player score pill (team colours, score, clock): TV top left when no panel is open; phone full screen while controls are hidden. Settings › Score in the player corner.
    - Verify: live NBA game, the pill shows and updates; opening ◀ or ▶ panels hides it.
  - Multiview clean view keeps a compact score per game window; live-scores bar along the bottom for live games not on screen (menu hides it).
    - Verify: let the chrome fade; scores stay; the bar scrolls other live games.
  - Home "at a glance": next 3 games with countdown; ladder top 5 when a sport is chosen (ESPN standings). All sports chip has a grid icon. `CountdownTest`.
    - Verify: pick NBA; ladder shows 5 rows with W or PCT; countdown changes each 30 s tick.
  - Multiview remembers layout, scores bar and last set of 2+ games (picker offers "Bring back your last multiview"); notice when a window's game ends.
    - Verify: close and reopen the app; layout persists; picker lists the restore entry while those games are live.
  - Stream list: "Re-check streams" measures the top 8 again (scout paused; stops when a player starts); rows show "Checking…".
    - Verify: open a live game's streams, press Re-check; labels change to measured values and the order updates.
  - `collectAsState()` replaced by `collectAsStateWithLifecycle()` on all TV and phone screens.

## Audit 2026-12-23
- [~] Parser, credential, refresh, redaction fixes (`SPEC.md` §6); `:shared:test` passes
- [~] HLS recording past 200 segments; phone touch targets (Ladder, Close, Edit): not built or seen on a device
- [ ] Owner: add `:shared:test` to `build.yml` (it runs in `windows.yml`, which does not hold the release)

## Audit 2026-12-26 (`SPEC.md` §8; Phase 1, no app code changed)
- [x] Audit, `CLAUDE.md` cut to an index, new `.claude/rules/build-release.md` and `visual-style.md`, `ARCHITECTURE.md` file map
- [x] Token skills reviewed (`SPEC.md` §8.4); `token-hygiene` added
- [x] Stop hook prints only the last 50 lines when a check fails
- [x] `VOTING_CARD.html`: 6 design votes, 8 fixes
- [x] Owner vote 2026-12-27: `1B 2B 3B 4C 5B 6B`, all fixes
- [~] Fixes F1 to F8 (`SPEC.md` §8.1): written, not built for Android or run on a device
  - Verify F1: open Stats while a game plays, press Back: Stats closes and the game keeps playing.
  - Verify F2/F3: leave the TV grid open for 2 minutes: the red line is visible over the programme on air and moves.
  - Verify F4: `./gradlew lintDebug` exits non-zero when a new lint error is added.
  - Verify F5: schedule a recording on the phone 15 minutes ahead, lock it: the file is longer than 10 minutes.
  - F4 needs one `./gradlew lintDebug` with an SDK first: it writes `lint-baseline.xml` in `app`, `mobile` and `core` and fails that once. Commit those files.
- [~] Voted options, not built for Android or run on a device
  - Verify 1B: OK in the player shows one row; More opens the rest and the highlight moves there; Back closes More, then the bar.
  - Verify 2B: moving in the grid updates the strip at the top; the programme on air fills up to the red line.
  - Verify 3B: in TV Settings, moving down the groups changes the list; ▶ goes in, ◀ returns to the same group, Up from it reaches the top bar.
  - Verify 4C: a favourite scores while Home is open: no pop-up, "Alerts 1" appears in the top bar and the highlight stays put. Same on the phone (bell).
  - Verify 5B: Settings › Look & scores › Colour theme › Tactical slate, on both apps.
  - Verify 6B: scan the TV's QR code: the page has the app's colours and typeface, and still adds a source.
- [ ] Owner: `build.yml` change in `SPEC.md` §8.3

## Verification baseline (every change)
- [x] `./gradlew testDebugUnitTest` locally; `:core:testReleaseUnitTest` in CI before building
- [x] `./gradlew assembleRelease` (CI)
- [x] `./gradlew lintDebug` — passes (baseline 2026-11-09); enforced by the Stop hook in `.claude/settings.json`
- [ ] UI tests: none yet (no `app/src/androidTest`); add Compose UI tests for D-pad flows

## 3. Windows port
Tracked in `windows/FEATURE_PROGRESS.md` (vote 2026-11-16: Option A, OptiScaler + 0.5 ms timer + libmpv D3D11).

## 4. Zero-buffer overhaul (`SPEC.md` §7)
- [x] Phase 1: audit, blueprint, `.claude/rules/iptv-engine.md`, settings
- [x] Owner approval of `SPEC.md` §7 (2026-12-24, adjusted plan)
- [~] Zap timer in Diagnostics (`[zap] N ms to picture`); device baseline pending
- [~] Level-0 start buffer 500 ms (`StartBufferTest`); compare rebuffers on device
- [~] Adaptive `LoadControl` (`AdaptiveLoadControl.kt`, `StallBoostTest`); not built for Android or run on a device
- [~] Gated warm player (fast zap, `DualPlayerPool.kt`, `FastZapTest`); not built for Android or run on a device
  - Verify: on an Xtream plan with 2+ streams, wait 10 s, zap down; `[zap]` time drops; no "provider busy". One-stream plan: no change.
- [ ] Optional DoH toggle

## Audit 2026-12-30 (`SPEC.md` §9; built, not device-verified)
- [ ] Watch a favourite's game through a score, leave: no alert for that score.
- [ ] Record an HLS stream, drop the network for a few seconds: no repeated footage.
- [ ] TV setup page: paste a long sync code from the phone; it imports.

## Right game, in English (2026-12-31; shared tests pass, not device-verified)
- [~] A game only starts by itself on a stream whose name or guide says it has that game; otherwise the stream list opens. Another opponent, date, league or a replay rules a stream out. Other languages (name, guide wording or audio tag) come after every English stream. `RightGameTest`
  - Verify: select a live NBA game: the right game starts in English. Select one no channel names: the list opens, its broadcaster first.

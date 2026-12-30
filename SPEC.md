# Fitz TV — technical spec and audit (Android TV / phone)

Audit date: 2026-12-14, `main` at `7c3e161`. Scope: `:app` (TV), `:mobile`, `:core`, `:shared`.
`windows/` and `:desktop` are out of scope (see `windows/SPEC.md`). Latest audit: §8.

Tags: [ESTABLISHED] read in this repo or in pinned upstream source · [PLAUSIBLE] inference, reason
given · [UNCERTAIN] verify before acting · [UNKNOWN] not determinable here.

## 1. Facts that differ from the brief

| Brief says | Repo says | Tag |
|---|---|---|
| Package `com.fitzy.fitztv` | `applicationId = "com.fitztv"` (`app/build.gradle.kts:13`) | [ESTABLISHED] |
| Media3 + libmpv dual engine, C++ bindings | Media3 1.6.1 `ExoEngine` + libVLC 3.6.2 `VlcEngine` (`core/build.gradle.kts`). No C++/CMake/JNI sources outside `windows/`. libmpv exists only for Windows/desktop | [ESTABLISHED] |
| Compose TV 1.0.0 / Leanback | `androidx.tv:tv-material:1.0.0`, no Leanback library | [ESTABLISHED] |
| Add `LEANBACK_LAUNCHER` | Already declared (`app/src/main/AndroidManifest.xml`, MainActivity intent filter) | [ESTABLISHED] |
| Build verification here | No Android SDK and `dl.google.com` blocked in the agent container; `./gradlew check --offline` fails resolving AGP 8.7.3. CI (`.github/workflows/build.yml`) is the build gate | [ESTABLISHED] |

## 2. Current architecture

- `:shared` (JVM): sources (Xtream/M3U/XMLTV), `Repository`, `GameMatcher`, `PlaybackController`
  (watchdog, failover, step-down, upgrade, catch-up), `StreamTuning` (self-heal levels 0–3).
- `:core` (Android lib): `ExoEngine`, `VlcEngine`, WorkManager jobs (`RefreshWorker`, `Recorder`), `Updater`.
- `:app`: Compose TV screens, `PlayerActivity`, `MultiviewActivity`. `:mobile`: Material 3 equivalents.

## 3. Audit findings

### 3.1 Memory / OOM (fixed in this change)
- [ESTABLISHED] Before: `DefaultLoadControl` used `setPrioritizeTimeOverSizeThresholds(true)` and
  `setBackBuffer(60_000, true)` (`ExoEngine.kt`, pre-change lines 64–75). In Media3 1.6.1
  `shouldContinueLoading` keeps loading below `minBufferMs` regardless of bytes when time is
  prioritised, and samples (including back buffer) are Java-heap `byte[]` from `DefaultAllocator`.
  Source: `androidx/media` tag 1.6.1, `DefaultLoadControl.java` (`shouldContinueLoading`),
  `DefaultAllocator.java` (`new byte[individualAllocationSize]`).
- [PLAUSIBLE] Worst-case heap ≈ bitrate × (minBuffer + back buffer). Default settings: 20 s + 60 s.
  Self-heal level 3 with 120 s setting: 240 s + 60 s. At a 4K IPTV bitrate (assumed, not measured,
  e.g. 25 Mbit/s ≈ 3.1 MB/s) that is ~250 MB and ~940 MB, against a `largeHeap` limit that is
  device-specific [UNKNOWN for Shield 2019 / Chromecast GTV; read `getprop dalvik.vm.heapsize`].
- [PLAUSIBLE] Live MPEG-TS is unseekable (`PlaybackController.skip` falls to "can't rewind"), so a
  60 s back buffer there cost memory with no rewind benefit.
- [PLAUSIBLE] Multiview ran up to 4 players, each with its own 60 s back buffer, though tiles never seek.
- Fix (`ExoEngine.kt:64-81`): `setTargetBufferBytes(maxMemory/4, clamp 16–192 MB; /16 per multiview
  tile)`, `setPrioritizeTimeOverSizeThresholds(false)`, back buffer 15 s single view / 0 multiview.
  Trade-off: at very high bitrates the forward buffer is shorter than `bufferSeconds`; at HD
  bitrates nothing changes. Needs device verification (see §5).

### 3.2 Decoder / surface path
- [ESTABLISHED] Video goes to `SurfaceView` (PlayerView default, `ExoEngine.kt:130`; VLC
  `attachViews(..., useTextureView=false)`). Hardware decoders first (`EXTENSION_RENDERER_MODE_ON`,
  decoder fallback on), async MediaCodec queueing forced (`ExoEngine.kt:106`), tunnelling opt-in.
- [UNCERTAIN] NVIDIA AI upscaling: apps cannot toggle it; it is a Shield system setting, and its
  supported resolutions/frame rates are not verified here. The app already keeps the SurfaceView path. Verify on device with the Shield's upscaling demo mode.
- [ESTABLISHED] No decoder lock found: engines are released in `onStop` of both player activities
  (`PlayerActivity.kt:231-234`, `MultiviewActivity.kt:124-127`) and on Multiview slot removal.
- [UNKNOWN] HDR10 / Dolby Vision: no explicit handling; ExoPlayer passes HDR metadata to the codec
  by default. Needs an HDR test stream on device.

### 3.3 Refresh-rate matching (already implemented)
- [ESTABLISHED] `setVideoChangeFrameRateStrategy(ONLY_IF_SEAMLESS)` (`ExoEngine.kt:115`) and a manual
  `preferredDisplayModeId` switch at same resolution for 1× or 2× the frame rate
  (`PlayerActivity.matchDisplayMode`), reset in `onDestroy`. Covers 23.976/24/25/29.97/50/59.94/60.
  The brief's AFR pillar is done; no new code.

### 3.4 Audio
- [ESTABLISHED] Media3 `DefaultRenderersFactory.buildAudioSink` builds `DefaultAudioSink.Builder(context)`,
  which reads HDMI capabilities, so AC-3/E-AC-3/DTS bitstream when the receiver supports it.
  `OffsetRenderersFactory` keeps the default sink.
- [PLAUSIBLE] `VlcEngine` passes no `--spdif`, so the VLC fallback decodes surround to PCM.
- [ESTABLISHED] `LoudnessEnhancer` on a generated session (`ExoEngine.kt:147`), default +6 dB, has no
  effect when bitstreaming. No speech EQ exists.
- [UNKNOWN] TrueHD/Atmos-in-TrueHD: IPTV sports streams normally carry AAC/AC-3/E-AC-3; untested.

### 3.5 D-pad / focus
- [ESTABLISHED] `NeonSurface` was 1.03× + 2 dp accent border; now 1.05× + 3 dp (`Neon.kt:71-74`).
  Accent stays the theme-picker colour (CLAUDE.md "one theme accent"), not hardcoded cyan/violet.
- [ESTABLISHED] 26 `focusRestorer` uses across 32 lazy lists; per-screen trap check needs a device
  or Compose UI tests (none exist: `app/src/androidTest` absent).
- [ESTABLISHED] CLAUDE.md requires `collectAsStateWithLifecycle`, but ~20 TV/phone files use
  `collectAsState()` (e.g. `PlayerActivity.kt:450`). Low impact (players are released on stop), but a rule breach.
- [ESTABLISHED] Player keymap today: ▲▼ zap channels, ◀ games panel, ▶ streams panel, OK controls,
  media keys play/pause and ±3 s. The brief's keymap (▲▼ volume, ◀▶ scrub, OK pause) would replace
  zapping and both panels. Owner decision 2026-12-14: keep the current keymap.

### 3.6 Release pipeline (governance risk)
- [ESTABLISHED] `build.yml` runs on every push to any branch and publishes `build-N` with
  `make_latest: true`. `Updater` reads `releases/latest` and `autoUpdateInstall` defaults to true,
  so pushing any feature branch installs that build on the owner's devices at next app start.
  Recommended fix (owner only; `.github/workflows` is agent-denied): publish only when
  `github.ref == 'refs/heads/main'`.

## 4. Pillars: status and recommended design

| Pillar | Status | Recommendation |
|---|---|---|
| Focus 1.05× / 3 dp | Done (`NeonSurface`) | Keep theme accent |
| Audible focus click | Not built | `AudioManager.playSoundEffect(FX_FOCUS_NAVIGATION_*)` in `NeonSurface.onFocusChanged`, skip first programmatic focus. TV remotes have no haptics [PLAUSIBLE] |
| Brief keymap | Declined by owner 2026-12-14 | Current keymap kept (§3.5) |
| 15 s back buffer / instant rewind | Done via `setBackBuffer(15_000)` | No custom ring buffer: Media3 already keeps samples in RAM |
| Keyframe scrubbing | Not changed | Keep exact seeks for ±3 s; `SeekParameters.CLOSEST_SYNC` only for a future long-scrub mode. "<10 ms" / "sub-30 ms" seek targets are unmeasured |
| Thumbnail preview while scrubbing | Not built | Live IPTV has no trick-play/thumbnail track [PLAUSIBLE]; would need decoding a second stream. Not recommended |
| AFR | Done (§3.3) | — |
| Speech EQ | Not built | Media3 `AudioProcessor` (biquad peaking +6 dB, 1–4 kHz) in an overridden `buildAudioSink`; PCM only, off by default. Float output via `setEnableAudioFloatOutput` |
| Subtitle margin | Not built | Live sports streams rarely carry subtitles [PLAUSIBLE]; low priority. If built: `SubtitleView.setBottomPaddingFraction` |
| `onTrimMemory` governor | Partly redundant | Coil already trims; players are released in `onStop`. Remaining: optional EPG/guide cache trim on `TRIM_MEMORY_RUNNING_CRITICAL` |
| 3-min WorkManager reaper | Not recommended | Nothing remains to release after `onStop`; a worker may run in a fresh process |
| Obsidian HUD palette / JetBrains Mono | Not built | Conflicts with voted style D + theme picker; owner decision. Could ship as one more palette in `Palettes` |

## 5. Verification methods (no numbers recorded until measured)
- Heap: during 4K playback, `adb shell dumpsys meminfo com.fitztv` every 10 s for 10 min, with
  self-heal level forced to 3; also `adb shell getprop dalvik.vm.heapsize`.
- Stalls: Diagnostics export (Settings › Diagnostics) rebuffer count, before/after this change.
- Passthrough: AVR front panel shows Dolby Digital / DTS on an AC-3 stream (ExoPlayer and VLC).
- Focus: walk every screen with ▲▼◀▶ and Back; no element without visible focus, no trap.

## 6. Audit 2026-12-23 (fixes; tests in `shared/src/test/java/com/fitztv/AuditFixesTest.kt`)
- [ESTABLISHED] `TinyXml`: a bare `&` consumed the closing tag. Fixed, tested.
- [ESTABLISHED] Xtream credentials with `# ? / %` or spaces broke stream URLs. Fixed, tested.
- [ESTABLISHED] One failing source removed its channels and replays on refresh. Fixed; channels tested.
- [ESTABLISHED] `Diagnostics` missed `host/user/pass/id` URLs. Fixed, tested.
- [PLAUSIBLE] HLS recording re-appended segments when a playlist listed more than 200 (from code
  reading). Fixed in `Recorder`, not run.
- [ESTABLISHED] `build.yml` runs `:core:testReleaseUnitTest` only, and `core/src/test` does not exist.
  Corrected 2026-12-26: `windows.yml` does run `:shared:test`, but nothing holds the release for it (§8.3).

## 7. Zero-buffer overhaul blueprint (2026-12-24, awaiting owner approval)

Request: zero-buffer live playback, zap < 200 ms, 4K60 on Android TV / Shield. These are targets;
no zap time, stall rate or frame drop has been measured on any device [UNKNOWN].

### 7.1 Map (current)
`PlayerActivity` (keys, `matchDisplayMode`) → `PlaybackController` (`:shared`; watchdog, failover,
tuning) → `PlaybackEngine` → `ExoEngine` (`DefaultLoadControl`, extractors, `Http` OkHttp) | `VlcEngine`.
One player per screen, reused across zaps (`PlaybackController.start`).

### 7.2 Requested item vs code, Media3 and devices

| Requested | Finding | Tag | Proposal |
|---|---|---|---|
| `DualPlayerPool.kt`, warm neighbours | Needs a second provider stream. Plans limited to 1 connection would drop or refuse the live one. `XtreamClient.connections` already reads the limit; M3U has none | [ESTABLISHED] code, [PLAUSIBLE] provider behaviour | Build gated: one warm player, off unless a spare connection is reported |
| Zap < 200 ms | Cold zap = connect + keyframe wait + `bufferForPlaybackMs` 1500 ms (`StreamTuning.startMs`), so a cold zap cannot meet it | [ESTABLISHED] | Target only for a warm hit; lower level-0 `startMs` to 500 ms for cold zaps |
| "Adjacent channels" | ▲▼ walks `PlaybackQueue`. When opened from a game, the queue is alternative streams of that game | [ESTABLISHED] | Warm the next queue entry in the last zap direction |
| Pre-buffer while browsing EPG | Same connection cost; players exist only in player screens | [ESTABLISHED] | Not in first pass |
| No audio pops / black frame | `setKeepContentOnPlayerReset(true)` already holds the last frame on a reused player | [ESTABLISHED] | Warm swap must attach the new surface before releasing the old |
| `LocalStreamProxy.kt` | ExoPlayer already uses OkHttp; a localhost proxy adds a copy and a failure point and offers nothing OkHttp can't | [PLAUSIBLE] | Don't build |
| `SO_RCVBUF`/`SO_SNDBUF` 256 KB | Setting `SO_RCVBUF` replaces TCP receive autotuning (tcp(7)). If the window stays near 256 KB, a 200 ms path tops out near 10 Mbit/s. `SO_SNDBUF` does nothing for downloads | [PLAUSIBLE] (arithmetic; device `rmem` limits unknown) | Don't set |
| DoH "bypasses throttling" | DoH encrypts the DNS lookup only; stream traffic and server IP stay visible to the ISP | [ESTABLISHED] | Optional opt-in DNS via OkHttp, only if DNS hijacking is seen |
| Keep-alives | `Http.client` keeps 8 connections for 5 min; `steady` turns reuse off on purpose for bad streams | [ESTABLISHED] | Done |
| `AdaptiveLoadControl.kt` | `DefaultLoadControl` thresholds are fixed at build; a custom `LoadControl` can vary them. An app cannot see TCP packet loss, only stalls and throughput | [ESTABLISHED] (1.6.1 source) | Wrapper driven by rebuffers: min 2.5 s, up to 15 s; byte cap unchanged |
| min 2.5 s / start 500 ms | Lower than today's 8 s floor: faster start, more rebuffers on bursty IPTV | [PLAUSIBLE] | Ship with the adaptive raise, compare rebuffer counts |
| Extractor flags | Both already set (`ExoEngine.extractors`) | [ESTABLISHED] | Done |
| Custom TS demuxing | 8 load retries plus controller reconnect/failover exist; a demuxer fork must be kept in step with Media3 | [PLAUSIBLE] | Only if Diagnostics shows a specific parser error |
| SurfaceView | Already used; Android views have no DOM | [ESTABLISHED] | Done |
| Tunneling on | Already an opt-in setting. Black-screen switching and audio offset don't work while tunneled; support varies by device and stream | [ESTABLISHED] code | Keep opt-in, default off |
| Force Tegra decoder names | Names in the request are not verified; hardware decoders already come first; Chromecast GTV is not Tegra | [UNCERTAIN] names | Don't hardcode; read the decoder name from Diagnostics |
| AFR via `Display.Mode` | Built (§3.3) | [ESTABLISHED] | Done |
| 4K60 stability | No app-side block found; needs a 4K60 stream on device | [UNKNOWN] | Measure |

### 7.3 Phase 2 plan (after approval, each step its own small diff)
1. Zap timer in Diagnostics: `play()` to `onFirstFrame`, per channel. Baseline on the Shield.
2. Level-0 `startMs` 1500 → 500; test in `shared/src/test`.
3. Rebuffer-driven adaptive `LoadControl` in `:core`.
4. Gated warm player (`DualPlayerPool`), TV and phone; setting "Fast zap", off without a spare connection.
5. Optional: DoH toggle.

Owner choices: (a) accept the proposals above; (b) tunneling default on despite losing black-screen
switching; (c) warm player even when the connection limit is unknown.

### 7.4 Acceptance (measured, on the Shield and one non-Tegra device)
Median and worst zap time, cold and warm, 20 zaps each; rebuffers per hour before/after;
`dumpsys meminfo` with the warm player; no provider 403/429/458 with fast zap on.

### 7.5 Owner preference, 2026-12-24 (overrides 7.2 and 7.3 where they differ)
- Stay on a 4K/1080p stream and buffer behind live rather than switch early or hold the live edge.
- The buffering and stream-switching behaviour is being built separately (stream quality work).
  Phase 2 must not change `PlaybackController` switching, stall handling or rebuffer windows.
- Step 2 (start buffer 500 ms) is for first play only; compare rebuffer counts and revert if worse.
- Step 3 (adaptive `LoadControl`) waits until that work is merged, and never lowers its rebuffer windows.

### 7.6 Warm player as built (2026-12-24)
- Gate: setting "Fast zap" (default on), Xtream source with `max_connections >= 2` and one free, live,
  no multiview, tunneling, VLC engine, picture-in-picture mute or remembered stream fix.
- Starts after 5 s of smooth playback on the next queue entry in the last zap direction. Dropped on a
  stall, error, pause or failover.
- With fast zap on and an Xtream source, each player's buffer cap is heap/6 instead of heap/4.
- The warm player has no surface, so the decoder starts on the zap [PLAUSIBLE]; zap time is unmeasured.
- Not handled: a scheduled recording that starts while the warm player holds the last free stream.

### 7.7 Adaptive buffer as built (2026-12-24)
- For 5 min after a rebuffer, loading continues to the maximum (buffer setting + 20 s) instead of
  waiting for the refill mark. Byte cap, start and rebuffer windows are unchanged.
- The requested 2.5 s minimum is not used: it sits below today's floor and would let the buffer drain
  further, against §7.5.
- [PLAUSIBLE] Little effect on live MPEG-TS: the server sends at about real time, so only the pauses
  that fall behind live add buffer. HLS is limited by the playlist window.

## 8. Audit 2026-12-26 (`main` at `d073290`, build-181; no app code changed)

The request's placeholders were empty; the repo's own values apply: Fitz TV, `com.fitztv`, Kotlin 2.1 / Compose TV 1.0.0 /
Media3 1.6.1 / libVLC 3.6.2. Everything below was found by reading code. Nothing was run on a device.

### 8.1 Faults to fix (no design choice needed)
| # | Fault | Evidence | Tag | Fix |
|---|---|---|---|---|
| F1 | TV player: with the Stats panel open, Back leaves the game instead of closing Stats | `BackHandler` in `PlayerActivity.kt` is enabled only when `ov.panel != NONE`; Stats is `ov.stats` | [ESTABLISHED] | Close Stats first (1 to 2 lines) |
| F2 | TV guide grid: the red now line stops moving | `GridGuide.kt:65` creates `nowTick` without `remember`. The loop keeps writing to the first state object; after the first update the screen reads a newer one | [ESTABLISHED] code, [PLAUSIBLE] on screen | Wrap in `remember` |
| F3 | Same grid: the now line is hidden behind the programme on air | It is the first child in the `Box`, so programme cells draw over it | [ESTABLISHED] order, [PLAUSIBLE] on screen | Draw it last |
| F4 | Lint can't fail a build | `abortOnError = false` in `app`, `mobile`, `core`, though the rules say lint "must pass". Lint has a check for F2's mistake (`UnrememberedMutableState`) | [ESTABLISHED] | `abortOnError = true` plus a baseline for existing findings |
| F5 | Scheduled recordings on Android 12+ may stop after about 10 minutes | `RecordWorker` swallows a failed `setForeground`. Android 12+ limits foreground starts from the background, and an ordinary worker has about 10 minutes. The Shield (Android 11) is not affected | [PLAUSIBLE] | Report the failure and mark the recording; test on the phone |
| F6 | Cancelled work carries on for a step | `runCatching` around suspend calls, e.g. `Repository.kt:182, 524, 546`, `Alerts.kt:73`, `LiveScoresDream.kt:67` | [ESTABLISHED] pattern, [PLAUSIBLE] effect | Rethrow `CancellationException` |
| F7 | Small file writes on the main thread during playback | `PlaybackController.flushWatch` every 60 s and `hints.record` write JSON in the player's scope | [ESTABLISHED] | Move the write to `Dispatchers.IO` |
| F8 | Stale text | Settings says "plain neon background" and that the guide is built "once a day"; `README.md` still describes a "neon purple interface" and, in its features list, OK opening live stats | [ESTABLISHED] | Correct the text |

### 8.2 Design choices (vote in `VOTING_CARD.html`)
1. Player controls: 10 to 12 buttons in one sideways-scrolling row, plus an audio sync row (`TransportBar`).
2. TV guide grid: F2/F3 only, or also a detail strip for the highlighted programme.
3. Settings: one flat list of 38 rows (`SettingsScreen.kt`).
4. Score alerts on TV: the home banner takes focus (`AlertBanner`), and in the player OK is taken over for 12 s
   (`PlayerActivity.dispatchKeyEvent`), so a press meant for something else changes the game.
5. Colours: keep the 8 themes, or add the slate and cyan palette from the owner's preferences as a ninth.
6. Phone setup page (`PairingServer.page`): still the old purple-to-pink gradient, against the style rules.

Owner vote 2026-12-27: 1B, 2B, 3B, 4C, 5B, 6B and all fixes. 4C (badge, no pop-up) also applies to the phone; its system
notifications are unchanged. F5 is reported on the recording rather than cured: Android decides whether it may run.

### 8.3 Release safety (owner edit, `.github/workflows` is agent-denied)
- [ESTABLISHED] Still open from §3.6: every push to any branch publishes the latest release.
- [ESTABLISHED] `:shared:test` runs in `windows.yml`, a separate workflow, so a failing test does not stop `build.yml` publishing.
- Proposed `build.yml` change: build step `./gradlew --no-daemon :shared:test :core:testReleaseUnitTest assembleRelease`, and
  `if: github.ref == 'refs/heads/main'` on "Publish release". Feature branches then build without reaching devices.

### 8.4 Token rules: what was taken from the requested repos
Read in full before use. Sizes are characters divided by 4, not a tokenizer count.

| Repo (commit) | Result |
|---|---|
| `leogallego/claude-skills-tokens` (`f1cb4d0`) | `token-hygiene` added (Apache-2.0, read-only checks). `token-optimizer` skipped: it starts five or six subagents. Path-scoped rules and a short `CLAUDE.md` applied |
| `BKproduct/claude-code-skills` (`e417c13`) | Not copied: the skills are marked "Proprietary" and there is no licence file. The general ideas (index-style `CLAUDE.md`, what to keep when compacting, narrow command output) are written in our own words |
| `valorisa/Claude-Skills` (`698e8ed`) | `rescue-tokens` skipped: it switches models, clears context and refuses requests without asking, and bans confidence notes, which the owner requires. Its 90% figure is its author's own claim about reply length |
| `KINGSTAR-OMEGA/claude-token-optimizer` (`b197b0e`) | Skipped: it bans plain-language replies (JSON only) and `grep`, stops for approval on each large task and hardcodes Flutter commands |
| `HermeticOrmus/token-optimization-skills` (`afe3156`) | `CLAUDE_AUTOCOMPACT_PCT_OVERRIDE=70` set. `MAX_THINKING_TOKENS` not set: adaptive-reasoning models ignore nonzero budgets ([costs](https://code.claude.com/docs/en/costs)); use `/effort` |
| `mattpocock/skills` (`688f28b`) | Three were already installed (PR 29); nothing else needed for an audit |
| `anthropics/skills`, `vercel-labs/agent-skills`, `vercel-labs/agent-browser` | Skipped: web, React and Office skills, and a browser CLI to install. This is a Kotlin app and Playwright is already available |

Model tiers are already in `.claude/settings.json`: `opusplan` (Opus plans, Sonnet edits) and Haiku subagents. They apply to
Claude Code sessions started in this repo; a cloud project thread keeps the model it was started with [PLAUSIBLE].

### 8.5 Checks for this audit
- `:shared:test`: 61 tests, 0 failures (copy of `:shared` with a shared-only Gradle settings file, exit 0).
- Not run: `assembleDebug`, `testDebugUnitTest`, `lintDebug` (no Android SDK here). Build-181 is the last green Android build.

## 9. Audit 2026-12-30

Scope: what §8 had not settled. Tags follow §8.

**Stack.** [ESTABLISHED] Kotlin, Compose TV and Media3/libVLC for Android; Compose Desktop on `:shared` for Windows.
[PLAUSIBLE] No Rust or Tauri change is justified: decoding is already in the platform players and no audio-latency
bottleneck has been measured.

**Fixed** (found by reading code, not reproduced on a device):
| # | Fault | Fix |
|---|---|---|
| G1 | Goals seen in the player raised score alerts after leaving it (last score not updated while watching) | `Alerts.check` records the score |
| G2 | An HLS recording that reconnected appended the whole playlist window again; a failed segment was never retried | `Recorder` keeps the seen list across retries, adds after download |
| G3 | TV setup page cut a form over 16,384 characters, so a long sync code failed as "not valid" | `PairingServer` accepts 128 KB and refuses more |

**Skipped:** fonts and layout (voted style D stands until a new vote, see `VOTING_CARD.html`, which replaces the §8.2
card); new skills and rule files (the requested ones exist or would duplicate `.claude/rules/`); new features.

**Checks:** `:shared:test` 66 tests, 0 failures. `Alerts.kt` and `Recorder.kt` compiled against `android-all` plus
AndroidX stubs. A temporary HTTP test of `PairingServer` passed (40,000 characters accepted, 200,000 refused).
Not run: `assembleDebug`, `testDebugUnitTest`, `lintDebug` (no Android SDK).

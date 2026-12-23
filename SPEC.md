# Fitz TV — technical spec and audit (Android TV / phone)

Audit date: 2026-12-14, `main` at `7c3e161`. Scope: `:app` (TV), `:mobile`, `:core`, `:shared`.
`windows/` and `:desktop` are out of scope (see `windows/SPEC.md`).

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
- [ESTABLISHED] CI runs `:core:testReleaseUnitTest` only, and `core/src/test` does not exist, so
  `shared/src/test` never runs in CI. Owner fix in `build.yml`: add `:shared:test`.

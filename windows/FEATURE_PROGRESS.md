# Fitz TV Windows: Progress

Last updated: 2026-12-08 · Vote 2026-12-08 (SPEC.md section 7): WinUI app frozen; rewrite as Compose Desktop `:desktop` on a shared Kotlin core. Planning complete. D0 done. Next: D1 spike (needs the AMD handheld).

## Votes (recorded)
- [x] 1A Multi-pane Fluent grid + Theater toggle
- [x] 2A libmpv D3D11
- [x] 3A Right slide-over stats drawer
- [x] 4B Quick overlay bar only (EPG grid dropped)
- [x] 5A ESPN + TheSportsDB + local TimeZoneInfo
- [x] Repo: `windows/` subfolder · Framework: WinUI 3

## Done
- [x] Phase 1 research and vote
- [x] Phase 2 config: `CLAUDE.md`, `.claude/settings.json`, `.claude/agents/reviewer.md`, `.claude/rules/windows-ui.md`
- [x] Phase 3 `SPEC.md`

## Backlog (Phase 5)
- [x] 1. Solution scaffold: `FitzTV.Core`, `FitzTV.Windows`, `FitzTV.Tests`, CI `.github/workflows/windows.yml`
- [x] 2. M3U parser + tests
- [x] 3. Xtream client + tests
- [x] 4. XMLTV now/next parser + tests
- [~] 5. libmpv host written (child HWND, wid). **Spike not run**: needs Windows + libmpv-2.dll
- [x] 6. Playback controller (start timeout, stall watchdog, failover) + tests
- [x] 7. ESPN adapter, TheSportsDB badge parser, image cache, kickoff conversion + tests (ESPN sample is hand-written)
- [~] 8. Shell: Mica, docked list, Theater toggle. Written, **never compiled**
- [~] 9. Stats drawer (live games list). Written, never compiled
- [~] 10. Quick overlay. Written, never compiled
- [ ] 11. Reviewer subagent pass against SPEC.md
- [~] 12. Crests in fixtures (ImageCache), fixture click plays the first channel whose name has a team, list auto-collapses under 900 px. Not done: per-team stats, draggable splitter

## Phase 6: performance suite (vote 2026-11-16: [x] Option A)
- [~] 0.5 ms timer lock (written, not run)
- [~] OptiScaler proxy manager + preset/frame-gen controls (bundled by CI)
- [~] mpv tuning: display-resample, interpolation, shader cache, 150 MiB cache
- [x] Clutch Edge buffer logic + tests; [~] wired to the selected channel by team-name match
- [~] Stream pre-warm on channel start
- [~] Standings + win-probability in the drawer (parsers tested on hand-written samples; UI not compiled until CI)
- [~] OptiScaler files fetched in CI (pinned v0.9.5); ini names confirmed; effect on video untested
- [ ] Shader warm-up beyond the cache

## Verification criteria
- `dotnet test tests/FitzTV.Tests`: 16/16 pass on Linux (done). `dotnet build` of the full solution passes on Windows (not yet).
- No `*ThemeTransition` in XAML; all navigation uses `SuppressNavigationTransitionInfo`.
- Focus ring visible on every control by keyboard and gamepad.
- Spike result for item 5 recorded here before any playback work continues.
- ESPN field names confirmed with a real response and SPEC.md updated.

## Notes
- The Stop hook runs `dotnet build`; it needs the .NET SDK, so it will fail on machines without it
  (such as this Linux session). Run Claude from `windows/` on Windows for the hook to behave.
- Hooks in `windows/.claude/` load only when Claude is started from `windows/`.

## Phase 7: Kotlin desktop rewrite (vote 2026-12-08, SPEC.md section 7)
Votes: 1B mpv + VLC fallback · 2A child window + overlay window · 3B Compose Desktop on shared core · 4A poster Home + multi-pane Watch · 5B zero motion · 6B keep OptiScaler (AMD handheld) · F1 F2 F3 F4 F5 F7 F8.
- [x] Planning (SPEC.md section 7)
- [x] D0 `:shared` JVM module (SPEC.md 7.1b). Done: module, 5 seams, `XmltvParser` (TinyXml) and `TsSniffer` (H264Sps) ported, `Highlights`/`Multiview`/`PlaybackQueue`/`Diagnostics` split, 24 tests pass on JVM (`./gradlew :shared:test`). `PlaybackController` + `PlaybackEngine` moved too (`EngineHost` seam). Verified 2026-12-08: `:shared:test`, `assembleDebug`, `lintDebug` pass locally; CI green on the first D0 commit. Not run on a device.
  - One window (user request): everything inside the main window; overlay is an owned child; multiview is an in-window grid (SPEC.md 7.1a).
  - Verify: `./gradlew testDebugUnitTest assembleDebug lintDebug` pass; `./gradlew :shared:test` passes.
- [~] D1 spike written 2026-12-08 (`desktop/`), compiles; never run on Windows. CI job `desktop` builds `FitzTV-Desktop-D1-x64.zip` (artifact of the windows workflow run). Stream: first argument, `FITZ_SPIKE_URL`, or `%LOCALAPPDATA%\FitzTV\spike-url.txt`, else a public Apple test stream. mpv log: `%LOCALAPPDATA%\FitzTV\mpv.log`.
  - Gate (AMD handheld), report each as pass/fail: (1) picture plays; (2) overlay shows `hwdec-current : d3d11va`; (3) overlay text and buttons visible OVER the video; (4) pad D-pad/stick moves the teal focus border, A presses (counter rises); (5) one taskbar entry, overlay follows when the window is moved/resized/minimised; (6) closing exits cleanly with no leftover process.
- [ ] D2 sources setup, Home, Watch, Fixtures, VLC fallback (vlcj)
- [ ] D3 F1 game page (Streams / Box score / Replays) · F4 self-healing streams
- [ ] D4 F2 scorebug + score cards · F3 catch-up, From start, key moments
- [ ] D5 F5 multiview (grid / per monitor) · F7 favourites, Prefer, search · F8 settings, themes, diagnostics, updater
- [ ] D6 package (runtime, libmpv, libVLC, OptiScaler), Clutch Edge, pre-warm, timer; remove `windows/`
- Needs your OK: CI for `:desktop` means editing `.github/workflows/windows.yml` (workflows are on the protected list).

---
paths: ["app/src/main/java/**/*.kt"]
---

# TV UI rules (10-foot)

- Components: Jetpack Compose TV 1.0.0 — `androidx.tv.material3.*` (`Card`, `Button`, `Surface`)
  inside the standard `androidx.compose.foundation.lazy.LazyRow` / `LazyColumn`. Do not use
  `TvLazyRow` / `TvLazyColumn` (deprecated). `androidx.compose.material3` only where tv-material
  has no equivalent (text fields).
- Focus feedback: every focusable element shows distinct focus with scale ≥ 1.03× or an accent
  border ≥ 2dp. Cards/buttons use `NeonSurface`: 1.05× scale + 3dp theme-accent border. Focus is
  driven via `FocusRequester`. No glow. Accent comes from the theme picker (`Neon.Purple`), never hardcoded.
- 0 ms snap: no `animateScrollToItem`/tween on D-pad moves beyond tv-material's built-in focus scale.
- D-pad memory: wrap channel/category lists (rows/columns of focusables) in
  `Modifier.focusRestorer()` so returning restores the last focused item and scroll position;
  no focus traps (↑ reaches top nav, Back exits).
- Banners and alerts never take focus or a key press the viewer meant for something else (known breach: `AlertBanner`, `SPEC.md` §8).
- State made during composition is wrapped in `remember` (known breach: `GridGuide` `nowTick`).
- Initial focus: each screen/dialog requests focus on its first meaningful element
  (`LaunchedEffect { runCatching { requester.requestFocus() } }`).
- Overscan-safe: 48dp horizontal page padding; text ≥ 12sp; tabular figures for scores/times.
- Skills: `compose-focus-navigation`, `jetpack-compose-performance`, `compose-expert` (`references/tv-compose.md`).
- Collect StateFlows lifecycle-aware: `collectAsStateWithLifecycle` (Compose), `repeatOnLifecycle` (activities and polling loops).

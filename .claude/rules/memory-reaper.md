---
paths: ["core/src/main/java/com/fitztv/**/*.kt", "app/src/main/java/com/fitztv/**/*.kt"]
---

# Memory rules

- Players are released in `PlayerActivity.onStop` / `MultiviewActivity.onStop`; nothing streams or
  holds decoder/VRAM in the background. A delayed background "reaper" has nothing to release; do
  not add a WorkManager worker for in-process memory (by the time it runs the players are gone, and
  it may start in a fresh process with nothing to free).
- Coil 2 already trims its memory cache from `onTrimMemory` (`coil.util.SystemCallbacks`).
- New in-memory caches must be bounded and register `ComponentCallbacks2` if they exceed ~8 MB.
- Media buffer budget: see `media-engine.md` (bytes capped from `Runtime.maxMemory()`).
- No heap numbers in docs without a measurement: `adb shell dumpsys meminfo com.fitztv` during
  playback, or Android Studio Memory Profiler, on the named device.

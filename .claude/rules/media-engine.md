---
paths: ["core/src/main/java/com/fitztv/player/**/*.kt", "shared/src/main/java/com/fitztv/player/**/*.kt", "app/src/main/java/com/fitztv/player/**/*.kt", "mobile/src/main/java/com/fitztv/mobile/player/**/*.kt"]
---

# Media engine rules

- Engines: Media3 ExoPlayer (`ExoEngine`, primary) and libVLC (`VlcEngine`, fallback). Android has
  no libmpv and no project C++/JNI code; libmpv is desktop/Windows only.
- Buffer: use `DefaultLoadControl` (`setBufferDurationsMs`, `setTargetBufferBytes`,
  `setBackBuffer`). No custom demuxer ring buffers: samples already live in `DefaultAllocator`.
  Buffered bytes (ahead + back buffer) stay capped by a share of `Runtime.maxMemory()`.
- Back buffer: 15 s single view, 0 in multiview. Live MPEG-TS is unseekable, so its back buffer is
  never used for rewinds; do not raise it to "make rewind work" there (use catch-up/archive).
- Seeking: default `SeekParameters` (exact) for ±3 s skips. Use `CLOSEST_SYNC` only for coarse
  scrubbing where landing up to a GOP away is acceptable.
- Video output: `SurfaceView` (PlayerView default / VLC `useTextureView = false`). Never switch to
  `TextureView`: it composites in the app window and leaves the hardware overlay path.
- Refresh rate: `setVideoChangeFrameRateStrategy(ONLY_IF_SEAMLESS)` plus `PlayerActivity.matchDisplayMode`
  (`preferredDisplayModeId`, same resolution, integer multiple ≤ 2). Off in multiview.
- Lifecycle: release every engine in `onStop`; never keep a player across configuration changes.
- Skills: `media3-live-streaming`, `media3-bandwidth-abr`, `media3-lifecycle-state`. They target Media3 1.10.1;
  this project is on 1.6.1, so check an API exists before using it, and this file wins over them.

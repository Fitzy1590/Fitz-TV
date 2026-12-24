---
paths: ["core/src/main/java/com/fitztv/player/**/*.kt", "shared/src/main/java/com/fitztv/player/**/*.kt", "shared/src/main/java/com/fitztv/data/Http.kt", "app/src/main/java/com/fitztv/player/**/*.kt"]
---

# IPTV engine rules (zap, network, buffering)

Base rules: `media-engine.md`, `audio-dsp.md`, `memory-reaper.md`. Design: `SPEC.md` §7.
Items marked (proposed) are not built and need owner approval of `SPEC.md` §7.

## Provider connections
- A second player is a second provider connection. (proposed) Warm up only when the Xtream account
  reports `max_connections - active_cons >= 1` beyond the stream already playing; unknown (M3U) = off.
- Never warm up in multiview, picture-in-picture, recording, or after a 403/429/458 "busy" error.

## Players
- (proposed) Warm player: audio disabled, byte budget taken out of the active player's heap share,
  released in `onStop`. No third player.

## Network
- All stream HTTP goes through `Http.client` / `Http.steady` (OkHttp). No local proxy server.
- Do not set `SO_RCVBUF` / `SO_SNDBUF`: a fixed receive buffer turns off TCP autotuning.
- DoH, if built, is an opt-in `okhttp3.Dns` with system-DNS fallback. It hides lookups only;
  never describe it as beating throttling.

## Fault tolerance and decode
- Keep `FLAG_ALLOW_NON_IDR_KEYFRAMES | FLAG_DETECT_ACCESS_UNITS`. No forked TS demuxer.
- No hardcoded decoder names; platform order, hardware first.
- Tunneling stays opt-in: it disables black-screen switching and audio offset.

## Measurement
- No latency, stall or frame-rate claim without a number from a named device.

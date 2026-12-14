---
paths: ["core/src/main/java/com/fitztv/player/**/*.kt"]
---

# Audio rules

- Passthrough: keep `DefaultRenderersFactory.buildAudioSink` (`DefaultAudioSink.Builder(context)`), which
  reads HDMI audio capabilities and bitstreams AC-3/E-AC-3/DTS when the sink supports them. Platform
  decoders first (`EXTENSION_RENDERER_MODE_ON`); FFmpeg only fills codec gaps.
- Any DSP (speech EQ, loudness) is PCM-only: it cannot touch a passthrough bitstream. Say so in the UI.
- DSP goes in a Media3 `AudioProcessor` passed via an overridden `buildAudioSink`, not via
  `android.media.audiofx` on the session (device-dependent). Off by default; zero cost when off.
- `VlcEngine` does not set `--spdif`, so the VLC fallback decodes surround to PCM.
- Never block the audio thread; no allocation per buffer in `queueInput`.

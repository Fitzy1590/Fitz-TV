package com.fitztv.player

enum class ErrorKind { NETWORK, BEHIND_LIVE, UNSUPPORTED, ENDED }

interface EngineCallback {
    fun onBuffering(buffering: Boolean)
    fun onPlaying()
    fun onError(kind: ErrorKind, message: String)
    fun onVideoInfo(width: Int, height: Int, fps: Float, decoder: String?)
    /** A picture actually reached the screen (not just a format announced by the playlist). */
    fun onFirstFrame() {}
}

/** Where playback is in the stream: used for the progress bar and seeking. */
data class Timeline(
    val positionMs: Long = 0,
    /** Length of the seekable window (live DVR window, archive or VOD); 0 if unknown. */
    val durationMs: Long = 0,
    val seekable: Boolean = false,
    val live: Boolean = true,
)

/** What a player needs from the platform: the engines themselves and the Wi-Fi lock. Android and desktop each implement it. */
interface EngineHost {
    fun createEngine(
        vlc: Boolean, settings: com.fitztv.data.AppSettings, callback: EngineCallback,
        multiview: Boolean, tuning: StreamTuning,
    ): PlaybackEngine
    /** Whether this platform can run a second, hidden player for fast zapping. */
    val canWarm: Boolean get() = false
    fun acquireWifiBoost() {}
    fun releaseWifiBoost() {}
}

/** Common surface over ExoPlayer, libVLC and libmpv. How the picture reaches the screen is up to the platform. */
interface PlaybackEngine {
    val name: String
    /** True for the VLC engine (the fallback), false for the primary engine. */
    val isVlc: Boolean get() = false
    fun play(url: String)
    /** Re-open the current stream at the live edge. */
    fun reconnect()
    fun positionMs(): Long
    /** Looks at the picture on screen and reports whether it is completely black. Never calls back if it can't tell. */
    fun sampleBlack(result: (Boolean) -> Unit) {}
    /** Step down one adaptive rung. Returns false when the stream has nothing lower. */
    fun lowerQuality(): Boolean
    fun restoreQuality()
    fun release()

    fun pause()
    fun resume()
    /** Seek within the stream; false if this stream can't seek. */
    fun seekTo(positionMs: Long): Boolean
    /** Jump to the live edge of a live stream. */
    fun seekToLive()
    fun timeline(): Timeline
    /** 0 = muted, 1 = full (multiview: only the selected tile has sound). */
    fun setVolume(volume: Float)
    /** Whether this engine pauses when another app takes audio focus (off in picture-in-picture so both keep playing). */
    fun setHandleAudioFocus(handle: Boolean) {}
    /** Bitrate of the video being played, if the stream says (HLS renditions do). */
    fun bitrateKbps(): Int? = null
    /** Audio/video sync: positive = audio later, negative = audio earlier (milliseconds). */
    fun setAudioOffsetMs(ms: Int) {}
}

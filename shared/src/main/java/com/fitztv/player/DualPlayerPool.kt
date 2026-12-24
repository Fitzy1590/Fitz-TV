package com.fitztv.player

import com.fitztv.data.AppSettings
import com.fitztv.data.Channel
import com.fitztv.data.SourceType
import com.fitztv.sources.XtreamClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The second ("warm") player: plays the next channel in the queue, muted and off screen, so that
 * zapping to it skips the connect and first buffer. [PlaybackController] decides when it may run.
 */
internal class WarmPlayer(val channel: Channel, host: EngineHost, settings: AppSettings, onFailed: () -> Unit) : EngineCallback {
    /** Set on the zap: from then on every engine event goes to the controller. */
    private var target: EngineCallback? = null
    private val failed: () -> Unit = onFailed
    var ready = false
        private set
    var video: (() -> Unit)? = null
        private set

    val engine: PlaybackEngine = host.createEngine(false, settings, this, false, StreamTuning())

    fun start() {
        engine.setVolume(0f)
        engine.setHandleAudioFocus(false)   // must not pause the player on screen
        engine.play(channel.streamUrl)
    }

    fun handOver(to: EngineCallback) { target = to }

    override fun onBuffering(buffering: Boolean) {
        target?.onBuffering(buffering) ?: run { if (buffering) ready = false }
    }

    override fun onPlaying() { target?.onPlaying() ?: run { ready = true } }

    override fun onError(kind: ErrorKind, message: String) { target?.onError(kind, message) ?: failed() }

    override fun onVideoInfo(width: Int, height: Int, fps: Float, decoder: String?) {
        target?.onVideoInfo(width, height, fps, decoder) ?: run { video = { target?.onVideoInfo(width, height, fps, decoder) } }
    }

    override fun onFirstFrame() { target?.onFirstFrame() }
}

/** True when the provider says a stream is free besides the ones already open. Unknown (M3U) = no. */
internal suspend fun hasSpareStream(settings: AppSettings, channel: Channel): Boolean {
    val source = settings.sources.firstOrNull { it.id == channel.sourceId && it.type == SourceType.XTREAM } ?: return false
    val (max, active) = withContext(Dispatchers.IO) { XtreamClient.connections(source, settings.userAgent) } ?: return false
    // A one-stream plan never qualifies, even if the provider is slow to count the stream on screen.
    return max >= 2 && max - active >= 1
}

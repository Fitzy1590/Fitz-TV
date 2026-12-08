package com.fitztv.desktop

import com.fitztv.player.EngineCallback
import com.fitztv.player.ErrorKind
import com.fitztv.player.PlaybackEngine
import com.fitztv.player.Timeline
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** What mpv reports right now; the spike overlay prints it so a human can check the gate. */
data class MpvInfo(
    val hwdec: String = "", val vo: String = "", val width: Int = 0, val height: Int = 0, val fps: Float = 0f,
    val positionMs: Long = 0, val buffering: Boolean = false, val paused: Boolean = false, val muted: Boolean = false,
    val error: String? = null,
)

/**
 * libmpv through JNA. mpv draws into the native window [hwnd] (option `wid`), the HWND of a heavyweight AWT Canvas.
 * Hardware decoding: D3D11 (`hwdec=d3d11va`), which AMD, Intel and NVIDIA all support.
 */
class MpvEngine(hwnd: Long, private val cb: EngineCallback, logFile: File? = null) : PlaybackEngine {
    override val name = "mpv"
    private val lib = MpvLib.load()
    @Volatile private var ctx: Pointer? = lib.mpv_create() ?: error("mpv_create failed")
    private val _info = MutableStateFlow(MpvInfo())
    val info: StateFlow<MpvInfo> = _info
    @Volatile private var url: String? = null
    @Volatile private var started = false
    @Volatile private var firstFrame = false
    @Volatile private var lastPos = -1.0
    private val poller: Thread

    init {
        val c = ctx!!
        fun opt(k: String, v: String) { lib.mpv_set_option_string(c, k, v) }
        opt("wid", hwnd.toString())
        opt("vo", "gpu-next,gpu")
        opt("gpu-api", "d3d11")
        opt("hwdec", "d3d11va,d3d11va-copy,no")
        opt("cache", "yes"); opt("demuxer-max-bytes", "64MiB"); opt("demuxer-readahead-secs", "10")
        opt("network-timeout", "15")
        opt("user-agent", "FitzTV/1.0")
        opt("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=4")
        opt("video-sync", "display-resample")
        opt("osc", "no"); opt("osd-level", "0"); opt("input-default-bindings", "no"); opt("input-vo-keyboard", "no")
        opt("idle", "yes"); opt("keep-open", "yes")
        logFile?.let { it.parentFile?.mkdirs(); opt("log-file", it.absolutePath) }
        val rc = lib.mpv_initialize(c)
        if (rc < 0) { lib.mpv_terminate_destroy(c); ctx = null; error("mpv_initialize: " + lib.mpv_error_string(rc)) }
        poller = Thread({ poll() }, "mpv-poll").apply { isDaemon = true; start() }
    }

    private fun prop(name: String): String? {
        val c = ctx ?: return null
        val p = lib.mpv_get_property_string(c, name) ?: return null
        return try { p.getString(0, "UTF-8") } finally { lib.mpv_free(p) }
    }

    private fun set(name: String, value: String) { ctx?.let { lib.mpv_set_property_string(it, name, value) } }

    private fun poll() {
        var wasBuffering = false
        while (ctx != null) {
            try {
                val pos = prop("time-pos")?.toDoubleOrNull()
                val buffering = prop("paused-for-cache") == "yes"
                val w = prop("video-params/w")?.toIntOrNull() ?: 0
                val h = prop("video-params/h")?.toIntOrNull() ?: 0
                val fps = prop("container-fps")?.toFloatOrNull() ?: 0f
                val hw = prop("hwdec-current").orEmpty()
                val idle = prop("idle-active") == "yes"
                if (buffering != wasBuffering) { wasBuffering = buffering; cb.onBuffering(buffering) }
                if (pos != null && pos != lastPos) {
                    if (!started) { started = true; cb.onPlaying() }
                    lastPos = pos
                }
                if (w > 0 && !firstFrame) { firstFrame = true; cb.onVideoInfo(w, h, fps, hw.ifBlank { null }); cb.onFirstFrame() }
                val err = if (idle && url != null && started) "Stream ended" else null
                if (err != null) cb.onError(ErrorKind.ENDED, err)
                _info.value = MpvInfo(
                    hwdec = hw, vo = prop("current-vo").orEmpty(), width = w, height = h, fps = fps,
                    positionMs = ((pos ?: 0.0) * 1000).toLong(), buffering = buffering,
                    paused = prop("pause") == "yes", muted = prop("mute") == "yes", error = err,
                )
            } catch (_: Throwable) { /* handle destroyed while polling */ }
            try { Thread.sleep(250) } catch (_: InterruptedException) { return }
        }
    }

    override fun play(url: String) {
        this.url = url; started = false; firstFrame = false; lastPos = -1.0
        ctx?.let { lib.mpv_command(it, arrayOf("loadfile", url, "replace")) }
    }

    override fun reconnect() { url?.let { play(it) } }
    override fun positionMs(): Long = ((prop("time-pos")?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
    override fun lowerQuality(): Boolean = false
    override fun restoreQuality() {}
    override fun pause() = set("pause", "yes")
    override fun resume() = set("pause", "no")
    fun setMuted(m: Boolean) = set("mute", if (m) "yes" else "no")

    override fun seekTo(positionMs: Long): Boolean {
        val c = ctx ?: return false
        return lib.mpv_command(c, arrayOf("seek", (positionMs / 1000.0).toString(), "absolute")) >= 0
    }

    override fun seekToLive() { ctx?.let { lib.mpv_command(it, arrayOf("seek", "100", "absolute-percent")) } }

    override fun timeline(): Timeline {
        val dur = prop("duration")?.toDoubleOrNull()
        return Timeline(positionMs(), ((dur ?: 0.0) * 1000).toLong(), seekable = prop("seekable") == "yes", live = dur == null)
    }

    override fun setVolume(volume: Float) = set("volume", (volume * 100).toInt().toString())

    /** Must run before the window that owns the HWND is destroyed. */
    override fun release() {
        val c = ctx ?: return
        ctx = null
        poller.interrupt()
        lib.mpv_terminate_destroy(c)
    }
}

package com.fitztv.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import com.fitztv.data.AppSettings

/** An engine that draws into an Android View (ExoEngine, VlcEngine). */
interface AndroidEngine : PlaybackEngine {
    val view: View

    override fun sampleBlack(result: (Boolean) -> Unit) {
        val surface = findSurface(view)?.takeIf { it.holder.surface.isValid } ?: return result(false)
        val bitmap = Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(surface, bitmap, { status ->
                val pixels = IntArray(32 * 18).also { bitmap.getPixels(it, 0, 32, 0, 0, 32, 18) }
                result(status == PixelCopy.SUCCESS && pixels.all { Color.red(it) < 24 && Color.green(it) < 24 && Color.blue(it) < 24 })
                bitmap.recycle()
            }, Handler(Looper.getMainLooper()))
        }.onFailure { result(false) }
    }
}

private fun findSurface(v: View): SurfaceView? = v as? SurfaceView
    ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { findSurface(g.getChildAt(it)) } }

/** The View of the current engine; Android engines are always [AndroidEngine]. */
val PlaybackEngine.view: View get() = (this as AndroidEngine).view

class AndroidEngineHost(context: Context) : EngineHost {
    private val app = context.applicationContext
    private val ctx = context
    override fun createEngine(vlc: Boolean, settings: AppSettings, callback: EngineCallback, multiview: Boolean, tuning: StreamTuning): PlaybackEngine =
        if (vlc) VlcEngine(ctx, settings, callback) else ExoEngine(ctx, settings, callback, multiview, tuning)
    override val canWarm = true
    override fun acquireWifiBoost() = WifiBoost.acquire(app)
    override fun releaseWifiBoost() = WifiBoost.release()
}

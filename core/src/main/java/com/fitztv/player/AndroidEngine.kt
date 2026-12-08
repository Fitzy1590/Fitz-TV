package com.fitztv.player

import android.content.Context
import android.view.View
import com.fitztv.data.AppSettings

/** An engine that draws into an Android View (ExoEngine, VlcEngine). */
interface AndroidEngine : PlaybackEngine { val view: View }

/** The View of the current engine; Android engines are always [AndroidEngine]. */
val PlaybackEngine.view: View get() = (this as AndroidEngine).view

class AndroidEngineHost(context: Context) : EngineHost {
    private val app = context.applicationContext
    private val ctx = context
    override fun createEngine(vlc: Boolean, settings: AppSettings, callback: EngineCallback, multiview: Boolean, tuning: StreamTuning): PlaybackEngine =
        if (vlc) VlcEngine(ctx, settings, callback) else ExoEngine(ctx, settings, callback, multiview, tuning)
    override fun acquireWifiBoost() = WifiBoost.acquire(app)
    override fun releaseWifiBoost() = WifiBoost.release()
}

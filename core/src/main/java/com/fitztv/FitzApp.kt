package com.fitztv

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.Configuration
import com.fitztv.data.Repository
import com.fitztv.data.SettingsStore
import com.fitztv.work.RefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Shared application base; the TV and phone apps each supply their own player screen. */
abstract class FitzApp : Application(), Configuration.Provider {
    /** Activity that plays [com.fitztv.player.PlaybackQueue]. */
    abstract val playerActivity: Class<out android.app.Activity>
    /** Which APK in a GitHub release is this app ("TV" or "Mobile"). */
    abstract val updateAsset: String
    lateinit var updates: com.fitztv.update.Updater
        private set
    lateinit var alerts: com.fitztv.alerts.Alerts
        private set
    /** Background stream-quality measuring (only while the app is open and idle). */
    lateinit var scout: com.fitztv.data.QualityScout
        private set

    lateinit var settings: SettingsStore
        private set
    lateinit var repo: Repository
        private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        instance = this
        val platform = AndroidPlatform(this)
        com.fitztv.player.PlaybackQueue.launcher = { host -> startScreen(host as Context, playerActivity) }
        com.fitztv.player.Multiview.opener = { host ->
            com.fitztv.player.Multiview.activity?.let { startScreen(host as Context, it) }
        }
        settings = SettingsStore(platform)
        repo = Repository(platform, settings)
        updates = com.fitztv.update.Updater(this, settings, updateAsset)
        com.fitztv.record.Recorder.init(this)
        alerts = com.fitztv.alerts.Alerts(this, repo, settings, scope)
        scout = com.fitztv.data.QualityScout(repo, settings)
        scope.launch { settings.state.collect { com.fitztv.data.Diagnostics.enabled = it.diagnostics } }
        scope.launch {
            repo.loadFromDisk()
            repo.refreshIfStale()
        }
        rememberMultiview()
        com.fitztv.player.Multiview.onWindowsChanged = { n -> com.fitztv.data.ConnectionGuard.windowsChanged(this, settings.value, n) }
        RefreshWorker.schedule(this)
    }

    /** Multiview layout, live-scores bar and last set of games survive app restarts (both apps). */
    private fun rememberMultiview() {
        val mv = com.fitztv.player.Multiview
        mv.bigLayout.value = settings.value.multiviewBig
        mv.ticker.value = settings.value.multiviewTicker
        scope.launch { mv.bigLayout.collect { b -> if (b != settings.value.multiviewBig) settings.update { it.copy(multiviewBig = b) } } }
        scope.launch { mv.ticker.collect { b -> if (b != settings.value.multiviewTicker) settings.update { it.copy(multiviewTicker = b) } } }
        scope.launch {
            mv.slots.collect { l ->
                val ids = l.mapNotNull { it.game?.id }
                if (ids.size >= 2 && ids != settings.value.multiviewGames) settings.update { it.copy(multiviewGames = ids) }
            }
        }
    }

    private fun startScreen(context: Context, screen: Class<*>) {
        context.startActivity(
            Intent(context, screen).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or (if (context is android.app.Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK))
        )
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(Log.ASSERT).build()

    companion object {
        lateinit var instance: FitzApp
            private set
    }
}

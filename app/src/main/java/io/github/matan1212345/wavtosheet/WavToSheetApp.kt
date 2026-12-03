package io.github.matan1212345.wavtosheet

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import io.github.matan1212345.wavtosheet.crash.CrashReporter
import io.github.matan1212345.wavtosheet.data.SettingsStore
import io.github.matan1212345.wavtosheet.data.SongRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The app's few long-lived objects; a plain container instead of a dependency-injection framework. */
class WavToSheetApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var settings: SettingsStore
        private set
    lateinit var songs: SongRepository
        private set

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        settings = SettingsStore(this)
        songs = SongRepository(this, appScope)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW)
                .apply { description = getString(R.string.channel_progress_description) },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, getString(R.string.channel_done), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = getString(R.string.channel_done_description) },
        )
    }

    companion object {
        const val CHANNEL_PROGRESS = "progress"
        const val CHANNEL_DONE = "done"
    }
}

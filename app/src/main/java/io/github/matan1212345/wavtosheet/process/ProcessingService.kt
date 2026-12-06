package io.github.matan1212345.wavtosheet.process

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.matan1212345.wavtosheet.BuildConfig
import io.github.matan1212345.wavtosheet.MainActivity
import io.github.matan1212345.wavtosheet.R
import io.github.matan1212345.wavtosheet.WavToSheetApp
import io.github.matan1212345.wavtosheet.core.Pipeline
import io.github.matan1212345.wavtosheet.core.Progress
import io.github.matan1212345.wavtosheet.core.Stage
import io.github.matan1212345.wavtosheet.core.audio.UnsupportedAudioException
import io.github.matan1212345.wavtosheet.core.separate.CancelledException
import io.github.matan1212345.wavtosheet.core.separate.DemucsSeparator
import io.github.matan1212345.wavtosheet.data.SongStatus
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Processes songs one at a time in a foreground service with a progress notification and a
 * partial wake lock, so it keeps going with the screen off (F-03).
 */
class ProcessingService : Service() {

    private val app get() = application as WavToSheetApp
    private val executor = Executors.newSingleThreadExecutor()
    private val pending = LinkedHashMap<String, Boolean>() // song id → re-analyze only; guarded by this
    private val cancelled = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var current: String? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotified = 0L
    private var lastLoggedStage: Stage? = null
    private var lastLoggedTenth = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                goForeground()
                val id = intent.getStringExtra(EXTRA_SONG)
                if (id != null) enqueue(id, intent.getBooleanExtra(EXTRA_REANALYZE, false)) else stopIfIdle()
            }
            ACTION_CANCEL -> {
                val id = intent.getStringExtra(EXTRA_SONG)
                if (id != null) cancel(id)
                stopIfIdle()
            }
            else -> stopIfIdle()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ limits these services to 6 hours a day and expects stopSelf() within seconds.
        current?.let { cancelled.add(it) }
        synchronized(this) { pending.keys.forEach { cancelled.add(it) } }
        stopSelf()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        releaseWakeLock()
        ProcessingState.set(null)
        super.onDestroy()
    }

    private fun goForeground() {
        val type = if (Build.VERSION.SDK_INT >= 35) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        val job = ProcessingState.job.value
        // Not ServiceCompat.startForeground: it masks the type to those known in Android 14, which
        // turns mediaProcessing (Android 15+) into "none", and Android then refuses to start.
        startForeground(NOTIFICATION_PROGRESS, progressNotification(job, job?.songId), type)
    }

    private fun enqueue(id: String, reanalyze: Boolean) {
        synchronized(this) {
            if (id == current || pending.containsKey(id)) return
            pending[id] = reanalyze
        }
        cancelled.remove(id)
        app.songs.update(id) { it.copy(status = SongStatus.QUEUED, error = null) }
        publish(null)
        executor.execute { process(id) }
    }

    private fun cancel(id: String) {
        cancelled.add(id)
        val wasPending = synchronized(this) { pending.containsKey(id) && current != id }
        if (wasPending) app.songs.update(id) { it.copy(status = SongStatus.CANCELLED) }
    }

    private fun process(id: String) {
        val reanalyze = synchronized(this) { pending[id] ?: false }
        if (cancelled.remove(id)) {
            synchronized(this) { pending.remove(id) }
            app.songs.update(id) { it.copy(status = SongStatus.CANCELLED) }
            stopIfIdle()
            return
        }
        current = id
        val repo = app.songs
        val info = repo.update(id) { it.copy(status = SongStatus.PROCESSING, error = null) }
        val work = File(cacheDir, "work-$id")
        acquireWakeLock()
        val t0 = SystemClock.elapsedRealtime()
        try {
            if (info == null) return
            val files = repo.files(id)
            val pipeline = Pipeline(files, work, BuildConfig.VERSION_NAME) { Log.i(TAG, it) }
            val onProgress: (Progress) -> Unit = { p -> report(id, info.title, p, t0) }
            val isCancelled = { cancelled.contains(id) }
            val analysis = if (reanalyze && files.hasStems()) {
                pipeline.analyze(onProgress, isCancelled)
            } else {
                val source = AndroidDecoder.open(this, Uri.parse(info.sourceUri))
                val threads = if (app.settings.state.value.fastProcessing) 4 else 2
                pipeline.run(source, { DemucsSeparator.fromBuffer(AndroidDecoder.mapModel(this), threads) }, onProgress, isCancelled)
            }
            publish(Job(id, info.title, null, 1.0, 0, queuedCount()))
            val tn = SystemClock.elapsedRealtime()
            repo.writeOutputs(id)
            val timings = LinkedHashMap(pipeline.timings())
            timings["notate"] = (SystemClock.elapsedRealtime() - tn) / 1000.0
            if (!app.settings.state.value.keepStems) repo.deleteStems(id)
            // A copy of a shared file is only needed until the instruments are separated.
            Uri.parse(info.sourceUri).takeIf { it.scheme == "file" }?.path?.let { File(it) }
                ?.takeIf { it.parentFile == files.dir }?.delete()
            repo.update(id) {
                it.copy(
                    status = SongStatus.READY, error = null, durationSec = analysis.durationSec,
                    timings = if (reanalyze) it.timings + timings else timings, appVersion = BuildConfig.VERSION_NAME,
                )
            }
            // The CI smoke test waits for this line.
            Log.i(TAG, "Song ready: $id, ${analysis.sections.size} sections in ${(SystemClock.elapsedRealtime() - t0) / 1000} s")
            notifyFinished(id, info.title, ok = true)
        } catch (e: CancelledException) {
            repo.update(id) { it.copy(status = SongStatus.CANCELLED) }
        } catch (e: Throwable) {
            Log.e(TAG, "Processing failed", e)
            repo.update(id) { it.copy(status = SongStatus.FAILED, error = errorCode(e)) }
            notifyFinished(id, info?.title ?: "", ok = false)
        } finally {
            work.deleteRecursively()
            cancelled.remove(id)
            synchronized(this) { pending.remove(id) }
            current = null
            releaseWakeLock()
            publish(null)
            stopIfIdle()
        }
    }

    private fun queuedCount(): Int = synchronized(this) { pending.keys.count { it != current } }

    private fun report(id: String, title: String, p: Progress, t0: Long) {
        val overall = p.overall
        val elapsed = (SystemClock.elapsedRealtime() - t0) / 1000.0
        val tenth = (overall * 10).toInt()
        if (p.stage != lastLoggedStage || tenth != lastLoggedTenth) {
            Log.i(TAG, "Progress: ${p.stage.name.lowercase()} ${(overall * 100).toInt()}% after ${elapsed.toInt()} s")
            lastLoggedStage = p.stage
            lastLoggedTenth = tenth
        }
        // The estimate starts once separation has run a little, when its pace is known.
        val left = if (p.stage == Stage.SEPARATE && p.fraction > 0.05 || p.stage == Stage.ANALYZE) {
            (elapsed * (1 - overall) / overall).toLong()
        } else null
        publish(Job(id, title, p.stage, overall, left, queuedCount()))
    }

    private fun publish(job: Job?) {
        val shown = job ?: current?.let { id -> ProcessingState.job.value?.takeIf { it.songId == id } }
        ProcessingState.set(shown)
        val now = SystemClock.elapsedRealtime()
        if (job != null && now - lastNotified < 1000) return
        lastNotified = now
        if (current != null || synchronized(this) { pending.isNotEmpty() }) {
            NotificationManagerCompat.from(this).let { nm ->
                if (nm.areNotificationsEnabled()) {
                    runCatching { nm.notify(NOTIFICATION_PROGRESS, progressNotification(shown, shown?.songId)) }
                }
            }
        }
    }

    private fun progressNotification(job: Job?, songId: String?): Notification {
        val b = NotificationCompat.Builder(this, WavToSheetApp.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(songId))
        if (job == null) {
            b.setContentTitle(getString(R.string.processing_preparing)).setProgress(0, 0, true)
        } else {
            val pct = (job.overall * 100).toInt().coerceIn(0, 100)
            b.setContentTitle(job.title)
                .setContentText(statusLine(this, job))
                .setProgress(100, pct, false)
                .addAction(0, getString(R.string.action_cancel), cancelIntent(job.songId))
        }
        return b.build()
    }

    private fun notifyFinished(id: String, title: String, ok: Boolean) {
        val nm = NotificationManagerCompat.from(this)
        if (!nm.areNotificationsEnabled()) return
        val n = NotificationCompat.Builder(this, WavToSheetApp.CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(getString(if (ok) R.string.done_title else R.string.failed_title, title))
            .setContentText(getString(if (ok) R.string.done_text else R.string.failed_text))
            .setAutoCancel(true)
            .setContentIntent(openApp(id))
            .build()
        runCatching { nm.notify(id.hashCode(), n) }
    }

    private fun openApp(songId: String?): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (songId != null) intent.putExtra(MainActivity.EXTRA_OPEN_SONG, songId)
        return PendingIntent.getActivity(this, songId?.hashCode() ?: 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun cancelIntent(songId: String): PendingIntent {
        val intent = Intent(this, ProcessingService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_SONG, songId)
        return PendingIntent.getService(this, songId.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun stopIfIdle() {
        val idle = synchronized(this) { pending.isEmpty() } && current == null
        if (idle) {
            ProcessingState.set(null)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wavToSheet:processing").apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    companion object {
        private const val TAG = "wavToSheet"
        const val ACTION_START = "io.github.matan1212345.wavtosheet.action.START"
        const val ACTION_CANCEL = "io.github.matan1212345.wavtosheet.action.CANCEL"
        const val EXTRA_SONG = "song"
        const val EXTRA_REANALYZE = "reanalyze"
        private const val NOTIFICATION_PROGRESS = 1

        fun start(context: Context, songId: String, reanalyze: Boolean = false) {
            val intent = Intent(context, ProcessingService::class.java)
                .setAction(ACTION_START).putExtra(EXTRA_SONG, songId).putExtra(EXTRA_REANALYZE, reanalyze)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context, songId: String) {
            context.startService(Intent(context, ProcessingService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_SONG, songId))
        }

        /** "Separating instruments · 42% · about 9 min left" */
        fun statusLine(context: Context, job: Job): String {
            val stage = context.getString(stageLabel(job.stage, job.overall))
            val pct = context.getString(R.string.percent, (job.overall * 100).toInt().coerceIn(0, 100))
            val left = job.secondsLeft?.let { s ->
                if (s < 60) context.getString(R.string.less_than_a_minute_left)
                else context.resources.getQuantityString(R.plurals.minutes_left, ((s + 30) / 60).toInt(), ((s + 30) / 60).toInt())
            }
            return listOfNotNull(stage, pct, left).joinToString(" · ")
        }

        fun stageLabel(stage: Stage?, overall: Double): Int = when (stage) {
            Stage.DECODE -> R.string.stage_decode
            Stage.SEPARATE -> R.string.stage_separate
            Stage.ANALYZE -> R.string.stage_analyze
            null -> if (overall >= 1.0) R.string.stage_write else R.string.processing_preparing
        }

        /** A short code stored with the song; the UI turns it into words (never a raw exception). */
        fun errorCode(e: Throwable): String = when {
            e is OutOfMemoryError -> "memory"
            e is UnsupportedAudioException -> "unreadable"
            e is FileNotFoundException || e is SecurityException -> "missing"
            e is IOException && (e.message ?: "").contains("ENOSPC") -> "space"
            e is IOException -> "unreadable"
            e.javaClass.name.startsWith("ai.onnxruntime") -> "model"
            else -> "other"
        }
    }
}

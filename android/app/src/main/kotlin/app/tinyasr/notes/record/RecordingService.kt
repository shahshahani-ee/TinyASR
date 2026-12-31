package app.tinyasr.notes.record

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.tinyasr.notes.MainActivity
import app.tinyasr.notes.R
import app.tinyasr.notes.container
import app.tinyasr.notes.ui.accent
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/** Keeps a recording going with the screen off or another app in front, with its controls in a notification. */
class RecordingService : LifecycleService() {
    private var following: Job? = null
    private val wakeLock by lazy {
        getSystemService<PowerManager>()!!.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tinynotes:recording")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val recorder = container.recorder
        when (intent?.action) {
            START -> start(recorder)
            PAUSE -> recorder.pause()
            RESUME -> recorder.resume()
            STOP -> recorder.stop()
        }
        if (following == null) stopSelf() // a tap on a notification that outlived its recording
        return START_NOT_STICKY
    }

    private fun start(recorder: Recorder) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        ServiceCompat.startForeground(this, NOTIFICATION, notification(Phase.RECORDING, 0), type)
        val language = container.languages.state.value.selected
        if (following != null || language == null) return
        wakeLock.acquire(LONGEST_MS)
        recorder.start(language)
        following =
            lifecycleScope.launch {
                recorder.state
                    .map { it?.phase }
                    .distinctUntilChanged()
                    .dropWhile { it == null }
                    .takeWhile { it != null }
                    .collect { phase -> show(phase!!, recorder.state.value?.elapsedMs ?: 0) }
                finish()
            }
    }

    private fun show(phase: Phase, elapsedMs: Long) =
        getSystemService<NotificationManager>()!!.notify(NOTIFICATION, notification(phase, elapsedMs))

    private fun finish() {
        following = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    private fun notification(phase: Phase, elapsedMs: Long): Notification {
        getSystemService<NotificationManager>()!!.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.recording_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val title =
            when (phase) {
                Phase.RECORDING -> R.string.recording
                Phase.PAUSED -> R.string.recording_paused
                Phase.FINISHING -> R.string.recording_finishing
            }
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val builder =
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setColor(accent)
                .setContentTitle(getString(title))
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
        if (phase == Phase.RECORDING) {
            builder.setUsesChronometer(true).setWhen(System.currentTimeMillis() - elapsedMs)
            builder.addAction(R.drawable.ic_pause, getString(R.string.pause), action(PAUSE))
        }
        if (phase == Phase.PAUSED) builder.setShowWhen(false).addAction(R.drawable.ic_mic, getString(R.string.resume), action(RESUME))
        if (phase != Phase.FINISHING) builder.addAction(R.drawable.ic_stop, getString(R.string.stop_and_save), action(STOP))
        return builder.build()
    }

    private fun action(name: String): PendingIntent =
        PendingIntent.getService(this, name.hashCode(), Intent(this, RecordingService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)

    companion object {
        private const val START = "start"
        private const val PAUSE = "pause"
        private const val RESUME = "resume"
        private const val STOP = "stop"
        private const val CHANNEL = "recording"
        private const val NOTIFICATION = 1

        /** A forgotten recording must not keep the phone awake for ever. */
        private const val LONGEST_MS = 12 * 60 * 60 * 1000L

        /** Starts recording in the selected language. The app must be visible and allowed to use the microphone. */
        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java).setAction(START))
    }
}

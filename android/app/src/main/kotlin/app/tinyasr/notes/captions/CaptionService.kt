package app.tinyasr.notes.captions

import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.tinyasr.notes.MainActivity
import app.tinyasr.notes.R
import app.tinyasr.notes.TAG
import app.tinyasr.notes.audio.PhoneSound
import app.tinyasr.notes.audio.Tap
import app.tinyasr.notes.container
import app.tinyasr.notes.ui.accent
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Android asks for a service with a notification to hear what the phone plays, and to listen over other apps. */
class CaptionService : LifecycleService() {
    private var following: Job? = null
    private var window: CaptionWindow? = null
    private val live get() = container.liveCaptions

    /** Nobody reads while the screen is off or locked. */
    private val screen =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val locked = getSystemService<KeyguardManager>()?.isKeyguardLocked == true
                live.hold(Hold.SCREEN_OFF, intent.action == Intent.ACTION_SCREEN_OFF || (intent.action == Intent.ACTION_SCREEN_ON && locked))
            }
        }

    override fun onCreate() {
        super.onCreate()
        val changes = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screen, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val answer = intent?.takeIf { it.action == LISTEN }?.let { IntentCompat.getParcelableExtra(it, ANSWER, Intent::class.java) }
        when {
            intent?.action == STOP -> live.stop()
            !comeForward(phone = answer != null || live.access.value != null) -> live.close()
            answer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> allow(answer)
        }
        if (following == null) following = lifecycleScope.launch { follow() }
        return START_NOT_STICKY
    }

    /** Whether Android lets it run: only for what is allowed and while the app is in front. */
    private fun comeForward(phone: Boolean): Boolean {
        val microphone = live.settings.source.value.microphone
        var type = 0
        if (phone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (microphone && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        // the leave to hear the phone may just have ended, but Android insists on some type before the service may stop
        if (type == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION, notification(), type)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "captions can't go on in the background", e)
            false
        } catch (e: IllegalStateException) { // ForegroundServiceStartNotAllowedException
            Log.w(TAG, "captions can't go on in the background", e)
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun allow(answer: Intent) {
        val projection =
            try {
                getSystemService<MediaProjectionManager>()!!.getMediaProjection(Activity.RESULT_OK, answer)
            } catch (e: SecurityException) { // the answer was used before
                Log.w(TAG, "phone sound not allowed", e)
                null
            }
        if (projection != null) live.allow(Access(projection))
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private inner class Access(private val projection: MediaProjection) : PhoneAccess {
        private val callback =
            object : MediaProjection.Callback() {
                override fun onStop() = live.denied(this@Access)
            }

        init {
            projection.registerCallback(callback, Handler(Looper.getMainLooper()))
        }

        override fun open(): Tap = PhoneSound(projection)

        override fun end() {
            projection.unregisterCallback(callback)
            projection.stop()
        }
    }

    /** Goes on until nobody needs it any more. */
    private suspend fun follow() =
        combine(live.viewers, live.access) { viewers, access -> viewers.window to (viewers.window || access != null) }.collect { (floating, needed) ->
            if (floating && window == null) window = CaptionWindow.open(this, live, onOpen = ::openScreen)
            if (!floating) closeWindow()
            if (floating && window == null) live.close() // not allowed any more
            if (!needed) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }

    private fun openScreen() = startActivity(captions())

    private fun captions() = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.CAPTIONS, true)

    private fun closeWindow() {
        window?.close()
        window = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window?.fit()
    }

    override fun onDestroy() {
        closeWindow()
        unregisterReceiver(screen)
        live.hold(Hold.SCREEN_OFF, false)
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService<NotificationManager>()!!.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.captions), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, CaptionService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_captions)
            .setColor(accent)
            .setContentTitle(getString(R.string.captions))
            .setContentText(getString(R.string.captions_private))
            .setContentIntent(PendingIntent.getActivity(this, 1, captions(), PendingIntent.FLAG_IMMUTABLE))
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(R.drawable.ic_stop, getString(R.string.captions_stop), stop)
            .build()
    }

    companion object {
        private const val LISTEN = "listen"
        private const val FLOAT = "float"
        private const val STOP = "stop"
        private const val ANSWER = "answer"
        private const val CHANNEL = "captions"
        private const val NOTIFICATION = 2

        /** Android's question whether the sound of the phone may be heard. */
        @RequiresApi(Build.VERSION_CODES.Q)
        fun question(context: Context): Intent {
            val manager = context.getSystemService<MediaProjectionManager>()!!
            // the sound of a single app would be that of the wrong one after a switch
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            }
        }

        /** Hears the phone, after somebody said yes in [answer]; in the small window if it [floats]. */
        fun listen(context: Context, answer: Intent, floats: Boolean) {
            if (floats) context.container.liveCaptions.float()
            start(context, Intent(LISTEN).putExtra(ANSWER, answer))
        }

        /** Goes on in the small window. The app must be in front. */
        fun float(context: Context) {
            context.container.liveCaptions.float()
            start(context, Intent(FLOAT))
        }

        private fun start(context: Context, intent: Intent) = ContextCompat.startForegroundService(context, intent.setClass(context, CaptionService::class.java))
    }
}

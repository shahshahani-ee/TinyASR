package app.tinyasr.notes.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import androidx.core.content.getSystemService
import androidx.core.content.pm.PackageInfoCompat
import app.tinyasr.notes.MainActivity
import app.tinyasr.notes.R
import app.tinyasr.notes.TAG
import app.tinyasr.notes.container
import app.tinyasr.notes.ui.accent
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/** What new versions have to do with Android: the notification, looking once a day, and installing. */
class UpdateNews(private val context: Context) {
    private val notifications = context.getSystemService<NotificationManager>()!!

    val installed: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    /** Only versions with the key of the releases can be replaced by one of them. One that was built elsewhere has another. */
    val replaceable: Boolean by lazy {
        val key = RELEASE_KEY.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        PackageInfoCompat.hasSignatures(context.packageManager, context.packageName, mapOf(key to PackageManager.CERT_INPUT_SHA256), false)
    }

    /** False if notifications are off, so that it is told about when they are on. */
    fun announce(release: Release): Boolean {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.updates), NotificationManager.IMPORTANCE_DEFAULT),
        )
        if (!notifications.areNotificationsEnabled() || notifications.getNotificationChannel(CHANNEL).importance == NotificationManager.IMPORTANCE_NONE) return false
        val open =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra(MainActivity.UPDATE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        notifications.notify(
            ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_update)
                .setColor(context.accent)
                .setContentTitle(context.getString(R.string.update_there, release.version))
                .setContentText(context.getString(R.string.update_tap))
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .build(),
        )
        return true
    }

    /** Looks once a day as long as that is wanted, and takes the notification back when it is out of date. */
    fun follow(updates: Updates, scope: CoroutineScope) {
        scope.launch { updates.wanted.collect(::schedule) }
        scope.launch { updates.state.distinctUntilChangedBy { it?.release }.collect { if (it == null) notifications.cancel(ID) } }
    }

    private fun schedule(wanted: Boolean) {
        val jobs = context.getSystemService<JobScheduler>()!!
        if (!wanted) return jobs.cancel(ID)
        // setting it anew would start the day anew
        if (jobs.getPendingJob(ID) != null) return
        jobs.schedule(
            JobInfo.Builder(ID, ComponentName(context, UpdateJob::class.java))
                .setPeriodic(DAY_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build(),
        )
    }

    /** Leads to Android's own question whether to install [file]. */
    fun installer(file: File): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.files", file), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    companion object {
        private const val CHANNEL = "updates"
        private const val ID = 0x5550
        private const val DAY_MS = 24 * 60 * 60 * 1000L

        /** SHA-256 of the certificate, as in .github/workflows/android.yml. */
        private const val RELEASE_KEY = "a1f09572d369f6aaa3c637f7ff246d9f5e17a8c78daec624cbf997016f07f84d"

        fun page(release: Release) = "https://github.com/shahshahani-ee/TinyASR/releases/tag/notes-v${release.version}"
    }
}

/** Once a day, also when the app is not open. */
class UpdateJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val container = container
        work =
            container.scope.launch {
                container.updates.check()
                Log.d(TAG, "looked for a new version")
                jobFinished(params, false)
            }
        return true
    }

    /** Tomorrow is soon enough. */
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }
}

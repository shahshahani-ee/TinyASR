package app.tinyasr.notes.todo

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import app.tinyasr.notes.MainActivity
import app.tinyasr.notes.R
import app.tinyasr.notes.container
import app.tinyasr.notes.ui.accent
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Shows reminders when they are due. One alarm is set, for the next of them; each change to the to-dos sets it anew. */
class Reminders(private val context: Context, private val todos: TodoDao) {
    private val notifications = context.getSystemService<NotificationManager>()!!
    private val alarms = context.getSystemService<AlarmManager>()!!
    private val turn = Mutex()

    /** Whether reminders can be seen: notifications, and those of this kind, are allowed. */
    val visible: Boolean
        get() {
            createChannel()
            return notifications.areNotificationsEnabled() && notifications.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE
        }

    suspend fun follow() = todos.watchOpen().collect { update() }

    /** Shows what is due, also what was missed while the phone was off, and sets the alarm for what comes next. */
    suspend fun update() =
        turn.withLock {
            val open = todos.open()
            val now = System.currentTimeMillis()
            val (due, later) = open.filter { !it.rung }.partition { it.remindAt!! <= now }
            // what can't be shown stays due until it can
            if (visible) for (todo in due) {
                show(todo)
                todos.setRung(todo.id, todo.remindAt!!)
            }
            // done, removed, put off or deleted since they were shown
            val shown = open.filter { it.rung }.map { it.id.toInt() } + due.map { it.id.toInt() }
            notifications.activeNotifications.filter { it.tag == TAG && it.id !in shown }.forEach { notifications.cancel(TAG, it.id) }
            setAlarm(later.firstOrNull()?.remindAt)
        }

    private fun setAlarm(at: Long?) {
        val ring = broadcast(RING, 0)
        when {
            at == null -> alarms.cancel(ring)
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms() -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring)
        }
    }

    private fun createChannel() =
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.reminders), NotificationManager.IMPORTANCE_HIGH),
        )

    private fun show(todo: Todo) {
        createChannel()
        val open =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra(MainActivity.NOTE, todo.noteId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val notification: Notification =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_reminder)
                .setColor(context.accent)
                .setContentTitle(todo.text)
                .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(todo.text))
                .setWhen(todo.remindAt!!)
                .setShowWhen(true)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                // somebody else may be looking at the locked phone
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, todo.id.toInt(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .addAction(0, context.getString(R.string.reminder_done), broadcast(DONE, todo.id))
                .addAction(0, context.getString(R.string.reminder_later), broadcast(LATER, todo.id))
                .build()
        notifications.notify(TAG, todo.id.toInt(), notification)
    }

    private fun broadcast(action: String, id: Long): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            id.toInt(),
            Intent(context, ReminderReceiver::class.java).setAction(action).putExtra(ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** What a button in a notification, the alarm or the start of the phone asks for. */
    suspend fun receive(intent: Intent) {
        val id = intent.getLongExtra(ID, 0)
        when (intent.action) {
            DONE -> todos.setDone(id, true)
            LATER -> todos.setTime(id, System.currentTimeMillis() + LATER_MS)
        }
        update()
    }

    companion object {
        private const val RING = "ring"
        private const val DONE = "done"
        private const val LATER = "later"
        private const val ID = "id"
        private const val TAG = "todo"
        private const val CHANNEL = "reminders"
        private const val LATER_MS = 10 * 60 * 1000L

        fun settings(context: Context): Intent =
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
}

/** Alarms are gone after a restart or an update of the app, and wrong after the clock was changed. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = context.container
        val pending = goAsync()
        container.scope.launch {
            try {
                container.storing { container.reminders.receive(intent) }
            } finally {
                pending.finish()
            }
        }
    }
}

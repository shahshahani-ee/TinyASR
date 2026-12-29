package app.tinyasr.notes.ui

import android.text.BidiFormatter
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.tinyasr.notes.R
import app.tinyasr.notes.todo.Todo
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

class TodoActions(val onDone: (Todo, Boolean) -> Unit, val onRemove: (List<Todo>) -> Unit, val onTime: (Todo, Long) -> Unit, val onAllow: () -> Unit)

/** What was found to do in a note: its reminders, then its lists. [visible]: whether reminders can be shown. */
@Composable
fun Todos(todos: List<Todo>, visible: Boolean, actions: TodoActions, modifier: Modifier = Modifier) {
    val (reminders, items) = todos.partition { it.list == null }
    Column(modifier) {
        if (reminders.isNotEmpty()) {
            Group(stringResource(R.string.reminders), onRemove = null) {
                reminders.forEach { InDirectionOf(it.text) { Reminder(it, actions) } }
                if (!visible && reminders.any { !it.done }) {
                    Text(
                        stringResource(R.string.reminders_hidden),
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(actions.onAllow, Modifier.padding(start = 4.dp)) { Text(stringResource(R.string.reminders_allow)) }
                }
            }
        }
        for ((name, ofList) in items.groupBy { it.list!! }) {
            Group(name, onRemove = { actions.onRemove(ofList) }) {
                ofList.forEach { item -> InDirectionOf(item.text) { Check(item, { actions.onDone(item, it) }, Modifier.fillMaxWidth()) } }
            }
        }
    }
}

@Composable
private fun Group(title: String, onRemove: (() -> Unit)?, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(bottom = 16.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = ON_PAGE)) {
        Column(Modifier.padding(bottom = 8.dp)) {
            InDirectionOf(title) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        Modifier.weight(1f).semantics { heading() },
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge.copy(textDirection = TextDirection.Content),
                    )
                    if (onRemove != null) Remove(stringResource(R.string.remove_list), onRemove)
                }
            }
            content()
        }
    }
}

@Composable
private fun Remove(description: String, onClick: () -> Unit) =
    IconButton(onClick) { Icon(Icons.Default.Clear, description, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
private fun Check(todo: Todo, onDone: (Boolean) -> Unit, modifier: Modifier) {
    Row(
        modifier.toggleable(todo.done, role = Role.Checkbox, onValueChange = onDone).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(todo.done, null)
        Text(
            todo.text,
            Modifier.weight(1f).padding(start = 12.dp),
            color = if (todo.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            textDecoration = if (todo.done) TextDecoration.LineThrough else null,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

/** A row begins on the side where its [text] does, whatever the language of the phone. */
@Composable
private fun InDirectionOf(text: String, content: @Composable () -> Unit) {
    val direction = if (BidiFormatter.getInstance().isRtl(text)) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides direction, content = content)
}

@Composable
private fun Reminder(todo: Todo, actions: TodoActions) {
    var choosing by rememberSaveable(todo.id) { mutableStateOf(false) }
    val at = todo.remindAt
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Check(todo, { actions.onDone(todo, it) }, Modifier.weight(1f))
        Remove(stringResource(R.string.remove_reminder), { actions.onRemove(listOf(todo)) })
    }
    if (!todo.done) {
        // under the text, past the checkbox
        TextButton({ choosing = true }, Modifier.fillMaxWidth().wrapContentWidth(Alignment.Start).padding(start = 40.dp)) {
            Icon(painterResource(R.drawable.ic_reminder), null, Modifier.size(18.dp))
            Text(
                when {
                    at == null -> stringResource(R.string.reminder_set_time)
                    at <= System.currentTimeMillis() -> stringResource(R.string.reminder_passed, moment(at))
                    else -> moment(at)
                },
                Modifier.padding(start = 8.dp),
            )
        }
    }
    if (choosing) {
        CompositionLocalProvider(LocalLayoutDirection provides phoneDirection()) {
            ChooseTime(at, { choosing = false }) {
                choosing = false
                actions.onTime(todo, it)
            }
        }
    }
}

@Composable
private fun phoneDirection() = if (LocalConfiguration.current.layoutDirection == View.LAYOUT_DIRECTION_RTL) LayoutDirection.Rtl else LayoutDirection.Ltr

/** "Tomorrow, 5:00 PM" */
@Composable
fun moment(at: Long): String {
    val context = LocalContext.current
    return stringResource(R.string.day_and_time, dayName(context, day(at)), time(context, at))
}

/** First the day, then the time; only what is still to come can be chosen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChooseTime(at: Long?, onDismiss: () -> Unit, onChosen: (Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val now = remember { System.currentTimeMillis() }
    val start =
        remember {
            val nextHour = Instant.ofEpochMilli(now).atZone(zone).truncatedTo(ChronoUnit.HOURS).plusHours(1)
            at?.takeIf { it > now }?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: nextHour
        }
    // the calendar counts in days of UTC
    val date = rememberDatePickerState(initialSelectedDateMillis = start.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    val time = rememberTimePickerState(start.hour, start.minute, android.text.format.DateFormat.is24HourFormat(LocalContext.current))
    var chosenDay by rememberSaveable { mutableStateOf<Long?>(null) }
    val day = chosenDay

    val cancel = @Composable { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } }
    if (day == null) {
        val picked = date.selectedDateMillis?.let { it / DAY_MS }
        DatePickerDialog(
            onDismiss,
            confirmButton = {
                TextButton({ chosenDay = picked }, enabled = picked != null && picked >= LocalDate.now().toEpochDay()) { Text(stringResource(R.string.next)) }
            },
            dismissButton = cancel,
        ) { DatePicker(date) }
    } else {
        val chosen = LocalDate.ofEpochDay(day).atTime(LocalTime.of(time.hour, time.minute)).atZone(zone).toInstant().toEpochMilli()
        TimePickerDialog(
            onDismiss,
            confirmButton = {
                TextButton({ onChosen(chosen) }, enabled = chosen > now) { Text(stringResource(R.string.done)) }
            },
            title = { Text(stringResource(R.string.reminder_time), Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.labelLarge) },
            dismissButton = cancel,
        ) { TimePicker(time) }
    }
}

private const val DAY_MS = 24 * 60 * 60 * 1000L

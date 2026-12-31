package app.tinyasr.notes.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.tinyasr.notes.R
import app.tinyasr.notes.language.DownloadProblem
import app.tinyasr.notes.update.Step
import app.tinyasr.notes.update.Update

private val DownloadProblem.updateText
    get() =
        when (this) {
            DownloadProblem.NETWORK -> R.string.update_network
            DownloadProblem.DAMAGED -> R.string.update_damaged
            DownloadProblem.NO_SPACE -> R.string.update_no_space
            DownloadProblem.STORAGE -> R.string.update_storage
        }

/** What a new version is about, and the way to it. A copy that is not [replaceable] by it, or is [busy], only gets to know why. */
@Composable
fun UpdateDialog(update: Update, installed: String, replaceable: Boolean, busy: Boolean, onUpdate: () -> Unit, onCancel: () -> Unit, onNews: () -> Unit, onClose: () -> Unit) {
    val step = update.step
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.update_there, update.release.version)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                when {
                    !replaceable -> Text(stringResource(R.string.update_other_key))
                    step is Step.Downloading -> {
                        Text(stringResource(R.string.update_downloading, percent(step.share)))
                        LinearProgressIndicator({ step.share }, Modifier.fillMaxWidth())
                    }
                    busy -> Text(stringResource(R.string.update_busy))
                    step is Step.Ready -> Text(stringResource(R.string.update_ready))
                    step is Step.Failed -> Text(stringResource(step.problem.updateText), color = MaterialTheme.colorScheme.error)
                    else -> Text(stringResource(R.string.update_text, installed, megabytes(update.release.bytes)))
                }
                if (step !is Step.Downloading) TextButton(onNews) { Text(stringResource(R.string.update_news)) }
            }
        },
        confirmButton = {
            when {
                replaceable && step is Step.Downloading -> TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
                !replaceable || busy -> TextButton(onClose) { Text(stringResource(R.string.ok)) }
                else -> TextButton(onUpdate) { Text(stringResource(if (step is Step.Failed) R.string.try_again else R.string.update)) }
            }
        },
        dismissButton = { if (replaceable && !busy && step !is Step.Downloading) TextButton(onClose) { Text(stringResource(R.string.not_now)) } },
    )
}

/** Above the notes, for whoever doesn't get notifications. */
@Composable
fun UpdateRow(update: Update, onOpen: () -> Unit, modifier: Modifier = Modifier) =
    Row(
        modifier.fillMaxWidth().glass(PaneShape).clickable(role = Role.Button, onClick = onOpen).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_update), null, Modifier.padding(end = 12.dp), MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.update_there, update.release.version), style = MaterialTheme.typography.bodyLarge)
    }

@Composable
fun UpdatesSwitch(wanted: Boolean, onWant: (Boolean) -> Unit) =
    Row(
        Modifier.fillMaxWidth().toggleable(wanted, role = Role.Switch, onValueChange = onWant).heightIn(min = 64.dp).padding(horizontal = Gutter, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_update), null, Modifier.padding(end = 16.dp), MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(stringResource(R.string.updates), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.updates_about), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Switch(wanted, null)
    }

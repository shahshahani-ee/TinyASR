package app.tinyasr.notes.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.tinyasr.notes.R
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.record.Importing

/** Over whatever is shown when another app shares a sound: asks what is spoken in it, and shows how far reading it is. */
@Composable
fun SharedSounds(importing: Importing, choices: List<Language>, onChoose: (Language) -> Unit, onMore: () -> Unit, onCancel: () -> Unit) {
    val count = importing.sounds.size
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(pluralStringResource(if (importing is Importing.Asking) R.plurals.shared_language else R.plurals.shared_reading, count, count)) },
        text = {
            when (importing) {
                is Importing.Asking ->
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        for (language in choices) Choice(language.fullName) { onChoose(language) }
                        Choice(stringResource(R.string.other_language), onMore)
                    }
                is Importing.Running -> {
                    val share = importing.share
                    if (share == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ (importing.at + share) / count }, Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = { TextButton(onCancel) { Text(stringResource(R.string.cancel)) } },
        // a stray touch should not lose what was shared
        properties = DialogProperties(dismissOnClickOutside = false),
    )
}

@Composable
private fun Choice(text: String, onClick: () -> Unit) =
    Text(
        text,
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).wrapContentHeight(),
        MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.titleMedium,
    )

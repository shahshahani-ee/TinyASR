package app.tinyasr.notes.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyasr.notes.R
import app.tinyasr.notes.language.Download
import app.tinyasr.notes.language.DownloadProblem
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.language.Languages
import app.tinyasr.notes.language.LanguagesState
import app.tinyasr.notes.update.Updates

val DownloadProblem.explanation
    get() =
        when (this) {
            DownloadProblem.NETWORK -> R.string.download_network
            DownloadProblem.DAMAGED -> R.string.download_damaged
            DownloadProblem.NO_SPACE -> R.string.download_no_space
            DownloadProblem.STORAGE -> R.string.download_storage
        }

/** Chooses the language of new notes or of what [title] says, or ([again]) the one an existing note is written down in once more. */
@Composable
fun LanguagesScreen(
    languages: Languages,
    chosen: Language?,
    onChoose: (Language) -> Unit,
    onBack: () -> Unit,
    again: Boolean = false,
    title: Int = if (again) R.string.write_again_title else R.string.languages,
    onKeyboard: (() -> Unit)? = null,
    updates: Updates? = null,
) {
    val state by languages.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var removing by remember { mutableStateOf<Language?>(null) }
    val found = remember(query) { languages.catalog.languages.filter { it.matches(query) } }
    val (here, others) = found.partition(state::installed)

    Column(Modifier.fillMaxSize().imePadding()) {
        TopRow(onBack)
        Text(
            stringResource(title),
            Modifier.padding(horizontal = Gutter).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        if (again) {
            Text(
                stringResource(R.string.write_again_text),
                Modifier.padding(horizontal = Gutter, vertical = 4.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        SearchField(query, { query = it }, stringResource(R.string.search_languages), Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        Page(Modifier.weight(1f).navigationBarsPadding().padding(bottom = PaneMargin)) {
            LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                val row = @Composable { language: Language ->
                    LanguageRow(language, state, language == chosen, { onChoose(language) }, { languages.cancel(language) }, { removing = language })
                }
                if (onKeyboard != null && query.isBlank()) item(key = "keyboard") { KeyboardRow(onKeyboard) }
                if (updates != null && query.isBlank()) {
                    item(key = "updates") { UpdatesSwitch(updates.wanted.collectAsStateWithLifecycle().value, updates::want) }
                }
                group(R.string.on_this_phone, here, row)
                group(R.string.to_download, others, row)
                if (found.isEmpty()) item { Text(stringResource(R.string.no_language_found, query), Modifier.padding(Gutter)) }
            }
        }
    }
    removing?.let { language ->
        RemoveDialog(
            language,
            onRemove = {
                languages.remove(language)
                removing = null
            },
            onKeep = { removing = null },
        )
    }
}

/** The way to the voice keyboard, which has no icon of its own. */
@Composable
private fun KeyboardRow(onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 64.dp).padding(horizontal = Gutter, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_keyboard), null, Modifier.padding(end = 16.dp), MaterialTheme.colorScheme.primary)
        Column {
            Text(stringResource(R.string.keyboard_name), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.keyboard_short), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun LazyListScope.group(title: Int, languages: List<Language>, row: @Composable (Language) -> Unit) {
    if (languages.isEmpty()) return
    item(key = title) { GroupTitle(stringResource(title), Modifier.semantics { heading() }) }
    items(languages, key = { it.code }) { row(it) }
}

@Composable
private fun LanguageRow(
    language: Language,
    state: LanguagesState,
    chosen: Boolean,
    onChoose: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val download = state.download(language)
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(chosen, role = Role.RadioButton, onClick = onChoose)
            .heightIn(min = 64.dp)
            .padding(start = Gutter, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(language.fullName, style = MaterialTheme.typography.bodyLarge)
            when {
                download is Download.Failed -> Text(stringResource(download.problem.explanation), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                language.lang.native != language.name -> Text(language.lang.native, color = soft, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (chosen) Icon(Icons.Default.Check, null, Modifier.padding(horizontal = 8.dp), MaterialTheme.colorScheme.primary)
        when {
            download is Download.Running -> {
                Text(stringResource(R.string.percent, percent(download.share)), color = soft)
                IconButton(onCancel) { Icon(Icons.Default.Close, stringResource(R.string.cancel_download, language.name), tint = soft) }
            }
            state.installed(language) ->
                IconButton(onRemove) { Icon(Icons.Default.Delete, stringResource(R.string.remove_language, language.name), tint = soft) }
            else -> Box(Modifier.padding(end = 12.dp)) { Text(stringResource(R.string.size_mb, language.model.megabytes), color = soft) }
        }
    }
}

@Composable
private fun RemoveDialog(language: Language, onRemove: () -> Unit, onKeep: () -> Unit) {
    // languages of the same model come and go together
    val all = language.model.langs.map { Language(it, language.model).fullName }.distinct().joinToString(", ")
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.remove_question)) },
        text = { Text(stringResource(R.string.remove_text, all)) },
        confirmButton = { TextButton(onRemove) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onKeep) { Text(stringResource(R.string.cancel)) } },
    )
}

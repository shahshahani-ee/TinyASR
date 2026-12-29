package app.tinyasr.notes.ui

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyasr.notes.R
import app.tinyasr.notes.translate.Direction
import app.tinyasr.notes.translate.Translation
import app.tinyasr.notes.translate.TranslationLanguage

/**
 * Chooses what something in the language [from] is translated into. That downloads what is missing, as the sizes say.
 * With [onNone], it can also be left as it is. The language [from] is only there to be removed; [impossible]: it can't be
 * translated.
 */
@Composable
fun TranslationLanguagesScreen(
    translation: Translation,
    from: TranslationLanguage?,
    chosen: TranslationLanguage?,
    onChoose: (TranslationLanguage) -> Unit,
    onBack: () -> Unit,
    impossible: Boolean = false,
    onNone: (() -> Unit)? = null,
) {
    val state by translation.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var removing by remember { mutableStateOf<TranslationLanguage?>(null) }
    val found = remember(query, impossible) { translation.catalog.languages.filter { !impossible && it.matches(query) } }
    val (here, all) = found.partition(state::has)
    val others = all.filter { it.pack != from?.pack }

    Column(Modifier.fillMaxSize().imePadding()) {
        TopRow(onBack)
        Text(stringResource(R.string.translate_into), Modifier.padding(horizontal = Gutter).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        SearchField(query, { query = it }, stringResource(R.string.search_languages), Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        Page(Modifier.weight(1f).navigationBarsPadding().padding(bottom = PaneMargin)) {
            LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                val row = @Composable { language: TranslationLanguage ->
                    val missing = if (from == null || language.pack == from.pack) 0 else translation.missingBytes(Direction(from, language), state)
                    LanguageRow(language, language == chosen, missing, { onChoose(language) }.takeIf { language.pack != from?.pack }, if (state.has(language)) ({ removing = language }) else null)
                }
                if (onNone != null && query.isBlank()) item(key = "none") { Choice(stringResource(R.string.translate_none), null, chosen == null, onNone) {} }
                group(R.string.on_this_phone, here, row)
                group(R.string.to_download, others, row)
                if (impossible) item { Text(stringResource(R.string.translate_impossible), Modifier.padding(Gutter)) }
                else if (here.isEmpty() && others.isEmpty()) item { Text(stringResource(R.string.no_language_found, query), Modifier.padding(Gutter)) }
            }
        }
    }
    removing?.let { language ->
        RemoveDialog(
            language,
            onRemove = {
                translation.remove(language)
                removing = null
            },
            onKeep = { removing = null },
        )
    }
}

private fun LazyListScope.group(title: Int, languages: List<TranslationLanguage>, row: @Composable (TranslationLanguage) -> Unit) {
    if (languages.isEmpty()) return
    item(key = title) { GroupTitle(stringResource(title), Modifier.semantics { heading() }) }
    items(languages, key = { it.code }) { row(it) }
}

@Composable
private fun LanguageRow(language: TranslationLanguage, chosen: Boolean, missing: Long, onChoose: (() -> Unit)?, onRemove: (() -> Unit)?) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Choice(language.fullName, language.native.takeIf { it != language.name }, chosen, onChoose) {
        if (missing > 0) Text(stringResource(R.string.size_mb, megabytes(missing)), Modifier.padding(end = 12.dp), color = soft)
        if (onRemove != null) IconButton(onRemove) { Icon(Icons.Default.Delete, stringResource(R.string.remove_language, language.name), tint = soft) }
    }
}

@Composable
private fun Choice(title: String, below: String?, chosen: Boolean, onChoose: (() -> Unit)?, actions: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onChoose == null) Modifier else Modifier.selectable(chosen, role = Role.RadioButton, onClick = onChoose))
            .heightIn(min = 64.dp)
            .padding(start = Gutter, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (below != null) Text(below, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        if (chosen) Box(Modifier.padding(horizontal = 8.dp)) { Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary) }
        actions()
    }
}

@Composable
private fun RemoveDialog(language: TranslationLanguage, onRemove: () -> Unit, onKeep: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.remove_question)) },
        text = { Text(stringResource(R.string.translate_remove_text, language.name)) },
        confirmButton = { TextButton(onRemove) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onKeep) { Text(stringResource(R.string.cancel)) } },
    )
}

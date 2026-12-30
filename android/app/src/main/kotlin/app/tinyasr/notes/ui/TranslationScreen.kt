package app.tinyasr.notes.ui

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.tinyasr.notes.Container
import app.tinyasr.notes.R
import app.tinyasr.notes.TAG
import app.tinyasr.notes.engine.EngineException
import app.tinyasr.notes.language.Download
import app.tinyasr.notes.note.Note
import app.tinyasr.notes.note.Titles
import app.tinyasr.notes.translate.Direction
import app.tinyasr.notes.translate.Translation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest

/** What the screen of a translated note shows. */
sealed interface Translated {
    /** No language is chosen, or it is the one the note is in: [same] is its name. */
    data class Choose(val same: String?) : Translated

    /** The language of the note can't be translated. */
    data object Impossible : Translated

    /** Its files are not on this phone yet. */
    data class Missing(val direction: Direction) : Translated

    /** [text] grows until it is [complete]. */
    data class Text(val direction: Direction, val title: String?, val text: List<String>, val complete: Boolean = false) : Translated

    data object Failed : Translated
}

/** A note in another language. That is made anew each time, as it takes a moment only. */
class TranslationModel(id: Long, container: Container) : ViewModel() {
    val translation = container.translation
    private val code = container.translationTarget.code
    private val note = container.notes.watch(id).filterNotNull()

    val target = code.map(translation.catalog::language).stateIn(viewModelScope, SharingStarted.Eagerly, translation.catalog.language(code.value))

    @OptIn(ExperimentalCoroutinesApi::class)
    val shown =
        combine(note.map { Source(it) }.distinctUntilChanged(), target, translation.state.map { it.installed }.distinctUntilChanged()) { source, to, installed ->
            val from = translation.catalog.spoken(source.language)
            when {
                from == null -> source to Translated.Impossible
                to == null || to.pack == from.pack -> source to Translated.Choose(to?.name)
                else -> Direction(from, to).let { source to if (installed.containsAll(it.parts)) it else Translated.Missing(it) }
            }
        }
            // other languages may come and go meanwhile
            .distinctUntilChanged()
            .transformLatest { (source, what) ->
                when (what) {
                    is Direction -> translate(source, what)
                    is Translated -> emit(what)
                }
            // goes on when the phone is locked, instead of beginning again
            }.stateIn(viewModelScope, SharingStarted.Lazily, null)

    private data class Source(val title: String?, val text: String, val language: String) {
        constructor(note: Note) : this(note.title, note.text, note.language)
    }

    /** Paragraph by paragraph: a note can be hours long. */
    private suspend fun FlowCollector<Translated>.translate(source: Source, direction: Direction) =
        try {
            var done = Translated.Text(direction, source.title?.let { translation.translate(direction, it) }, emptyList())
            emit(done)
            for (paragraph in source.text.split('\n').filter { it.isNotBlank() }) {
                done = done.copy(text = done.text + translation.translate(direction, paragraph))
                emit(done)
            }
            emit(done.copy(complete = true))
        } catch (e: EngineException) {
            Log.e(TAG, "not translated from ${direction.from.code} to ${direction.to.code}", e)
            emit(Translated.Failed)
        }
}

@Composable
fun TranslationScreen(model: TranslationModel, onLanguages: () -> Unit, onBack: () -> Unit) {
    val latest by model.shown.collectAsStateWithLifecycle()
    val target by model.target.collectAsStateWithLifecycle()
    // a paragraph is finished before another language begins
    val shown = latest.takeUnless { it is Translated.Text && it.direction.to != target }
    val context = LocalContext.current
    KeepScreenOn((shown as? Translated.Text)?.complete == false)
    Column(Modifier.fillMaxSize()) {
        TopRow(onBack) {
            target?.let { to ->
                val description = stringResource(R.string.translated_into, to.fullName)
                TextButton(onLanguages, Modifier.semantics { contentDescription = description }) {
                    Text(to.name, maxLines = 1)
                    Icon(Icons.Default.KeyboardArrowDown, null)
                }
            }
            (shown as? Translated.Text)?.takeIf { it.complete }?.let { done ->
                IconButton({ context.shareText(done.title, done.text.joinToString("\n\n")) }) { Icon(Icons.Default.Share, stringResource(R.string.share_text)) }
            }
        }
        Page(Modifier.weight(1f).navigationBarsPadding().padding(bottom = PaneMargin)) {
            when (val now = shown) {
                null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(24.dp))
                is Translated.Text -> TranslatedText(now)
                is Translated.Missing -> Column(Modifier.padding(24.dp)) { TranslationDownload(model.translation, now.direction) }
                is Translated.Choose -> Message(if (now.same == null) stringResource(R.string.translate_choose) else stringResource(R.string.translate_same, now.same), onLanguages)
                Translated.Impossible -> Message(stringResource(R.string.translate_impossible))
                Translated.Failed -> Message(stringResource(R.string.translate_failed), onLanguages)
            }
        }
    }
}

@Composable
private fun TranslatedText(shown: Translated.Text) {
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Gutter, end = Gutter, top = Gutter, bottom = 24.dp)) {
            val title = shown.title ?: shown.text.firstOrNull()?.let(Titles::from)
            if (title != null) {
                item(key = "title") {
                    Text(title, Modifier.fillMaxWidth().padding(bottom = 20.dp), style = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Content))
                }
            }
            itemsIndexed(shown.text, key = { i, _ -> i }) { _, paragraph -> Text(paragraph, Modifier.fillMaxWidth().padding(bottom = 16.dp), style = Transcript) }
            if (!shown.complete) item(key = "more") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp)) }
        }
    }
}

@Composable
private fun Message(text: String, onLanguages: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(24.dp), Arrangement.spacedBy(12.dp)) {
        Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
        if (onLanguages != null) Button(onLanguages, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.choose_language)) }
    }
}

/** Gets what a translation still needs, and tells how that goes. */
@Composable
internal fun TranslationDownload(translation: Translation, direction: Direction, modifier: Modifier = Modifier) {
    val state by translation.state.collectAsStateWithLifecycle()
    val download = state.downloads[direction]
    val names = stringResource(R.string.translate_direction, direction.from.name, direction.to.name)
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        if (download is Download.Running) {
            LinearProgressIndicator({ download.share }, Modifier.fillMaxWidth(), trackColor = MaterialTheme.colorScheme.outlineVariant, drawStopIndicator = {})
            Text(stringResource(R.string.downloading_language, names, percent(download.share)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            TextButton({ translation.cancel(direction) }) { Text(stringResource(R.string.cancel)) }
        } else {
            val reason = (download as? Download.Failed)?.problem?.explanation ?: R.string.translate_needs
            Text(stringResource(reason), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            Button({ translation.download(direction) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.download_language, names, megabytes(translation.missingBytes(direction, state))), textAlign = TextAlign.Center)
            }
        }
    }
}

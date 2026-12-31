package app.tinyasr.notes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.tinyasr.notes.Container
import app.tinyasr.notes.R
import app.tinyasr.notes.language.Download
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.language.LanguagesState
import app.tinyasr.notes.note.NoteStatus
import app.tinyasr.notes.note.NoteSummary
import app.tinyasr.notes.note.Titles
import app.tinyasr.notes.record.Recording
import app.tinyasr.notes.record.Writing
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

class NotesModel(container: Container) : ViewModel() {
    val query = MutableStateFlow("")

    /** Null until they are read for the first time. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val notes = query.flatMapLatest(container.notes::find).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val writing = container.transcriber.state
    val recording = container.recorder.state
    val languages = container.languages
    val asking = container.askSettings.setup
    val update = container.updates.state
}

@Composable
fun NotesScreen(
    model: NotesModel,
    onOpen: (Long) -> Unit,
    onRecord: () -> Unit,
    onRecording: () -> Unit,
    onLanguages: () -> Unit,
    onAsk: (question: String) -> Unit,
    onCaptions: () -> Unit,
    onUpdate: () -> Unit,
    onSettings: () -> Unit,
) {
    val query by model.query.collectAsStateWithLifecycle()
    val notes by model.notes.collectAsStateWithLifecycle()
    val writing by model.writing.collectAsStateWithLifecycle()
    val languages by model.languages.state.collectAsStateWithLifecycle()
    val recording by model.recording.collectAsStateWithLifecycle()
    val asking by model.asking.collectAsStateWithLifecycle()
    val update by model.update.collectAsStateWithLifecycle()
    // no way to write anything down yet: the button leads to getting a language
    val onNew = if (languages.ready) onRecord else onLanguages
    val some = !notes.isNullOrEmpty()
    var searching by rememberSaveable { mutableStateOf(false) }
    // only when asked for, not when the screen comes back
    var focusing by remember { mutableStateOf(false) }
    val stopSearching = {
        searching = false
        model.query.value = ""
    }
    BackHandler(searching, stopSearching)

    Box(Modifier.fillMaxSize().imePadding()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = Gutter, end = 4.dp, top = 20.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // smaller where the buttons leave little space
                val style = MaterialTheme.typography.displaySmall
                Text(
                    stringResource(R.string.notes),
                    Modifier.weight(1f).semantics { heading() },
                    autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = style.fontSize),
                    maxLines = 1,
                    style = style,
                )
                if (some) {
                    IconButton({ onAsk("") }) { Icon(painterResource(R.drawable.ic_ask), stringResource(R.string.ask_title), tint = MaterialTheme.colorScheme.primary) }
                }
                languages.selected?.let { LanguageButton(it, onLanguages) }
                IconButton(onSettings) { Icon(Icons.Default.Settings, stringResource(R.string.settings), tint = MaterialTheme.colorScheme.primary) }
            }
            if (searching) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) {
                    if (focusing) focus.requestFocus()
                    focusing = false
                }
                SearchField(query, { model.query.value = it }, stringResource(R.string.search_notes), Modifier.padding(horizontal = PaneMargin).focusRequester(focus))
            }
            if (asking != null && query.isNotBlank()) {
                TextButton({ onAsk(query.trim()) }, Modifier.padding(horizontal = 12.dp)) {
                    Icon(painterResource(R.drawable.ic_ask), null, Modifier.size(20.dp))
                    Text(stringResource(R.string.ask_this, query.trim()), Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val first =
                @Composable {
                    update?.takeIf { query.isEmpty() }?.let { UpdateRow(it, onUpdate, Modifier.padding(horizontal = PaneMargin, vertical = 4.dp)) }
                    if (!languages.ready) {
                        Box(Modifier.padding(horizontal = PaneMargin, vertical = 12.dp).glass(PageShape).padding(horizontal = Gutter, vertical = 16.dp)) {
                            FirstLanguage(languages, onDownload = { model.languages.download(it) }, onLanguages)
                        }
                    }
                }
            val found = notes
            Box(Modifier.weight(1f).fillMaxWidth().behindGlass()) {
                when {
                    found == null -> Unit
                    found.isEmpty() -> Empty(query, first, Modifier.fillMaxSize())
                    else -> NoteList(found, query, writing, first, onOpen, Modifier.fillMaxSize())
                }
            }
        }
        val below = Modifier.align(Alignment.BottomCenter)
        val going = recording
        val search =
            @Composable {
                if (searching) {
                    IconButton(stopSearching) { Icon(Icons.Default.Close, stringResource(R.string.close_search)) }
                } else if (some) {
                    IconButton({
                        focusing = true
                        searching = true
                    }) { Icon(Icons.Default.Search, stringResource(R.string.search_notes)) }
                }
            }
        // two things can't listen at once
        if (going != null) {
            Bar(below) {
                search()
                RecordingGoesOn(going, onRecording, Modifier.weight(1f))
            }
        } else {
            Bar(below) {
                Box(Modifier.weight(1f), Alignment.Center) { search() }
                NewNoteButton(onNew)
                Box(Modifier.weight(1f), Alignment.Center) {
                    IconButton(onCaptions) { Icon(painterResource(R.drawable.ic_captions), stringResource(R.string.captions)) }
                }
            }
        }
    }
}

/** Floats over the notes, with what can be done; a tap beside its buttons must not reach the note below. */
@Composable
private fun Bar(modifier: Modifier, content: @Composable RowScope.() -> Unit) =
    Row(
        modifier.navigationBarsPadding().padding(PaneMargin).fillMaxWidth().height(BAR_HEIGHT).frosted(CircleShape).pointerInput(Unit) {}.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )

/** Adds a note, which means speaking it. */
@Composable
private fun NewNoteButton(onClick: () -> Unit) =
    FilledIconButton(onClick, Modifier.size(56.dp)) { Icon(Icons.Default.Add, stringResource(R.string.new_note), Modifier.size(28.dp)) }

private val BAR_HEIGHT = 72.dp

/** So that everything can be scrolled out from under the bar. */
@Composable
private fun belowBar() = PaddingValues(bottom = BAR_HEIGHT + PaneMargin * 2 + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())

@Composable
private fun Empty(query: String, first: @Composable () -> Unit, modifier: Modifier) {
    LazyColumn(modifier, contentPadding = belowBar(), verticalArrangement = Arrangement.Center) {
        item { first() }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                if (query.isEmpty()) Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Text(
                    if (query.isEmpty()) stringResource(R.string.empty_text) else stringResource(R.string.nothing_found, query),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun NoteList(notes: List<NoteSummary>, query: String, writing: Map<Long, Writing>, first: @Composable () -> Unit, onOpen: (Long) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val days = remember(notes) { notes.groupBy { day(it.createdAt) } }
    LazyColumn(modifier, contentPadding = belowBar(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "first") { first() }
        for ((day, ofDay) in days) {
            item(key = day.toString()) { GroupTitle(dayName(context, day), Modifier.animateItem().semantics { heading() }) }
            items(ofDay, key = { it.id }) { note -> NoteRow(note, query, writing[note.id], { onOpen(note.id) }, Modifier.animateItem()) }
        }
    }
}

@Composable
private fun NoteRow(note: NoteSummary, query: String, writing: Writing?, onOpen: () -> Unit, modifier: Modifier) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val ownTitle = remember(note.opening) { Titles.from(note.opening) }
    val title = note.title ?: ownTitle ?: stringResource(if (note.status == NoteStatus.DONE) R.string.untitled else R.string.recording)
    // without a chosen title the first sentence is the title, and is not repeated
    val excerpt =
        remember(note, query) {
            val rest = if (note.title == null && query.isEmpty() && ownTitle != null) Titles.rest(note.excerpt, ownTitle) else note.excerpt
            // from the middle of the text: begins with a whole word
            val whole = if (note.excerpt.startsWith(note.opening.take(50))) rest else "…" + rest.substringAfter(' ', rest)
            whole.replace('\n', ' ').trim()
        }
    Column(modifier.fillMaxWidth().padding(horizontal = PaneMargin).glass(PaneShape).clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            title,
            Modifier.fillMaxWidth(),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Content),
        )
        if (excerpt.isNotEmpty()) {
            Text(
                excerpt,
                Modifier.fillMaxWidth().padding(top = 2.dp),
                color = soft,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
            )
        }
        val status =
            when {
                writing is Writing.Running -> stringResource(R.string.writing, percent(writing.share))
                writing is Writing.Waiting -> stringResource(R.string.writing_waiting)
                note.status == NoteStatus.PENDING -> stringResource(R.string.not_written)
                else -> null
            }
        Text(
            listOfNotNull(time(LocalContext.current, note.createdAt), duration(note.durationMs), status).joinToString(" · "),
            Modifier.padding(top = 4.dp),
            color = soft,
            style = MaterialTheme.typography.labelMedium,
        )
        note.reminder?.let { at ->
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_reminder), stringResource(R.string.reminder), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text(moment(at), Modifier.padding(start = 6.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** The language new notes are spoken in. */
@Composable
private fun LanguageButton(language: Language, onClick: () -> Unit) {
    val description = stringResource(R.string.spoken_language, language.fullName)
    TextButton(onClick, Modifier.widthIn(max = 140.dp).semantics { contentDescription = description }) {
        Text(language.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Default.KeyboardArrowDown, null)
    }
}

@Composable
private fun RecordingGoesOn(recording: Recording, onOpen: () -> Unit, modifier: Modifier) {
    Button(
        onOpen,
        modifier.heightIn(min = 56.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
    ) {
        Icon(painterResource(R.drawable.ic_mic), null)
        Text(
            stringResource(R.string.back_to_recording) + " · " + duration(recording.elapsedMs),
            Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = EVEN_DIGITS),
        )
    }
}

/** Until the chosen language is there: getting it is the only thing to do. */
@Composable
internal fun FirstLanguage(state: LanguagesState, onDownload: (Language) -> Unit, onLanguages: () -> Unit, reason: Int = R.string.first_language) {
    val language = state.selected
    val download = language?.let(state::download)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        val problem = (download as? Download.Failed)?.problem
        Text(
            stringResource(problem?.explanation ?: reason),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        AnimatedContent(download is Download.Running, label = "download") { running ->
            if (running && language != null) {
                val share = (download as? Download.Running)?.share ?: 1f
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                    LinearProgressIndicator({ share }, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.outlineVariant, drawStopIndicator = {})
                    Text(stringResource(R.string.downloading_language, language.name, percent(share)), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Button(
                    { if (language == null) onLanguages() else onDownload(language) },
                    Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                ) {
                    Text(
                        if (language == null) stringResource(R.string.choose_language) else stringResource(R.string.download_language, language.name, language.model.megabytes),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
        if (language != null) {
            TextButton(onLanguages, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text(stringResource(R.string.other_language)) }
        }
    }
}

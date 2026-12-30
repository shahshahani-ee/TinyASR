package app.tinyasr.notes.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.getSystemService
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.tinyasr.notes.Container
import app.tinyasr.notes.R
import app.tinyasr.notes.TAG
import app.tinyasr.notes.engine.Placed
import app.tinyasr.notes.engine.Words
import app.tinyasr.notes.note.Note
import app.tinyasr.notes.note.NoteStatus
import app.tinyasr.notes.note.Titles
import app.tinyasr.notes.record.Writing
import app.tinyasr.notes.todo.Reminders
import app.tinyasr.notes.todo.Todo
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A note and its paragraphs, each word with its place in the paragraph. */
data class NoteContent(val note: Note, val paragraphs: List<List<Placed>>)

class NoteModel(private val id: Long, private val container: Container, at: Long? = null, context: Context = container.context) : ViewModel() {
    val content =
        container.notes
            .watch(id)
            .filterNotNull()
            .map { note -> NoteContent(note, Words.paragraphs(Words.decode(note.words)).map(Words::place)) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val todos = container.todos.watch(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val writing = container.transcriber.state.map { it[id] }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val recording = container.recorder.state
    val player = Player(context, { container.notes.audio(id) }, viewModelScope)
    val audio: File get() = container.notes.audio(id)

    /** Where to go in the recording as soon as it is shown; once. */
    var goTo by mutableStateOf(at)
        private set

    fun went() {
        goTo = null
    }

    fun languageName(code: String) = container.languages.catalog.language(code)?.name ?: code

    /** The text as it is being changed, or null; stored after a pause in typing and at the end. */
    var draft by mutableStateOf<String?>(null)
        private set
    private var unsavedText: String? = null
    private var unsavedTitle: String? = null
    private var saving: Job? = null

    /** The text has changed since its reminders and lists were looked for. */
    private var edited = false

    fun edit(text: String) {
        draft = text
        unsavedText = text
        edited = true
        saveSoon()
    }

    fun startEditing(text: String) {
        player.pause()
        draft = text
    }

    fun finishEditing() {
        close()
        draft = null
    }

    var title by mutableStateOf<String?>(null)
        private set

    fun rename(text: String) {
        title = text
        unsavedTitle = text
        saveSoon()
    }

    private fun saveSoon() {
        saving?.cancel()
        saving =
            viewModelScope.launch {
                delay(TYPING_PAUSE_MS)
                flush()
            }
    }

    /** Somebody stops changing the note, at least for now. */
    fun close() {
        flush()
        if (!edited) return
        edited = false
        store { container.notes.edited(id) }
    }

    /** Stores what is not stored yet, also when the screen is gone before that is done. */
    private fun flush() {
        val text = unsavedText
        val title = unsavedTitle
        unsavedText = null
        unsavedTitle = null
        if (text == null && title == null) return
        container.scope.launch {
            container.storing {
                if (text != null) container.notes.edit(id, text)
                if (title != null) container.notes.rename(id, title)
            }
        }
    }

    /** Looked at again whenever the screen comes back, because it is changed in the phone's settings. */
    var remindersVisible by mutableStateOf(true)
        private set

    fun checkReminders() {
        remindersVisible = container.reminders.visible
        store { container.reminders.update() }
    }

    fun setDone(todo: Todo, done: Boolean) = store { container.todos.setDone(todo.id, done) }

    fun remove(todos: List<Todo>, removed: Boolean = true) = store { container.todos.setRemoved(todos.map { it.id }, removed) }

    fun setTime(todo: Todo, at: Long) = store { container.todos.setTime(todo.id, at) }

    private fun store(work: suspend () -> Unit) {
        container.scope.launch { container.storing(work) }
    }

    fun writeDown() {
        val note = content.value?.note ?: return
        container.languages.catalog.language(note.language)?.let { container.transcriber.transcribe(id, it) }
    }

    override fun onCleared() {
        close()
        player.release()
    }

    private companion object {
        const val TYPING_PAUSE_MS = 800L
    }
}

@Composable
fun NoteScreen(model: NoteModel, onBack: () -> Unit, onTranslate: () -> Unit, onWriteAgain: () -> Unit, onDelete: () -> Unit, onRemoved: (undo: () -> Unit) -> Unit) {
    val content by model.content.collectAsStateWithLifecycle()
    val writing by model.writing.collectAsStateWithLifecycle()
    val playback by model.player.state.collectAsStateWithLifecycle()
    val recording by model.recording.collectAsStateWithLifecycle()
    val draft = model.draft
    val context = LocalContext.current
    BackHandler(draft != null, model::finishEditing)
    LifecycleStartEffect(model) {
        model.checkReminders()
        onStopOrDispose {
            model.close()
            model.player.pause()
        }
    }

    val shown = content ?: return Box(Modifier.fillMaxSize())
    val note = shown.note
    Column(Modifier.fillMaxSize().imePadding()) {
        TopRow(if (draft != null) model::finishEditing else onBack) {
            if (draft != null) {
                TextButton(model::finishEditing) {
                    Icon(Icons.Default.Check, null)
                    Text(stringResource(R.string.done), Modifier.padding(start = 8.dp))
                }
            } else {
                val written = note.text.isNotEmpty()
                val idle = writing !is Writing.Waiting && writing !is Writing.Running
                // text being written down would take the place of what is changed meanwhile
                if (written && idle) {
                    IconButton({ model.startEditing(note.text) }) { Icon(Icons.Default.Edit, stringResource(R.string.edit_text)) }
                }
                if (written) {
                    IconButton(onTranslate) { Icon(painterResource(R.drawable.ic_translate), stringResource(R.string.translate)) }
                    IconButton({ context.shareText(note.title, note.text) }) { Icon(Icons.Default.Share, stringResource(R.string.share_text)) }
                }
                NoteMenu(
                    onCopy = if (written) ({ context.copy(note.text) }) else null,
                    onShareAudio = { context.shareAudio(model.audio, note) },
                    onWriteAgain = onWriteAgain.takeIf { idle },
                    onDelete = onDelete,
                )
            }
        }
        if (draft != null) {
            Page(Modifier.weight(1f).navigationBarsPadding().padding(bottom = PaneMargin)) {
                BasicTextField(
                    value = draft,
                    onValueChange = model::edit,
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Gutter),
                    textStyle = Transcript.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            }
        } else {
            Page(Modifier.weight(1f)) { Transcript(shown, playback, writing, model, onRemoved, Modifier.fillMaxSize()) }
            Dock { PlayerControls(playback, note.durationMs, model.player, enabled = recording == null) }
        }
    }
}

@Composable
private fun Transcript(content: NoteContent, playback: Playback, writing: Writing?, model: NoteModel, onRemoved: (undo: () -> Unit) -> Unit, modifier: Modifier) {
    val todos by model.todos.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val actions =
        TodoActions(
            onDone = model::setDone,
            onRemove = {
                model.remove(it)
                onRemoved { model.remove(it, removed = false) }
            },
            onTime = model::setTime,
            onAllow = { context.startActivity(Reminders.settings(context)) },
        )
    val list = rememberLazyListState()
    // first the paragraph, which then brings the very word into view: at once, each would stop the other
    var there by remember { mutableStateOf(false) }
    LaunchedEffect(model) {
        val at = model.goTo ?: return@LaunchedEffect
        val paragraph = content.paragraphs.indexOfLast { it.first().word.start * 10L <= at }
        if (paragraph < 0) return@LaunchedEffect model.went()
        model.player.seek(at)
        list.scrollToItem(paragraph + if (todos.isEmpty()) 2 else 3)
        there = true
    }
    val now = if (playback.started) (playback.positionMs / 10).toInt() else null
    LazyColumn(modifier.fillMaxWidth(), list, contentPadding = PaddingValues(start = Gutter, end = Gutter, top = Gutter, bottom = 24.dp)) {
        item(key = "head") { Head(content.note, model) }
        item(key = "state") { State(content.note, writing, model::writeDown) }
        if (todos.isNotEmpty()) item(key = "todos") { Todos(todos, model.remindersVisible, actions) }
        // with keys, the place stays when reminders appear above
        itemsIndexed(content.paragraphs, key = { i, _ -> i }) { i, paragraph ->
            val goTo = model.goTo?.takeIf { at -> there && i == content.paragraphs.indexOfLast { it.first().word.start * 10L <= at } }
            Paragraph(paragraph, now, model.player::seek, goTo, model::went)
        }
    }
}

@Composable
private fun Head(note: Note, model: NoteModel) {
    val own = remember(note.text) { Titles.from(note.text) }
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Content)
    val title = model.title ?: note.title.orEmpty()
    BasicTextField(
        value = title,
        onValueChange = { model.rename(it.replace('\n', ' ')) },
        modifier = Modifier.fillMaxWidth(),
        textStyle = style.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorationBox = { field ->
            Box {
                if (title.isEmpty()) {
                    // the first sentence stands in for a title until there is one
                    Text(
                        own ?: stringResource(R.string.title),
                        Modifier.fillMaxWidth(),
                        color = if (own == null) colors.onSurfaceVariant else colors.onSurface,
                        style = style,
                    )
                }
                field()
            }
        },
    )
    val context = LocalContext.current
    Text(
        listOf(dayName(context, day(note.createdAt)), time(context, note.createdAt), model.languageName(note.language)).joinToString(" · "),
        Modifier.padding(top = 6.dp, bottom = 20.dp),
        color = colors.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** What is going on with the text, if it is not simply there. */
@Composable
private fun State(note: Note, writing: Writing?, onWriteDown: () -> Unit) {
    val text =
        when {
            writing is Writing.Running -> stringResource(R.string.writing, percent(writing.share))
            writing is Writing.Waiting -> stringResource(R.string.writing_waiting)
            writing is Writing.NoLanguage -> stringResource(R.string.writing_no_language)
            writing is Writing.Failed -> stringResource(R.string.writing_failed)
            note.status == NoteStatus.PENDING -> stringResource(R.string.not_written)
            note.text.isEmpty() -> stringResource(R.string.no_words)
            else -> return
        }
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        when {
            writing is Writing.Running -> LinearProgressIndicator({ writing.share }, Modifier.fillMaxWidth().padding(top = 12.dp))
            writing is Writing.Waiting -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            writing != null || note.status == NoteStatus.PENDING -> Button(onWriteDown, Modifier.padding(top = 12.dp)) { Text(stringResource(R.string.write_down)) }
        }
    }
}

/** Marks the word being played; a tap on a word goes there. What is said at [goTo] is brought into view. */
@Composable
private fun Paragraph(words: List<Placed>, now: Int?, onSeek: (Long) -> Unit, goTo: Long?, onWent: () -> Unit) {
    val density = LocalDensity.current
    val first = words.first().word.start
    val last = words.last().word.end
    // only the paragraph being played is drawn again and again
    val current = if (now != null && now in first..last) words.indexOfLast { it.word.start <= now } else -1
    val mark = SpanStyle(background = MaterialTheme.colorScheme.primaryContainer, color = MaterialTheme.colorScheme.onPrimaryContainer)
    val plain = remember(words) { Words.text(words.map { it.word }) }
    val text =
        remember(plain, current, mark) {
            buildAnnotatedString {
                append(plain)
                words.getOrNull(current)?.let { addStyle(mark, it.from, it.to) }
            }
        }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val seek by rememberUpdatedState(onSeek)
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(goTo, layout != null) {
        val shown = layout ?: return@LaunchedEffect
        val word = words.lastOrNull { it.word.start * 10L <= (goTo ?: return@LaunchedEffect) } ?: return@LaunchedEffect
        try {
            view.bringIntoView(shown.getBoundingBox(word.from).inflate(with(density) { AROUND.toPx() }))
        } finally {
            // also if somebody scrolled meanwhile: then that is where they want to be
            onWent()
        }
    }
    Text(
        text,
        Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .bringIntoViewRequester(view)
            .pointerInput(words) {
                detectTapGestures { at ->
                    val offset = layout?.getOffsetForPosition(at) ?: return@detectTapGestures
                    words.lastOrNull { it.from <= offset }?.let { seek(it.word.start * 10L) }
                }
            },
        onTextLayout = { layout = it },
        style = Transcript,
    )
}

/** How much is to be seen around the word that is gone to. */
private val AROUND = 96.dp

@Composable
private fun PlayerControls(playback: Playback, durationMs: Long, player: Player, enabled: Boolean) {
    if (playback.broken) return Text(stringResource(R.string.cannot_play), color = MaterialTheme.colorScheme.onSurfaceVariant)
    // while dragging, the position follows the finger and not the player
    var dragged by remember { mutableStateOf<Float?>(null) }
    val length = durationMs.coerceAtLeast(1).toFloat()
    val position = dragged ?: playback.positionMs.toFloat().coerceAtMost(length)
    val digits = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = EVEN_DIGITS)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(
            if (playback.playing) painterResource(R.drawable.ic_pause) else rememberVectorPainter(Icons.Default.PlayArrow),
            stringResource(if (playback.playing) R.string.pause else R.string.play),
            player::toggle,
            main = true,
            enabled = enabled,
        )
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            val description = stringResource(R.string.playback_position)
            Slider(
                value = position,
                onValueChange = { dragged = it },
                modifier = Modifier.semantics { contentDescription = description },
                enabled = enabled,
                onValueChangeFinished = {
                    dragged?.let { player.seek(it.toLong()) }
                    dragged = null
                },
                valueRange = 0f..length,
                colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.primary, activeTrackColor = MaterialTheme.colorScheme.primary, inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant),
            )
            Row {
                Text(duration(position.toLong()), color = MaterialTheme.colorScheme.onSurfaceVariant, style = digits)
                Spacer(Modifier.weight(1f))
                Text(duration(durationMs), color = MaterialTheme.colorScheme.onSurfaceVariant, style = digits)
            }
        }
        val speed = if (playback.speed % 1 == 0f) playback.speed.toInt().toString() else playback.speed.toString()
        val description = stringResource(R.string.playback_speed, speed)
        TextButton(
            player::nextSpeed,
            Modifier.padding(start = 8.dp).size(width = 56.dp, height = 48.dp).semantics { contentDescription = description },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            contentPadding = PaddingValues(0.dp),
        ) { Text("$speed×") }
    }
}

@Composable
private fun NoteMenu(onCopy: (() -> Unit)?, onShareAudio: () -> Unit, onWriteAgain: (() -> Unit)?, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }

    @Composable
    fun Item(text: Int, action: () -> Unit) =
        DropdownMenuItem({ Text(stringResource(text)) }, {
            open = false
            action()
        })
    Box {
        IconButton({ open = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
        DropdownMenu(open, { open = false }) {
            onCopy?.let { Item(R.string.copy_text, it) }
            Item(R.string.share_audio, onShareAudio)
            onWriteAgain?.let { Item(R.string.write_again, it) }
            Item(R.string.delete, onDelete)
        }
    }
}

private fun Context.copy(text: String) =
    getSystemService<ClipboardManager>()!!.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text))

internal fun Context.shareText(title: String?, text: String) =
    share(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, listOfNotNull(title, text).joinToString("\n\n")).apply {
            title?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
        },
    )

private fun Context.shareAudio(file: File, note: Note) {
    val title = (note.title ?: Titles.from(note.text) ?: getString(R.string.recording)).replace(Regex("""[\\/:*?"<>|\n…]"""), "").trim()
    val uri = FileProvider.getUriForFile(this, "$packageName.files", file, "$title.${file.extension}")
    share(Intent(Intent.ACTION_SEND).setType("audio/mp4").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

private fun Context.share(intent: Intent) =
    try {
        startActivity(Intent.createChooser(intent, null))
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "nothing to share with", e)
    }

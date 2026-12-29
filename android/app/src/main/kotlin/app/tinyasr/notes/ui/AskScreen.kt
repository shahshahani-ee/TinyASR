package app.tinyasr.notes.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.tinyasr.notes.Container
import app.tinyasr.notes.R
import app.tinyasr.notes.ask.AiException
import app.tinyasr.notes.ask.AiProblem
import app.tinyasr.notes.ask.Answered
import app.tinyasr.notes.ask.Asker
import app.tinyasr.notes.ask.Line
import app.tinyasr.notes.logged
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface Reply {
    data object Asking : Reply

    data class Here(val answer: Answered) : Reply

    data class Failed(val problem: AiProblem, val said: String?) : Reply
}

data class Exchange(val id: Int, val question: String, val reply: Reply)

/** Questions and answers are kept as long as the screen is, and stored nowhere. */
class AskModel(private val asker: Asker, question: String) : ViewModel() {
    constructor(container: Container, question: String) : this(container.asker, question)

    private val _exchanges = MutableStateFlow(emptyList<Exchange>())
    val exchanges: StateFlow<List<Exchange>> = _exchanges.asStateFlow()

    var question by mutableStateOf(question.take(LONGEST_QUESTION))
        private set
    private var asking: Job? = null
    private var nextId = 0

    fun write(text: String) {
        question = text.take(LONGEST_QUESTION)
    }

    fun ask() {
        val text = question.trim()
        if (text.isEmpty() || asking?.isActive == true) return
        question = ""
        send(Exchange(nextId++, text, Reply.Asking))
    }

    fun askAgain(exchange: Exchange) {
        if (asking?.isActive == true) return
        send(exchange.copy(id = nextId++, reply = Reply.Asking), instead = exchange)
    }

    private fun send(exchange: Exchange, instead: Exchange? = null) {
        val before = _exchanges.value.filter { it.id != instead?.id }
        val earlier = before.mapNotNull { (it.reply as? Reply.Here)?.answer }
        _exchanges.value = before + exchange
        asking =
            viewModelScope.launch {
                val reply =
                    try {
                        Reply.Here(asker.ask(exchange.question, earlier))
                    } catch (e: AiException) {
                        Reply.Failed(e.logged().problem, e.said)
                    }
                _exchanges.update { all -> all.map { if (it.id == exchange.id) it.copy(reply = reply) else it } }
            }
    }

    /** Takes the question back, to be changed. */
    fun stop() {
        asking?.cancel()
        val stopped = _exchanges.value.find { it.reply is Reply.Asking } ?: return
        _exchanges.update { it - stopped }
        if (question.isEmpty()) question = stopped.question
    }

    private companion object {
        const val LONGEST_QUESTION = 1_000
    }
}

@Composable
fun AskScreen(model: AskModel, onOpen: (Line) -> Unit, onSetup: () -> Unit, onBack: () -> Unit) {
    val exchanges by model.exchanges.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    // the newest question goes to the top, with room for its answer below
    var shown by rememberSaveable { mutableIntStateOf(-1) }
    var height by remember { mutableIntStateOf(0) }
    LaunchedEffect(exchanges.lastOrNull()?.id, height) {
        val newest = exchanges.lastOrNull() ?: return@LaunchedEffect
        // back from a note, it stays where it was; but while the keyboard closes, the top is not yet where it will be
        if (newest.id == shown && newest.reply !is Reply.Asking) return@LaunchedEffect
        shown = newest.id
        list.animateScrollToItem(exchanges.lastIndex)
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        TopRow(onBack) { IconButton(onSetup) { Icon(Icons.Default.Settings, stringResource(R.string.ask_settings)) } }
        if (exchanges.isEmpty()) {
            Page(Modifier.weight(1f)) { Examples(model::write, Modifier.fillMaxSize()) }
        } else {
            Page(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize().onSizeChanged { height = it.height }, list, contentPadding = PaddingValues(start = Gutter, end = Gutter, top = ABOVE, bottom = BELOW), verticalArrangement = Arrangement.spacedBy(32.dp)) {
                    items(exchanges, key = { it.id }) { exchange ->
                        val room = with(LocalDensity.current) { height.toDp() } - ABOVE - BELOW
                        ExchangeItem(exchange, model, onOpen, onSetup, if (exchange == exchanges.last()) Modifier.heightIn(min = room.coerceAtLeast(0.dp)) else Modifier)
                    }
                }
            }
        }
        Dock { QuestionField(model.question, model::write, model::ask, asking = exchanges.lastOrNull()?.reply is Reply.Asking) }
    }
}

private val ABOVE = 20.dp
private val BELOW = 24.dp

@Composable
private fun Examples(onChoose: (String) -> Unit, modifier: Modifier) {
    LazyColumn(modifier, contentPadding = PaddingValues(Gutter)) {
        item {
            Text(stringResource(R.string.ask_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall)
            Text(
                stringResource(R.string.ask_about),
                Modifier.padding(top = 8.dp, bottom = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        items(listOf(R.string.ask_example_promise, R.string.ask_example_week, R.string.ask_example_open)) { example ->
            val text = stringResource(example)
            Text(
                text,
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onChoose(text) }.padding(vertical = 14.dp),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

@Composable
private fun ExchangeItem(exchange: Exchange, model: AskModel, onOpen: (Line) -> Unit, onSetup: () -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text(exchange.question, Modifier.fillMaxWidth().padding(bottom = 12.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        when (val reply = exchange.reply) {
            Reply.Asking ->
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(stringResource(R.string.ask_asking), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                    TextButton(model::stop) { Text(stringResource(R.string.ask_stop)) }
                }
            is Reply.Here -> AnswerText(reply.answer, onOpen)
            is Reply.Failed -> {
                ProblemText(reply.problem, reply.said)
                Row(Modifier.padding(top = 4.dp)) {
                    TextButton({ model.askAgain(exchange) }) { Text(stringResource(R.string.ask_again)) }
                    TextButton(onSetup) { Text(stringResource(R.string.ask_settings)) }
                }
            }
        }
    }
}

@Composable
private fun AnswerText(answer: Answered, onOpen: (Line) -> Unit) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        for (part in answer.parts) {
            SelectionContainer {
                Text(part.text, Modifier.fillMaxWidth().padding(bottom = 8.dp), style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content))
            }
            part.sources.forEach { Source(it) { onOpen(it) } }
            Spacer(Modifier.size(8.dp))
        }
    }
    // what left the phone for this answer
    var open by rememberSaveable { mutableStateOf(false) }
    val sent = pluralStringResource(R.plurals.ask_sent, answer.read.size, answer.read.size, recipient(answer.provider, answer.address))
    Text(sent, Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(if (open) R.string.ask_hide_notes else R.string.ask_show_notes), role = Role.Button) { open = !open }.padding(vertical = 14.dp), color = soft, style = MaterialTheme.typography.labelMedium)
    if (open) {
        val context = LocalContext.current
        for (line in answer.read) {
            Text(
                listOf(line.title ?: line.text.take(LONGEST_NAME), dayName(context, day(line.createdAt))).joinToString(" · "),
                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                color = soft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
            )
        }
    }
}

private const val LONGEST_NAME = 60

/** What was really said, and where: a tap goes there. */
@Composable
private fun Source(line: Line, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    Surface(onOpen, Modifier.fillMaxWidth().padding(bottom = 8.dp), shape = MaterialTheme.shapes.large, color = colors.secondaryContainer.copy(alpha = ON_PAGE)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(line.text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Content))
            Text(
                listOfNotNull(line.title, dayName(context, day(line.createdAt)), duration(line.atMs)).joinToString(" · "),
                Modifier.padding(top = 4.dp),
                color = colors.primary,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun QuestionField(question: String, onChange: (String) -> Unit, onAsk: () -> Unit, asking: Boolean) {
    val keyboard = LocalSoftwareKeyboardController.current
    val send = {
        keyboard?.hide()
        onAsk()
    }
    val style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        BasicTextField(
            value = question,
            onValueChange = onChange,
            modifier = Modifier.weight(1f),
            maxLines = 5,
            textStyle = style.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            decorationBox = { field ->
                Box(Modifier.glass(PageShape).heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 16.dp), Alignment.CenterStart) {
                    if (question.isEmpty()) Text(stringResource(R.string.ask_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = style)
                    field()
                }
            },
        )
        RoundButton(
            rememberVectorPainter(Icons.AutoMirrored.Filled.Send),
            stringResource(R.string.ask_send),
            send,
            Modifier.padding(start = 12.dp),
            main = true,
            enabled = !asking && question.isNotBlank(),
        )
    }
}

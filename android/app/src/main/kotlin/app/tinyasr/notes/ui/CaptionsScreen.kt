package app.tinyasr.notes.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyasr.notes.Container
import app.tinyasr.notes.R
import app.tinyasr.notes.captions.CaptionLine
import app.tinyasr.notes.captions.CaptionText
import app.tinyasr.notes.captions.TextSize
import app.tinyasr.notes.keyboard.Dictating
import app.tinyasr.notes.keyboard.DictationProblem
import app.tinyasr.notes.language.Language
import kotlinx.coroutines.launch

/** What was said is gone with the screen. */
class CaptionsModel(val container: Container, saved: SavedStateHandle) : ViewModel() {
    // paused stays paused when Android ends the app and brings it back
    val captions = container.newCaptions(paused = saved.get<Bundle>(STATE)?.getBoolean(PAUSED) == true)
    val settings = container.captionSettings

    init {
        saved.setSavedStateProvider(STATE) { bundleOf(PAUSED to captions.paused) }
    }

    fun appear(language: Language) = captions.appear(container.languages.path(language), language)

    fun resume(language: Language) = captions.resume(container.languages.path(language), language)

    override fun onCleared() = captions.disappear()

    private companion object {
        const val STATE = "captions"
        const val PAUSED = "paused"
    }
}

/** The language people speak around the phone; that of notes until another one is chosen. */
@Composable
fun captionsLanguage(container: Container): Language? {
    val code by container.captionSettings.language.collectAsStateWithLifecycle()
    val languages by container.languages.state.collectAsStateWithLifecycle()
    return container.languages.catalog.language(code) ?: languages.selected
}

/** Large text of what is being said, and little else. */
@Composable
fun CaptionsScreen(model: CaptionsModel, onLanguages: () -> Unit, onDenied: () -> Unit, onBack: () -> Unit) {
    val languages by model.container.languages.state.collectAsStateWithLifecycle()
    val state by model.captions.state.collectAsStateWithLifecycle()
    val language = captionsLanguage(model.container)
    val ready = language?.takeIf(languages::installed)
    val activity = LocalActivity.current
    KeepScreenOn(state != null)
    LifecycleStartEffect(ready) {
        if (ready != null) model.appear(ready)
        // a turned phone goes on listening
        onStopOrDispose { if (activity?.isChangingConfigurations != true) model.captions.disappear() }
    }

    // the permission may have been for one time only
    val resume = rememberMicrophone(notifications = false, onAllowed = { if (ready != null) model.resume(ready) }, onDenied = onDenied)

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val wide = maxWidth > maxHeight
        val controls = @Composable { if (ready != null) Controls(model, state, resume, wide) }
        Row {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Header(language, onLanguages, onBack)
                if (ready == null) {
                    Page(Modifier.weight(1f)) {
                        Box(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) { FirstLanguage(languages.copy(selected = language), { model.container.languages.download(it) }, onLanguages, R.string.captions_first_language) }
                    }
                } else {
                    Page(Modifier.weight(1f)) { Words(model, state, Modifier.fillMaxSize()) }
                    Notice(model, state)
                }
                if (!wide) controls()
            }
            if (wide) controls()
        }
    }
}

@Composable
private fun Header(language: Language?, onLanguages: () -> Unit, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = MaterialTheme.colorScheme.onSurface) }
        Text(
            stringResource(R.string.captions),
            Modifier.weight(1f).padding(start = 4.dp),
            MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleLarge,
        )
        if (language != null) {
            val description = stringResource(R.string.captions_language, language.fullName)
            TextButton(onLanguages, Modifier.semantics { contentDescription = description }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
                Text(language.name, maxLines = 1)
                Icon(Icons.Default.KeyboardArrowDown, null)
            }
        }
    }
}

@Composable
private fun Words(model: CaptionsModel, state: Dictating?, modifier: Modifier) {
    val text by model.captions.text.collectAsStateWithLifecycle()
    val size by model.settings.size.collectAsStateWithLifecycle()
    val problem by model.captions.problem.collectAsStateWithLifecycle()
    if (text.isEmpty) Hint(state, problem != null, modifier) else Lines(text, size.style, modifier)
}

@Composable
private fun Hint(state: Dictating?, problem: Boolean, modifier: Modifier) {
    val hint =
        when {
            state == null -> R.string.captions_paused
            state.hearing -> R.string.captions_listening
            else -> R.string.opening_microphone // what is said now is lost
        }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp)) {
        // the notice below says what is wrong
        if (!problem) Text(stringResource(hint), color = MaterialTheme.colorScheme.onSurface, style = LiveTranscript)
        Text(stringResource(R.string.captions_private), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

private val TextSize.style: TextStyle get() = Transcript.copy(fontSize = sp.sp, lineHeight = (sp * 1.3f).sp)

/** The newest words at the bottom. While somebody scrolls up to read, the text stands still. */
@Composable
private fun Lines(text: CaptionText, style: TextStyle, modifier: Modifier) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(text)
    var held by remember { mutableStateOf<CaptionText?>(null) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress || list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0 }
            .collect { held = if (it) latest else null }
    }
    val lines = (held ?: text).shown.asReversed()
    Box(modifier.fillMaxWidth()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom),
        ) {
            // always the same item, or else the list would stay with a line when a newer one comes
            item(key = NEWEST) { Line(lines.first(), style) }
            items(lines.drop(1), key = { it.id }) { Line(it, style) }
        }
        if (held != null) {
            Button(
                { scope.launch { list.animateScrollToItem(0) } },
                Modifier.align(Alignment.BottomCenter).padding(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
            ) {
                Icon(Icons.Default.KeyboardArrowDown, null)
                Text(stringResource(R.string.captions_newest), Modifier.padding(start = 8.dp))
            }
        }
    }
}

private const val NEWEST = "newest"

@Composable
private fun Line(line: CaptionLine, style: TextStyle) = Text(liveText(line.words, line.open), Modifier.fillMaxWidth(), MaterialTheme.colorScheme.onSurface, style = style)

@Composable
private fun Notice(model: CaptionsModel, state: Dictating?) {
    val problem by model.captions.problem.collectAsStateWithLifecycle()
    val text by model.captions.text.collectAsStateWithLifecycle()
    val allowed = ContextCompat.checkSelfPermission(LocalContext.current, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val notice =
        when {
            state == null && problem == DictationProblem.NO_MICROPHONE -> if (allowed) R.string.no_microphone else R.string.microphone_needed
            state == null && problem == DictationProblem.FAILED -> R.string.captions_failed
            state == null && !text.isEmpty -> R.string.captions_paused
            state?.silenced == true -> R.string.silenced
            state?.skipped == true -> R.string.captions_skipped
            else -> return
        }
    Text(
        stringResource(notice),
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** Below the text, or beside it when the phone lies on its side. */
@Composable
private fun Controls(model: CaptionsModel, state: Dictating?, onResume: () -> Unit, wide: Boolean) {
    val size by model.settings.size.collectAsStateWithLifecycle()
    val smaller = @Composable {
        RoundButton(painterResource(R.drawable.ic_text_smaller), stringResource(R.string.text_smaller), { size.smaller?.let(model.settings::choose) }, enabled = size.smaller != null)
    }
    val larger = @Composable {
        RoundButton(painterResource(R.drawable.ic_text_larger), stringResource(R.string.text_larger), { size.larger?.let(model.settings::choose) }, enabled = size.larger != null)
    }
    val main = @Composable {
        RoundButton(
            painterResource(if (state == null) R.drawable.ic_mic else R.drawable.ic_pause),
            stringResource(if (state == null) R.string.captions_go_on else R.string.pause),
            { if (state == null) onResume() else model.captions.pause() },
            size = 84.dp,
            main = true,
            enabled = state?.finishing != true,
        )
    }
    if (wide) {
        Column(Modifier.fillMaxHeight().padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            larger()
            main()
            smaller()
        }
    } else {
        Wave(state?.levels.orEmpty(), running = state != null)
        Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            smaller()
            main()
            larger()
        }
    }
}

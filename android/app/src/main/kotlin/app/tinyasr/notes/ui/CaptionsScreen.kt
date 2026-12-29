package app.tinyasr.notes.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import app.tinyasr.notes.captions.CaptionService
import app.tinyasr.notes.captions.CaptionSource
import app.tinyasr.notes.captions.CaptionText
import app.tinyasr.notes.captions.CaptionWindow
import app.tinyasr.notes.captions.LiveCaptions
import app.tinyasr.notes.captions.TextSize
import app.tinyasr.notes.captions.TranslatedLine
import app.tinyasr.notes.keyboard.Dictating
import app.tinyasr.notes.keyboard.DictationProblem
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.translate.Direction
import kotlinx.coroutines.launch

/** Keeps what was said while its screen is behind others. */
class CaptionsModel(val container: Container, saved: SavedStateHandle) : ViewModel() {
    val live = container.liveCaptions
    val captions = live.captions
    val settings = live.settings

    init {
        live.screenOpened(paused = saved.get<Bundle>(STATE)?.getBoolean(PAUSED) == true)
        saved.setSavedStateProvider(STATE) { bundleOf(PAUSED to captions.paused) }
    }

    override fun onCleared() = live.screenClosed()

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
fun CaptionsScreen(model: CaptionsModel, onLanguages: () -> Unit, onTranslate: () -> Unit, onDenied: () -> Unit, onBack: () -> Unit) {
    val live = model.live
    val languages by model.container.languages.state.collectAsStateWithLifecycle()
    val state by model.captions.state.collectAsStateWithLifecycle()
    val language = captionsLanguage(model.container)
    val ready = language?.takeIf(languages::installed)
    val direction by live.direction.collectAsStateWithLifecycle()
    val translating = direction?.let { model.container.translation.state.collectAsStateWithLifecycle().value.ready(it) } == true
    val source by live.settings.source.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    KeepScreenOn(state != null)
    LifecycleStartEffect(ready) {
        if (ready != null) live.appear()
        // a turned phone goes on listening
        onStopOrDispose { if (activity?.isChangingConfigurations != true) live.disappear() }
    }
    val start = rememberListening(live, onDenied)

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val wide = maxWidth > maxHeight
        val controls = @Composable { if (ready != null) Controls(model, state, { start(false) }, wide) }
        Row {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Header(language, direction, onLanguages, onTranslate, onBack)
                if (ready == null) {
                    Page(Modifier.weight(1f)) {
                        Box(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) { FirstLanguage(languages.copy(selected = language), { model.container.languages.download(it) }, onLanguages, R.string.captions_first_language) }
                    }
                } else {
                    Sources(source, onChoose = {
                        live.choose(it)
                        if (live.needsAccess) start(false)
                    }, onWindow = { start(true) })
                    direction?.takeUnless { translating }?.let { TranslationDownload(model.container.translation, it, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp)) }
                    Page(Modifier.weight(1f)) { Words(live, state, Modifier.fillMaxSize()) }
                    Notice(live)
                }
                if (!wide) controls()
            }
            if (wide) controls()
        }
    }
}

@Composable
private fun Header(language: Language?, direction: Direction?, onLanguages: () -> Unit, onTranslate: () -> Unit, onBack: () -> Unit) {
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
            // colored while it is on
            IconButton(onTranslate) {
                val description = if (direction == null) stringResource(R.string.translate) else stringResource(R.string.translated_into, direction.to.fullName)
                Icon(painterResource(R.drawable.ic_translate), description, tint = if (direction == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary)
            }
            val description = stringResource(R.string.captions_language, language.fullName)
            TextButton(onLanguages, Modifier.semantics { contentDescription = description }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
                Text(language.name, maxLines = 1)
                Icon(Icons.Default.KeyboardArrowDown, null)
            }
        }
    }
}

/**
 * Asks for what is still missing, and then listens; with true in the small window, which leads out of the app. The
 * microphone may have been allowed for one time only, and the sound of the phone always is.
 */
@Composable
private fun rememberListening(live: LiveCaptions, onDenied: () -> Unit): (Boolean) -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var small by rememberSaveable { mutableStateOf(false) }
    var explaining by rememberSaveable { mutableStateOf(false) }
    val listen = {
        if (small) {
            CaptionService.float(context)
            activity?.moveTaskToBack(true)
        } else {
            live.resume()
        }
    }
    val askPhone =
        rememberLauncherForActivityResult(StartActivityForResult()) { result ->
            val answer = result.data
            if (result.resultCode == Activity.RESULT_OK && answer != null) {
                CaptionService.listen(context, answer, floats = small)
                if (small) activity?.moveTaskToBack(true)
            }
        }
    val microphone =
        rememberMicrophone(
            notifications = false,
            onAllowed = { if (live.needsAccess && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) askPhone.launch(CaptionService.question(context)) else listen() },
            onDenied = onDenied,
        )
    // without it the window works too, only its notification is missing
    val askNotifications = rememberLauncherForActivityResult(RequestPermission()) { microphone() }
    val next = {
        val missing =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (small && missing) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else microphone()
    }
    val askWindow = rememberLauncherForActivityResult(StartActivityForResult()) { if (CaptionWindow.allowed(context)) next() }
    if (explaining) {
        AlertDialog(
            onDismissRequest = { explaining = false },
            title = { Text(stringResource(R.string.captions_window)) },
            text = { Text(stringResource(R.string.captions_window_allow)) },
            confirmButton = {
                TextButton({
                    explaining = false
                    askWindow.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null)))
                }) { Text(stringResource(R.string.open_settings)) }
            },
            dismissButton = { TextButton({ explaining = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    return { window ->
        small = window
        if (window && !CaptionWindow.allowed(context)) explaining = true else next()
    }
}

/** What to listen to. Android lets nobody hear the phone before version 10. */
@Composable
private fun Sources(chosen: CaptionSource, onChoose: (CaptionSource) -> Unit, onWindow: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(), Arrangement.spacedBy(8.dp)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                for (source in CaptionSource.entries) Chip(stringResource(source.label), source == chosen) { onChoose(source) }
            }
        }
        IconButton(onWindow) { Icon(painterResource(R.drawable.ic_small_window), stringResource(R.string.captions_window), tint = MaterialTheme.colorScheme.onSurface) }
    }
}

private val CaptionSource.label
    get() =
        when (this) {
            CaptionSource.MICROPHONE -> R.string.captions_microphone
            CaptionSource.PHONE -> R.string.captions_phone
            CaptionSource.BOTH -> R.string.captions_both
        }

@Composable
private fun Words(live: LiveCaptions, state: Dictating?, modifier: Modifier) {
    val text by live.captions.text.collectAsStateWithLifecycle()
    val size by live.settings.size.collectAsStateWithLifecycle()
    val problem by live.captions.problem.collectAsStateWithLifecycle()
    val translated by live.translated.collectAsStateWithLifecycle()
    if (text.isEmpty) Hint(captionHint(live, state).takeIf { problem == null }, modifier) else Lines(text, translated, size, modifier)
}

/** What to do while nothing was said yet. */
@Composable
internal fun captionHint(live: LiveCaptions, state: Dictating?): Int {
    val source by live.settings.source.collectAsStateWithLifecycle()
    val access by live.access.collectAsStateWithLifecycle()
    return when {
        source.phone && access == null -> R.string.captions_allow
        state == null -> R.string.captions_paused
        !state.hearing -> R.string.opening_microphone // what is said now is lost
        source == CaptionSource.PHONE -> R.string.captions_listening_phone
        else -> R.string.captions_listening
    }
}

/** [hint] is null when the notice below says what is wrong. */
@Composable
private fun Hint(hint: Int?, modifier: Modifier) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp)) {
        if (hint != null) Text(stringResource(hint), color = MaterialTheme.colorScheme.onSurface, style = LiveTranscript)
        Text(stringResource(R.string.captions_private), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

private fun style(sp: Float): TextStyle = Transcript.copy(fontSize = sp.sp, lineHeight = (sp * 1.3f).sp)

/** The newest words at the bottom. While somebody scrolls up to read, the text stands still. [translated]: by line, if that is wanted. */
@Composable
private fun Lines(text: CaptionText, translated: Map<Long, TranslatedLine>?, size: TextSize, modifier: Modifier) {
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
            item(key = NEWEST) { CaptionLineText(lines.first(), translated, size.sp) }
            items(lines.drop(1), key = { it.id }) { CaptionLineText(it, translated, size.sp) }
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

/** With a translation, that is what is read; what was said stands above it, smaller. */
@Composable
internal fun CaptionLineText(line: CaptionLine, translated: Map<Long, TranslatedLine>?, sp: Int) {
    val said = liveText(line.words, line.open)
    val large = style(sp.toFloat())
    if (translated == null) return Text(said, Modifier.fillMaxWidth(), MaterialTheme.colorScheme.onSurface, style = large)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        Text(said, Modifier.fillMaxWidth(), MaterialTheme.colorScheme.onSurfaceVariant, style = style(maxOf(sp * SAID, SMALLEST)))
        translated[line.id]?.let { Text(it.text, Modifier.fillMaxWidth(), MaterialTheme.colorScheme.onSurface, style = large) }
    }
}

/** How large what was said is above its translation, and at least. */
private const val SAID = 0.5f
private const val SMALLEST = 16f

/** What somebody should know about what is or isn't heard right now. */
@Composable
internal fun captionNotice(live: LiveCaptions): Int? {
    val state by live.captions.state.collectAsStateWithLifecycle()
    val problem by live.captions.problem.collectAsStateWithLifecycle()
    val text by live.captions.text.collectAsStateWithLifecycle()
    val source by live.settings.source.collectAsStateWithLifecycle()
    val access by live.access.collectAsStateWithLifecycle()
    val failed by live.failed.collectAsStateWithLifecycle()
    val allowed = ContextCompat.checkSelfPermission(LocalContext.current, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val now = state
    return when {
        now == null && source.phone && access == null -> R.string.captions_allow.takeUnless { text.isEmpty }
        now == null && problem == DictationProblem.NO_MICROPHONE ->
            when {
                !allowed -> R.string.microphone_needed
                source == CaptionSource.PHONE -> R.string.captions_no_phone
                source == CaptionSource.BOTH -> R.string.captions_no_both
                else -> R.string.no_microphone
            }
        now == null && problem == DictationProblem.FAILED -> R.string.captions_failed
        now == null -> R.string.captions_paused.takeUnless { text.isEmpty }
        now.silenced -> R.string.silenced
        failed -> R.string.translate_failed
        now.skipped -> R.string.captions_skipped
        source == CaptionSource.PHONE && now.levels.size >= SILENT_BLOCKS && now.levels.takeLast(SILENT_BLOCKS).all { it == 0f } && text.isEmpty -> R.string.captions_phone_silent
        else -> null
    }
}

/** Six seconds: longer than most pauses of what plays. */
private const val SILENT_BLOCKS = 60

@Composable
private fun Notice(live: LiveCaptions) {
    Text(
        stringResource(captionNotice(live) ?: return),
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

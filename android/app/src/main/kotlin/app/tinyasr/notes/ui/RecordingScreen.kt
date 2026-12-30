package app.tinyasr.notes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.tinyasr.notes.R
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.Words
import app.tinyasr.notes.record.Phase
import app.tinyasr.notes.record.Recorder
import app.tinyasr.notes.record.Recording
import kotlinx.coroutines.delay

/** Only what is being said, and what to do with it. */
@Composable
fun RecordingScreen(recording: Recording?, recorder: Recorder, onLeave: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    KeepScreenOn(recording?.phase == Phase.RECORDING)
    BackHandler(onBack = onLeave)
    LaunchedEffect(recording == null) {
        // Android brings back the screens of an app it had ended, but not the recording
        delay(NO_RECORDING_MS)
        if (recording == null) onLeave()
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Header(recording, onLeave)
        Page(Modifier.weight(1f)) { Live(recording, Modifier.fillMaxSize()) }
        Notice(recording)
        Wave(recording?.levels.orEmpty(), running = recording?.phase == Phase.RECORDING)
        Controls(recording, recorder, onDiscard = { asking = true })
    }
    if (asking && recording != null) {
        DiscardDialog(
            onDiscard = {
                asking = false
                recorder.discard()
                onLeave()
            },
            onKeep = { asking = false },
        )
    }
}

@Composable
internal fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun Header(recording: Recording?, onLeave: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onLeave) { Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.hide_recording), tint = MaterialTheme.colorScheme.onSurface) }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(
                duration(recording?.elapsedMs ?: 0),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = EVEN_DIGITS),
            )
            val state =
                when (recording?.phase) {
                    Phase.PAUSED -> stringResource(R.string.recording_paused)
                    Phase.FINISHING -> stringResource(R.string.recording_finishing)
                    else -> recording?.language?.fullName.orEmpty()
                }
            Text(state, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The newest words at the bottom; whoever scrolls up to read stays there. */
@Composable
private fun Live(recording: Recording?, modifier: Modifier) {
    val settled = recording?.settled.orEmpty()
    val open = recording?.open.orEmpty()
    if (settled.isEmpty() && open.isEmpty()) {
        Box(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), Alignment.BottomStart) {
            if (recording?.phase == Phase.RECORDING && !recording.wordsLater) {
                // only once sound arrives: what is said before is lost
                val hint = if (recording.elapsedMs > 0) R.string.speak_now else R.string.opening_microphone
                Text(stringResource(hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = LiveTranscript)
            }
        }
        return
    }
    val pieces = remember(settled) { livePieces(settled) }
    LazyColumn(
        modifier.fillMaxWidth(),
        reverseLayout = true,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom),
    ) {
        itemsIndexed(pieces.asReversed(), key = { i, _ -> pieces.size - i }) { i, piece ->
            Text(liveText(piece, if (i == 0) open else emptyList()), Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface, style = LiveTranscript)
        }
    }
}

@Composable
internal fun liveText(settled: List<Word>, open: List<Word>) =
    buildAnnotatedString {
        val sure = Words.text(settled)
        append(sure)
        // written out together, so that the space between them is right
        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(Words.text(settled + open).drop(sure.length)) }
    }

/** Cuts running text at ends of sentences into pieces small enough to be laid out many times. Never empty. */
internal fun livePieces(words: List<Word>): List<List<Word>> {
    val pieces = mutableListOf<List<Word>>()
    var from = 0
    for (i in words.indices) {
        val length = i + 1 - from
        if ((length >= PIECE && words[i].text.last() in ".!?…。！？؟।") || length >= LONGEST_PIECE) {
            pieces += words.subList(from, i + 1)
            from = i + 1
        }
    }
    pieces += words.subList(from, words.size)
    return pieces
}

private const val NO_RECORDING_MS = 3_000L
private const val PIECE = 40
private const val LONGEST_PIECE = 200

@Composable
private fun Notice(recording: Recording?) {
    val text =
        when {
            recording == null || recording.phase == Phase.FINISHING -> return
            recording.silenced -> R.string.silenced
            recording.wordsLater -> R.string.words_later
            else -> return
        }
    Text(stringResource(text), Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun Wave(levels: List<Float>, running: Boolean) {
    val silent = MaterialTheme.colorScheme.outlineVariant
    val color = if (running) MaterialTheme.colorScheme.primary else silent
    Canvas(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 24.dp, vertical = 4.dp)) {
        val step = 6.dp.toPx()
        val bar = 3.dp.toPx()
        val count = (size.width / step).toInt()
        for (i in 0 until count) {
            // the newest at the right
            val level = levels.getOrElse(levels.size - count + i) { 0f }
            val height = bar + (size.height - bar) * level * level
            drawRoundRect(
                color = if (level == 0f) silent else color,
                topLeft = Offset(size.width - (count - i) * step, (size.height - height) / 2),
                size = Size(bar, height),
                cornerRadius = CornerRadius(bar / 2),
            )
        }
    }
}

@Composable
private fun Controls(recording: Recording?, recorder: Recorder, onDiscard: () -> Unit) {
    val going = recording != null && recording.phase != Phase.FINISHING
    val paused = recording?.phase == Phase.PAUSED
    Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        RoundButton(rememberVectorPainter(Icons.Default.Delete), stringResource(R.string.discard), onDiscard, enabled = going)
        RoundButton(painterResource(R.drawable.ic_stop), stringResource(R.string.stop_and_save), recorder::stop, size = 84.dp, main = true, enabled = going)
        RoundButton(
            painterResource(if (paused) R.drawable.ic_mic else R.drawable.ic_pause),
            stringResource(if (paused) R.string.resume else R.string.pause),
            { if (paused) recorder.resume() else recorder.pause() },
            enabled = going,
        )
    }
}

@Composable
private fun DiscardDialog(onDiscard: () -> Unit, onKeep: () -> Unit) =
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.discard_question)) },
        text = { Text(stringResource(R.string.discard_text), textAlign = TextAlign.Start) },
        confirmButton = { TextButton(onDiscard) { Text(stringResource(R.string.discard), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onKeep) { Text(stringResource(R.string.keep_recording)) } },
    )

package app.tinyasr.notes.ui

import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyasr.notes.R
import app.tinyasr.notes.captions.LiveCaptions

private const val TEXT_SP = 20

/** What was said last, for the window over other apps. [onMove] and [onResize] get pixels. */
@Composable
fun SmallCaptions(live: LiveCaptions, onMove: (Float, Float) -> Unit, onResize: (Float, Float) -> Unit, onOpen: () -> Unit, onClose: () -> Unit) {
    val state by live.captions.state.collectAsStateWithLifecycle()
    val text by live.captions.text.collectAsStateWithLifecycle()
    val translated by live.translated.collectAsStateWithLifecycle()
    val language by live.language.collectAsStateWithLifecycle()
    val direction by live.direction.collectAsStateWithLifecycle()
    val access by live.access.collectAsStateWithLifecycle()
    val glass = LocalGlass.current
    KeepScreenOn(state != null)
    val step = with(LocalDensity.current) { STEP.toPx() }
    val moves = listOf(action(R.string.captions_up) { onMove(0f, -step) }, action(R.string.captions_down) { onMove(0f, step) })
    val sizes = listOf(action(R.string.captions_larger) { onResize(step, step) }, action(R.string.captions_smaller) { onResize(-step, -step) })
    Box(Modifier.fillMaxSize().clip(PaneShape).background(glass.solid).border(1.dp, glass.edge, PaneShape)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    direction?.let { stringResource(R.string.translate_direction, it.from.name, it.to.name) } ?: language?.name.orEmpty(),
                    Modifier.weight(1f).dragged(onMove).semantics { customActions = moves }.padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                )
                val tint = MaterialTheme.colorScheme.onSurface
                // only the app itself can ask for access again
                val resume = if (access == null && live.needsAccess) onOpen else live::resume
                IconButton({ if (state == null) resume() else live.captions.pause() }, enabled = state?.finishing != true) {
                    Icon(painterResource(if (state == null) R.drawable.ic_mic else R.drawable.ic_pause), stringResource(if (state == null) R.string.captions_go_on else R.string.pause), Modifier.size(22.dp), tint)
                }
                IconButton(onOpen) { Icon(painterResource(R.drawable.ic_open_large), stringResource(R.string.captions_open), Modifier.size(22.dp), tint) }
                IconButton(onClose) { Icon(Icons.Default.Close, stringResource(R.string.captions_stop), Modifier.size(22.dp), tint) }
            }
            Box(Modifier.weight(1f).fillMaxWidth().dragged(onMove).padding(horizontal = 16.dp)) {
                if (text.isEmpty) {
                    Text(stringResource(captionNotice(live) ?: captionHint(live, state)), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                } else {
                    LazyColumn(Modifier.fillMaxSize(), reverseLayout = true, userScrollEnabled = false, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)) {
                        items(text.shown.takeLast(LINES).asReversed(), key = { it.id }) { CaptionLineText(it, translated, TEXT_SP) }
                    }
                }
            }
            val notice = captionNotice(live)
            Text(
                if (notice == null || text.isEmpty) "" else stringResource(notice),
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 40.dp, top = 4.dp, bottom = 10.dp),
                MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Icon(
            painterResource(R.drawable.ic_resize),
            stringResource(R.string.captions_size),
            Modifier.align(Alignment.BottomEnd).dragged(onResize).semantics { customActions = sizes }.size(48.dp).padding(start = 24.dp, top = 24.dp, end = 8.dp, bottom = 8.dp),
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val LINES = 8

/** How far the window goes at a time without a finger. */
private val STEP = 48.dp

@Composable
private fun action(label: Int, act: () -> Unit) =
    CustomAccessibilityAction(stringResource(label)) {
        act()
        true
    }

/** Tells how far a finger moved on the screen: the window moves along with it, so its own places are of no use. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.dragged(onDrag: (Float, Float) -> Unit): Modifier {
    val drag by rememberUpdatedState(onDrag)
    val last = remember { floatArrayOf(0f, 0f) }
    return pointerInteropFilter { event ->
        if (event.actionMasked == MotionEvent.ACTION_MOVE) drag(event.rawX - last[0], event.rawY - last[1])
        last[0] = event.rawX
        last[1] = event.rawY
        event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE
    }
}

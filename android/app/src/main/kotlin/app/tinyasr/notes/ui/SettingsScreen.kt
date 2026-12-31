package app.tinyasr.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tinyasr.notes.R
import app.tinyasr.notes.update.Updates

@Composable
fun SettingsScreen(appearance: Appearance, updates: Updates, onKeyboard: () -> Unit, onBack: () -> Unit) {
    val palette by appearance.palette.collectAsStateWithLifecycle()
    val wanted by updates.wanted.collectAsStateWithLifecycle()
    SettingsContent(palette, appearance::choose, wanted, updates::want, onKeyboard, onBack)
}

@Composable
internal fun SettingsContent(palette: Palette, onPalette: (Palette) -> Unit, updates: Boolean, onUpdates: (Boolean) -> Unit, onKeyboard: () -> Unit, onBack: () -> Unit) =
    Column(Modifier.fillMaxSize()) {
        TopRow(onBack)
        Text(
            stringResource(R.string.settings),
            Modifier.padding(start = Gutter, end = Gutter, bottom = 12.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = PaneMargin), Arrangement.spacedBy(PaneMargin)) {
            Page {
                Column(Modifier.padding(bottom = 16.dp)) {
                    GroupTitle(stringResource(R.string.palette), Modifier.semantics { heading() })
                    Text(
                        stringResource(R.string.palette_about),
                        Modifier.padding(horizontal = Gutter),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    PalettePicker(palette, onPalette)
                }
            }
            Page {
                Column(Modifier.padding(vertical = 8.dp)) {
                    KeyboardRow(onKeyboard)
                    UpdatesSwitch(updates, onUpdates)
                }
            }
        }
    }

@Composable
private fun PalettePicker(chosen: Palette, onChoose: (Palette) -> Unit) {
    // names need the space when text is large
    val columns = if (LocalDensity.current.fontScale > LARGE_TEXT) 2 else 3
    Column(Modifier.selectableGroup().padding(horizontal = 12.dp, vertical = 8.dp)) {
        for (row in Palette.entries.chunked(columns)) {
            Row(Modifier.fillMaxWidth()) {
                row.forEach { PaletteChoice(it, it == chosen, { onChoose(it) }, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PaletteChoice(palette: Palette, chosen: Boolean, onChoose: () -> Unit, modifier: Modifier) =
    Column(
        modifier.clip(PaneShape).selectable(chosen, role = Role.RadioButton, onClick = onChoose).padding(8.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterHorizontally,
    ) {
        Sample(if (isSystemInDarkTheme()) palette.night else palette.day, chosen)
        Text(
            stringResource(palette.title),
            color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
        )
    }

/** The app in small, in the colors of [look]: two panes over the glow, and the button. */
@Composable
private fun Sample(look: Look, chosen: Boolean) {
    val shape = RoundedCornerShape(16.dp)
    val frame = if (chosen) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
    Box(Modifier.fillMaxWidth().height(104.dp).clip(shape).glow(look.colors.background, look.glass.glow, fadeBelow = false).then(frame).padding(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(2) {
                val pane = RoundedCornerShape(8.dp)
                Box(Modifier.fillMaxWidth().height(20.dp).background(look.glass.pane, pane).border(1.dp, look.glass.edge, pane))
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).size(28.dp).background(look.colors.primary, CircleShape), Alignment.Center) {
            if (chosen) Icon(Icons.Default.Check, null, Modifier.size(18.dp), look.colors.onPrimary)
        }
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

private const val LARGE_TEXT = 1.3f

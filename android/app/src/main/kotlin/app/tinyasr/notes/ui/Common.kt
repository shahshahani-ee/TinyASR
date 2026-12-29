package app.tinyasr.notes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tinyasr.notes.R

val Gutter = 20.dp

/** The part of the frame below the page, with the controls. */
@Composable
fun Dock(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = Frame.Ground, contentColor = Frame.Text) {
        Box(Modifier.navigationBarsPadding().padding(horizontal = Gutter, vertical = 16.dp), content = content)
    }
}

/** A round control of the frame; the one in coral is what the screen is for. */
@Composable
fun RoundButton(
    icon: Painter,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    main: Boolean = false,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(size).alpha(if (enabled) 1f else 0.4f),
        enabled = enabled,
        shape = CircleShape,
        color = if (main) Frame.Coral else Frame.Raised,
        contentColor = if (main) Frame.OnCoral else Frame.Text,
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, description, Modifier.size(size * 0.45f)) }
    }
}

@Composable
fun TopRow(onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
        Box(Modifier.weight(1f))
        actions()
    }
}

@Composable
fun SearchField(query: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value = query,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        decorationBox = { field ->
            Row(
                Modifier.clip(CircleShape).background(colors.surfaceContainer).heightIn(min = 48.dp).padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, null, tint = colors.onSurfaceVariant)
                Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    if (query.isEmpty()) Text(hint, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    field()
                }
                if (query.isNotEmpty()) {
                    IconButton({ onChange("") }) { Icon(Icons.Default.Clear, stringResource(R.string.clear_search), tint = colors.onSurfaceVariant) }
                }
            }
        },
    )
}

/** A heading between the groups of a list. */
@Composable
fun GroupTitle(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) =
    Text(text, modifier.padding(start = Gutter, end = Gutter, top = 20.dp, bottom = 4.dp), color, style = MaterialTheme.typography.labelLarge)

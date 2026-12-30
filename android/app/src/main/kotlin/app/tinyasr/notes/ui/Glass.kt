package app.tinyasr.notes.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/**
 * The look of the app: panes of glass over a soft glow. Most panes have only the glow behind them, which is as smooth
 * as if it were blurred, so they are simply see-through. Only a pane that things scroll behind has to blur ([frosted]).
 */
@Immutable
internal data class Glass(
    /** Three lights: right above, left, right below. */
    val glow: List<Color>,
    val pane: Color,
    /** For long text, which is tiring to read over colors. */
    val page: Color,
    val edge: Color,
    /** Instead of blurring, before Android 12: what is behind must not disturb. */
    val solid: Color,
)

internal val GlassLight =
    Glass(
        glow = listOf(Color(0xFFC79BFF), Color(0xFFFF9FD0), Color(0xFF9FC6FF)).map { it.copy(alpha = 0.7f) },
        pane = Color.White.copy(alpha = 0.5f),
        page = Color.White.copy(alpha = 0.82f),
        edge = Color.White.copy(alpha = 0.85f),
        solid = Color(0xF5F8EFFC),
    )

internal val GlassDark =
    Glass(
        glow = listOf(Color(0xFF6B3BB8), Color(0xFFA62F78), Color(0xFF2F4FA6)).map { it.copy(alpha = 0.55f) },
        pane = Color.White.copy(alpha = 0.08f),
        page = Color(0xFF160B22).copy(alpha = 0.72f),
        edge = Color.White.copy(alpha = 0.24f),
        solid = Color(0xF52E1D40),
    )

internal val LocalGlass = staticCompositionLocalOf { GlassLight }

/** What panes that blur have behind them. */
internal val LocalBehind = staticCompositionLocalOf<HazeState?> { null }

/**
 * The glow behind everything. It stands still: a keyboard has to be there at once, and old phones have to keep up.
 * [fadeBelow]: it ends in the plain color of the bar that Android draws there.
 */
@Composable
fun Glow(modifier: Modifier = Modifier, fadeBelow: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    val glass = LocalGlass.current
    val colors = MaterialTheme.colorScheme
    val behind = rememberHazeState()
    CompositionLocalProvider(LocalContentColor provides colors.onBackground, LocalBehind provides behind) {
        Box(modifier) {
            Box(Modifier.matchParentSize().hazeSource(behind).glow(colors.background, glass.glow, fadeBelow))
            content()
        }
    }
}

private fun Modifier.glow(ground: Color, lights: List<Color>, fadeBelow: Boolean) =
    drawWithCache {
        val places = listOf(Offset(0.95f, 0.18f), Offset(0.02f, 0.5f), Offset(0.85f, 0.88f))
        val radius = maxOf(size.minDimension * 0.75f, size.maxDimension * 0.36f)
        val brushes =
            lights.zip(places) { light, place ->
                // eased, or else the middle would be seen as a point
                val fading = arrayOf(1f to 0f, 0.72f to 0.35f, 0.2f to 0.7f, 0f to 1f).map { (share, at) -> at to light.copy(alpha = light.alpha * share) }
                Brush.radialGradient(*fading.toTypedArray(), center = Offset(size.width * place.x, size.height * place.y), radius = radius)
            }
        val fade = if (fadeBelow) Brush.verticalGradient(0.8f to ground.copy(alpha = 0f), 1f to ground) else null
        onDrawBehind {
            drawRect(ground)
            brushes.forEach { drawRect(it) }
            fade?.let { drawRect(it) }
        }
    }

/** A pane of glass, also as the shape of what is tapped in it. */
@Composable
internal fun Modifier.glass(shape: Shape, page: Boolean = false): Modifier {
    val glass = LocalGlass.current
    return clip(shape).background(if (page) glass.page else glass.pane).border(EDGE, glass.edge, shape)
}

/** What moves behind a [frosted] pane. */
@Composable
internal fun Modifier.behindGlass(): Modifier = LocalBehind.current?.let { hazeSource(it, zIndex = 1f) } ?: this

/** A pane that other things move behind; not inside of them. */
@Composable
internal fun Modifier.frosted(shape: Shape): Modifier {
    val glass = LocalGlass.current
    val ground = MaterialTheme.colorScheme.background
    val behind = LocalBehind.current ?: return clip(shape).background(glass.solid).border(EDGE, glass.edge, shape)
    val style =
        remember(glass, ground) {
            HazeBlurStyle {
                backgroundColor(ground)
                blurRadius(24.dp)
                noiseFactor(0f)
                colorEffects(listOf(HazeColorEffect.tint(glass.pane)))
                fallbackColorEffect(HazeColorEffect.tint(glass.solid))
            }
        }
    return clip(shape).hazeBlur(HazeInput.Sources(behind), style).border(EDGE, glass.edge, shape)
}

@Composable
internal fun glassEdge() = BorderStroke(EDGE, LocalGlass.current.edge)

private val EDGE = 1.dp

internal val PaneShape = RoundedCornerShape(20.dp)
internal val PageShape = RoundedCornerShape(28.dp)

/** Space between the panes and the sides of the screen. */
internal val PaneMargin = 12.dp

/** How much of a color is seen in what is set off on a page. */
internal const val ON_PAGE = 0.6f

/** Nearly solid, for text to read. */
@Composable
internal fun Page(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) =
    Box(modifier.fillMaxWidth().padding(horizontal = PaneMargin).glass(PageShape, page = true), content = content)

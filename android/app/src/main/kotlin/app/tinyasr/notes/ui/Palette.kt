package app.tinyasr.notes.ui

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.core.content.edit
import app.tinyasr.notes.R
import app.tinyasr.notes.container
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A palette by day or by night. */
@Immutable
internal data class Look(val colors: ColorScheme, val glass: Glass)

/**
 * What the glass can be colored in. Chosen by name, so names stay. The resources are for what Android draws: [ground] and
 * [accent] are the background and primary of the looks, [start] is what is seen while the app starts.
 */
enum class Palette(val title: Int, val ground: Int, val accent: Int, val start: Int, internal val day: Look, internal val night: Look) {
    ORCHID(
        R.string.palette_orchid, R.color.ground, R.color.accent, R.style.Theme_TinyNotes,
        Look(OrchidLight, glassByDay(OrchidLight, 0xFFC79BFF, 0xFFFF9FD0, 0xFF9FC6FF)),
        Look(OrchidDark, glassByNight(OrchidDark, 0xFF6B3BB8, 0xFFA62F78, 0xFF2F4FA6)),
    ),
    DAWN(
        R.string.palette_dawn, R.color.ground_dawn, R.color.accent_dawn, R.style.Theme_TinyNotes_Dawn,
        byDay(0xFFDFE9F7, ink = 0xFF101A33, soft = 0xFF33405F, accent = 0xFF8F2B12, 0xFF7DB4FF, 0xFFFFB39C, 0xFF8FE0D0),
        byNight(0xFF0C1228, soft = 0xFFCCD3EE, accent = 0xFFFF9D86, onAccent = 0xFF340D04, 0xFF2A52A8, 0xFF8A382C, 0xFF195E59),
    ),
    LAGOON(
        R.string.palette_lagoon, R.color.ground_lagoon, R.color.accent_lagoon, R.style.Theme_TinyNotes_Lagoon,
        byDay(0xFFDCF3F0, ink = 0xFF04292B, soft = 0xFF2B4F50, accent = 0xFF005654, 0xFF5FD3CF, 0xFFA9E37F, 0xFF6FB9F2),
        byNight(0xFF04191C, soft = 0xFFC2DFDD, accent = 0xFF7FE9DC, onAccent = 0xFF00302D, 0xFF0C7071, 0xFF3F7526, 0xFF1C5D99),
    ),
    SUNSET(
        R.string.palette_sunset, R.color.ground_sunset, R.color.accent_sunset, R.style.Theme_TinyNotes_Sunset,
        byDay(0xFFFFF0E0, ink = 0xFF37120F, soft = 0xFF633A33, accent = 0xFF8C1542, 0xFFFFB457, 0xFFFF8D8D, 0xFFFFD76A),
        byNight(0xFF1E0C12, soft = 0xFFEFD2C8, accent = 0xFFFFBD70, onAccent = 0xFF381A00, 0xFFA04A15, 0xFFA32A4C, 0xFF765512),
    ),
    GRAPHITE(
        R.string.palette_graphite, R.color.ground_graphite, R.color.accent_graphite, R.style.Theme_TinyNotes_Graphite,
        byDay(0xFFE9EAEC, ink = 0xFF121315, soft = 0xFF44474D, accent = 0xFF3F5200, 0xFFB9BEC6, 0xFFD6D2CB, 0xFFA9B4C2, onAccent = 0xFFE4FF8A),
        byNight(0xFF0B0C0E, soft = 0xFFCFD1D6, accent = 0xFFC6F135, onAccent = 0xFF1B2400, 0xFF464B54, 0xFF34373D, 0xFF54504A),
    ),
}

/** The chosen palette, for all of the app: its screens, the keyboard, the small window and notifications. */
class Appearance(private val preferences: SharedPreferences) {
    private val _palette = MutableStateFlow(Palette.entries.find { it.name == preferences.getString(KEY, null) } ?: Palette.ORCHID)
    val palette = _palette.asStateFlow()

    fun choose(palette: Palette) {
        preferences.edit { putString(KEY, palette.name) }
        _palette.value = palette
    }

    private companion object {
        const val KEY = "palette"
    }
}

/** The color of notifications. */
val Context.accent get() = getColor(container.appearance.palette.value.accent)

/** What Android shows before and behind the app's own drawing. */
internal fun Activity.showGround(palette: Palette) {
    window.setBackgroundDrawableResource(palette.ground)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) splashScreen.setSplashScreenTheme(palette.start)
}

private fun glassByDay(colors: ColorScheme, vararg glow: Long) =
    Glass(
        glow = glow.map { Color(it).copy(alpha = 0.7f) },
        pane = Color.White.copy(alpha = 0.5f),
        page = Color.White.copy(alpha = 0.82f),
        edge = Color.White.copy(alpha = 0.85f),
        solid = colors.surfaceContainer.copy(alpha = NEARLY_SOLID),
    )

private fun glassByNight(colors: ColorScheme, vararg glow: Long) =
    Glass(
        glow = glow.map { Color(it).copy(alpha = 0.55f) },
        pane = Color.White.copy(alpha = 0.08f),
        page = colors.background.copy(alpha = 0.72f),
        edge = Color.White.copy(alpha = 0.24f),
        solid = colors.surfaceContainerHigh.copy(alpha = NEARLY_SOLID),
    )

private const val NEARLY_SOLID = 0.96f

/** [accent] is for what can be tapped, [ink] for text and [soft] for less important text; the rest lies between them. */
private fun byDay(ground: Long, ink: Long, soft: Long, accent: Long, vararg glow: Long, onAccent: Long = 0xFFFFFFFF): Look {
    val (back, text, second, first) = listOf(ground, ink, soft, accent).map { Color(it) }
    val raised = lerp(back, Color.White, 0.45f)
    val colors =
        lightColorScheme(
            primary = first,
            onPrimary = Color(onAccent),
            primaryContainer = lerp(Color.White, first, 0.18f),
            onPrimaryContainer = text,
            inversePrimary = lerp(first, Color.White, 0.65f),
            secondary = second,
            onSecondary = Color.White,
            secondaryContainer = lerp(back, second, 0.12f),
            onSecondaryContainer = text,
            tertiary = second,
            onTertiary = Color.White,
            tertiaryContainer = lerp(back, second, 0.12f),
            onTertiaryContainer = text,
            background = back,
            onBackground = text,
            surface = lerp(back, Color.White, 0.7f),
            onSurface = text,
            surfaceVariant = lerp(back, second, 0.03f),
            onSurfaceVariant = second,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = lerp(back, Color.White, 0.6f),
            surfaceContainer = raised,
            surfaceContainerHigh = raised,
            surfaceContainerHighest = lerp(back, second, 0.05f),
            inverseSurface = text,
            inverseOnSurface = raised,
            outline = lerp(second, back, 0.3f),
            outlineVariant = lerp(second, back, 0.7f),
            error = Color(0xFF8F1D14),
        )
    return Look(colors, glassByDay(colors, *glow))
}

private fun byNight(ground: Long, soft: Long, accent: Long, onAccent: Long, vararg glow: Long): Look {
    val (back, second, first, onFirst) = listOf(ground, soft, accent, onAccent).map { Color(it) }
    val text = lerp(second, Color.White, 0.85f)
    val colors =
        darkColorScheme(
            primary = first,
            onPrimary = onFirst,
            primaryContainer = lerp(back, first, 0.35f),
            onPrimaryContainer = Color.White,
            inversePrimary = onFirst,
            secondary = second,
            onSecondary = back,
            secondaryContainer = lerp(back, second, 0.25f),
            onSecondaryContainer = text,
            tertiary = second,
            onTertiary = back,
            tertiaryContainer = lerp(back, second, 0.25f),
            onTertiaryContainer = text,
            background = back,
            onBackground = text,
            surface = lerp(back, second, 0.04f),
            onSurface = text,
            surfaceVariant = lerp(back, second, 0.08f),
            onSurfaceVariant = second,
            surfaceContainerLowest = lerp(back, Color.Black, 0.2f),
            surfaceContainerLow = lerp(back, second, 0.06f),
            surfaceContainer = lerp(back, second, 0.08f),
            surfaceContainerHigh = lerp(back, second, 0.11f),
            surfaceContainerHighest = lerp(back, second, 0.16f),
            inverseSurface = text,
            inverseOnSurface = back,
            outline = lerp(second, back, 0.35f),
            outlineVariant = lerp(second, back, 0.65f),
            error = Color(0xFFFFC4BB),
        )
    return Look(colors, glassByNight(colors, *glow))
}

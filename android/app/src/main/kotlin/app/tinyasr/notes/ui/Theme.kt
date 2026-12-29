package app.tinyasr.notes.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp

/** Orchid by day: plum is for what can be tapped, and filled for what starts or runs. */
internal val OrchidLight =
    lightColorScheme(
        primary = Color(0xFF8B1F7C),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFF4D3EF),
        onPrimaryContainer = Color(0xFF3A0635),
        inversePrimary = Color(0xFFFF9BDC),
        secondary = Color(0xFF6A4A7C),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFEBD8F4),
        onSecondaryContainer = Color(0xFF2A1236),
        tertiary = Color(0xFF3B5A9A),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFDCE6FF),
        onTertiaryContainer = Color(0xFF12264F),
        background = Color(0xFFF3EAFA),
        onBackground = Color(0xFF2A1236),
        surface = Color(0xFFFBF5FE),
        onSurface = Color(0xFF2A1236),
        surfaceVariant = Color(0xFFF1E5F7),
        onSurfaceVariant = Color(0xFF563C63),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFFAF2FD),
        surfaceContainer = Color(0xFFF8EFFC),
        surfaceContainerHigh = Color(0xFFF8EFFC),
        surfaceContainerHighest = Color(0xFFEFE2F5),
        inverseSurface = Color(0xFF2A1236),
        inverseOnSurface = Color(0xFFF8EFFC),
        outline = Color(0xFF84698F),
        outlineVariant = Color(0xFFC9B0D5),
        error = Color(0xFFB3261E),
    )

/** By night the same in pink on a very dark plum. */
internal val OrchidDark =
    darkColorScheme(
        primary = Color(0xFFFF9BDC),
        onPrimary = Color(0xFF3F0434),
        primaryContainer = Color(0xFF6E2A63),
        onPrimaryContainer = Color(0xFFFFE3F5),
        inversePrimary = Color(0xFF8B1F7C),
        secondary = Color(0xFFDDBDEE),
        onSecondary = Color(0xFF3A2249),
        secondaryContainer = Color(0xFF4A2F5E),
        onSecondaryContainer = Color(0xFFF6E8FD),
        tertiary = Color(0xFFB4C7FF),
        onTertiary = Color(0xFF12264F),
        tertiaryContainer = Color(0xFF2C3F73),
        onTertiaryContainer = Color(0xFFDCE6FF),
        background = Color(0xFF160B22),
        onBackground = Color(0xFFFAF2FD),
        surface = Color(0xFF1E112C),
        onSurface = Color(0xFFFAF2FD),
        surfaceVariant = Color(0xFF281839),
        onSurfaceVariant = Color(0xFFE0CFEC),
        surfaceContainerLowest = Color(0xFF12081C),
        surfaceContainerLow = Color(0xFF221432),
        surfaceContainer = Color(0xFF281839),
        surfaceContainerHigh = Color(0xFF2E1D40),
        surfaceContainerHighest = Color(0xFF382649),
        inverseSurface = Color(0xFFF3EAFA),
        inverseOnSurface = Color(0xFF2A1236),
        outline = Color(0xFF9C84AB),
        outlineVariant = Color(0xFF64507A),
        error = Color(0xFFFFB4A9),
    )

/** Words that were spoken are set in a serif, the app's own in the phone's font. */
private val Type =
    Typography().run {
        val spoken = FontFamily.Serif
        copy(
            displaySmall = displaySmall.copy(fontFamily = spoken, fontWeight = FontWeight.SemiBold),
            headlineSmall = headlineSmall.copy(fontFamily = spoken, fontWeight = FontWeight.SemiBold, textDirection = TextDirection.Content),
            titleMedium = titleMedium.copy(fontFamily = spoken, fontSize = 18.sp, lineHeight = 24.sp, textDirection = TextDirection.Content),
        )
    }

/** For transcripts, which may be in any language and direction. */
val Transcript = TextStyle(fontFamily = FontFamily.Serif, fontSize = 18.sp, lineHeight = 29.sp, textDirection = TextDirection.Content)

/** The same while it is being spoken. */
val LiveTranscript = Transcript.copy(fontSize = 24.sp, lineHeight = 35.sp)

/** Digits of the same width, so that a running time stands still. */
const val EVEN_DIGITS = "tnum"

@Composable
fun NotesTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    CompositionLocalProvider(LocalGlass provides if (dark) GlassDark else GlassLight) {
        MaterialTheme(colorScheme = if (dark) OrchidDark else OrchidLight, typography = Type, content = content)
    }
}

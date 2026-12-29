package app.tinyasr.notes.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * TinyASR's look (ui/theme.css): a midnight-blue frame, the same by day and night, around a quiet page. Coral is for
 * what starts or runs.
 */
object Frame {
    val Ground = Color(0xFF1B1F4B)
    val Raised = Color(0xFF282D63)
    val Line = Color(0xFF454C8E)
    val Text = Color(0xFFF1F1FB)
    val SoftText = Color(0xFFB7BBE2)
    val Coral = Color(0xFFFF8A70)
    val OnCoral = Color(0xFF340D04)
}

private val Light =
    lightColorScheme(
        primary = Color(0xFF3B46B8),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFD8DCF8),
        onPrimaryContainer = Color(0xFF1B1F4B),
        secondaryContainer = Color(0xFFEEF0FA),
        onSecondaryContainer = Color(0xFF1C1E38),
        background = Color(0xFFFCFCFF),
        onBackground = Color(0xFF1C1E38),
        surface = Color(0xFFFCFCFF),
        onSurface = Color(0xFF1C1E38),
        onSurfaceVariant = Color(0xFF5B5F82),
        surfaceVariant = Color(0xFFF3F4FC),
        surfaceContainerLow = Color(0xFFF3F4FC),
        surfaceContainer = Color(0xFFF3F4FC),
        surfaceContainerHigh = Color(0xFFF3F4FC),
        surfaceContainerHighest = Color(0xFFEEF0FA),
        outline = Color(0xFF8488A8),
        outlineVariant = Color(0xFFD9DAEA),
        error = Color(0xFFB3261E),
    )

private val Dark =
    darkColorScheme(
        primary = Color(0xFF9AA8FF),
        onPrimary = Color(0xFF10122A),
        primaryContainer = Color(0xFF343C86),
        onPrimaryContainer = Color(0xFFE9EAF8),
        secondaryContainer = Color(0xFF1B1E40),
        onSecondaryContainer = Color(0xFFE9EAF8),
        background = Color(0xFF10122A),
        onBackground = Color(0xFFE9EAF8),
        surface = Color(0xFF10122A),
        onSurface = Color(0xFFE9EAF8),
        onSurfaceVariant = Color(0xFF9EA2C9),
        surfaceVariant = Color(0xFF171A38),
        surfaceContainerLow = Color(0xFF171A38),
        surfaceContainer = Color(0xFF171A38),
        surfaceContainerHigh = Color(0xFF1B1E40),
        surfaceContainerHighest = Color(0xFF1B1E40),
        outline = Color(0xFF6A6FA0),
        outlineVariant = Color(0xFF2F3363),
        error = Color(0xFFFF8D80),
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
fun NotesTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Type, content = content)

/** Icons of the system bars in white where the frame is behind them. */
@Composable
fun SystemBars(frameAbove: Boolean, frameBelow: Boolean) {
    val view = LocalView.current
    val dark = isSystemInDarkTheme()
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = !dark && !frameAbove
            isAppearanceLightNavigationBars = !dark && !frameBelow
        }
    }
}

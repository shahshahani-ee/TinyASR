package app.tinyasr.notes.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp
import app.tinyasr.notes.container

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
    val palette by LocalContext.current.container.appearance.palette.collectAsState()
    val look = if (isSystemInDarkTheme()) palette.night else palette.day
    // none where the keyboard and the small window are drawn
    val activity = LocalActivity.current
    LaunchedEffect(activity, palette) { activity?.showGround(palette) }
    CompositionLocalProvider(LocalGlass provides look.glass) {
        MaterialTheme(colorScheme = look.colors, typography = Type, content = content)
    }
}

package app.tinyasr.notes

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import app.tinyasr.notes.ui.Glass
import app.tinyasr.notes.ui.GlassDark
import app.tinyasr.notes.ui.GlassLight
import app.tinyasr.notes.ui.ON_PAGE
import app.tinyasr.notes.ui.OrchidDark
import app.tinyasr.notes.ui.OrchidLight
import org.junit.Assert.assertTrue
import org.junit.Test

/** Text has to be readable wherever the glow is brightest (WCAG AA). */
class ThemeTest {
    @Test
    fun `text can be read by day`() = check(OrchidLight, GlassLight)

    @Test
    fun `text can be read by night`() = check(OrchidDark, GlassDark)

    private fun check(colors: ColorScheme, glass: Glass) {
        val plain = listOf(colors.onSurface, colors.onSurfaceVariant, colors.primary)
        for (behind in glass.glow.map { it.compositeOver(colors.background) } + colors.background) {
            val pane = glass.pane.compositeOver(behind)
            val page = glass.page.compositeOver(behind)
            val setOff = colors.secondaryContainer.copy(alpha = ON_PAGE).compositeOver(page)
            plain.forEach { readable(it, behind, "glow") }
            for (on in listOf(pane, page, setOff)) (plain + colors.error).forEach { readable(it, on, "pane") }
        }
        readable(colors.onPrimary, colors.primary, "button")
        readable(colors.onPrimaryContainer, colors.primaryContainer, "mark")
        readable(colors.inverseOnSurface, colors.inverseSurface, "message")
    }

    private fun readable(text: Color, on: Color, where: String) {
        val (dark, light) = listOf(text.luminance(), on.luminance()).sorted()
        val contrast = (light + 0.05f) / (dark + 0.05f)
        assertTrue("$where: $text on $on is only $contrast", contrast >= 4.5f)
    }
}

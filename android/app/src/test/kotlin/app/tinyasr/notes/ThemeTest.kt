package app.tinyasr.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import app.tinyasr.notes.ui.Appearance
import app.tinyasr.notes.ui.Look
import app.tinyasr.notes.ui.ON_PAGE
import app.tinyasr.notes.ui.Palette
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeTest {
    private val unreadable = mutableListOf<String>()

    /** Wherever the glow is brightest (WCAG AA). */
    @Test
    fun `text can be read in every palette, by day and by night`() {
        for (palette in Palette.entries) {
            check(palette.day, "$palette by day")
            check(palette.night, "$palette by night")
        }
        assertEquals("", unreadable.joinToString("\n"))
    }

    @Test
    fun `the chosen palette is remembered`() {
        val preferences = preferences()
        assertEquals(Palette.ORCHID, Appearance(preferences).palette.value)

        Appearance(preferences).choose(Palette.LAGOON)

        assertEquals(Palette.LAGOON, Appearance(preferences).palette.value)
    }

    @Test
    fun `a palette that is no longer there gives way to the first`() {
        val preferences = preferences()
        preferences.edit { putString("palette", "NEON") }

        assertEquals(Palette.ORCHID, Appearance(preferences).palette.value)
    }

    @Test
    fun `what Android draws has the colors of the palettes`() {
        for ((folder, look) in listOf<Pair<String, (Palette) -> Look>>("values" to Palette::day, "values-night" to Palette::night)) {
            val written = Regex("""<color name="(\w+)">#(\w+)</color>""").findAll(File("src/main/res/$folder/colors.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }
            for (palette in Palette.entries) {
                val ending = if (palette == Palette.ORCHID) "" else "_" + palette.name.lowercase()
                assertEquals("$palette in $folder", hex(look(palette).colors.background), written["ground$ending"])
                assertEquals("$palette in $folder", hex(look(palette).colors.primary), written["accent$ending"])
            }
        }
    }

    /** They are kept on phones by these names. */
    @Test
    fun `palettes keep their names`() = assertEquals(listOf("ORCHID", "DAWN", "LAGOON", "SUNSET", "GRAPHITE"), Palette.entries.map { it.name })

    private fun hex(color: Color) = "%06X".format(color.toArgb() and 0xFFFFFF)

    private fun check(look: Look, name: String) {
        val (colors, glass) = look
        val plain = listOf(colors.onSurface, colors.onSurfaceVariant, colors.primary)
        for (behind in glass.glow.map { it.compositeOver(colors.background) } + colors.background) {
            val pane = glass.pane.compositeOver(behind)
            val page = glass.page.compositeOver(behind)
            val setOff = colors.secondaryContainer.copy(alpha = ON_PAGE).compositeOver(page)
            plain.forEach { readable(it, behind, "$name, glow") }
            for (on in listOf(pane, page, setOff, glass.solid.compositeOver(behind), colors.surfaceContainerHigh)) (plain + colors.error).forEach { readable(it, on, "$name, pane") }
        }
        readable(colors.onPrimary, colors.primary, "$name, button")
        readable(colors.onPrimaryContainer, colors.primaryContainer, "$name, mark")
        readable(colors.onSecondaryContainer, colors.secondaryContainer, "$name, set off")
        readable(colors.inverseOnSurface, colors.inverseSurface, "$name, message")
        readable(colors.inversePrimary, colors.inverseSurface, "$name, undo")
    }

    private fun readable(text: Color, on: Color, where: String) {
        val (dark, light) = listOf(text.luminance(), on.luminance()).sorted()
        val contrast = (light + 0.05f) / (dark + 0.05f)
        if (contrast < 4.5f) unreadable += "$where: ${hex(text)} on ${hex(on)} is only $contrast"
    }
}

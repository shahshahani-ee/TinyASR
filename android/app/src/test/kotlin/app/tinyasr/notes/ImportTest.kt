package app.tinyasr.notes

import app.tinyasr.notes.audio.Resampler
import app.tinyasr.notes.language.Catalog
import app.tinyasr.notes.language.LanguagesState
import app.tinyasr.notes.record.forShared
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportTest {
    private fun tone(hz: Double, rate: Int, seconds: Double = 1.0) = ShortArray((rate * seconds).toInt()) { (10_000 * sin(2 * PI * hz * it / rate)).toInt().toShort() }

    private fun convert(sound: ShortArray, from: Int, block: Int = 960): ShortArray {
        val resampler = Resampler(from, 16_000)
        return sound.toList().chunked(block).map { resampler.next(it.toShortArray()) }.fold(ShortArray(0)) { all, more -> all + more } + resampler.end()
    }

    private fun loudness(sound: ShortArray) = sqrt(sound.sumOf { it.toDouble() * it } / sound.size)

    @Test
    fun `speech keeps its pitch, place and loudness at any rate`() {
        for (rate in listOf(8_000, 11_025, 22_050, 24_000, 44_100, 48_000)) {
            val converted = convert(tone(440.0, rate), rate)
            val expected = tone(440.0, 16_000)
            assertEquals("$rate", 16_000.0, converted.size.toDouble(), 1.0)
            for (i in 200 until 15_800) assertTrue("$rate at $i", abs(converted[i] - expected[i]) < 60)
        }
    }

    @Test
    fun `what is too high for the new rate is left out`() {
        assertTrue(loudness(convert(tone(11_000.0, 48_000), 48_000)) < 20)
        assertTrue(loudness(convert(tone(6_000.0, 48_000), 48_000)) > 6_900)
    }

    @Test
    fun `the size of the blocks makes no difference`() {
        val sound = tone(300.0, 44_100, 0.3)
        val whole = convert(sound, 44_100, sound.size)
        for (block in listOf(1, 7, 441, 5_000)) assertArrayEquals("$block", whole, convert(sound, 44_100, block))
    }

    @Test
    fun `even very short sound comes through`() {
        assertEquals(1, convert(ShortArray(1), 48_000).size)
        assertEquals(0, convert(ShortArray(0), 48_000).size)
        assertEquals(4, convert(ShortArray(10), 48_000).size)
    }

    @Test
    fun `offers the last language first, then that of notes, then the others that are there`() {
        val catalog = Catalog.parse(File("../../speech/assets/catalog.json").readText())
        val all = catalog.languages
        fun code(code: String) = all.first { it.code == code }
        val installed = setOf(code("en").model.id, code("fa").model.id)
        val state = LanguagesState(selected = code("fa"), installed = installed)
        val codes = all.forShared("en", state).map { it.code }
        assertEquals(listOf("en", "fa"), codes.take(2))
        assertEquals(codes.distinct(), codes)
        assertEquals("fa", all.forShared(null, state).first().code)
        // one that was removed since is not offered
        assertEquals("fa", all.forShared("de", state).first().code)
        // that of notes is offered even if it still has to be downloaded
        assertEquals(listOf("fa"), all.forShared(null, LanguagesState(selected = code("fa"))).map { it.code })
        assertTrue(all.forShared(null, LanguagesState(selected = null)).isEmpty())
    }
}

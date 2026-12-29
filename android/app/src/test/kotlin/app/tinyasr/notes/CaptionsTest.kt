package app.tinyasr.notes

import app.tinyasr.notes.captions.CaptionText
import app.tinyasr.notes.captions.TextSize
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.Words
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionsTest {
    private fun words(text: String) = text.split(' ').filter { it.isNotEmpty() }.map { Word(it, 0, 0) }

    private val CaptionText.read get() = shown.map { Words.text(it.words + it.open) }

    @Test
    fun `nothing is shown before something is said`() {
        assertTrue(CaptionText().isEmpty)
        assertTrue(CaptionText().open(emptyList()).settle(emptyList()).isEmpty)
    }

    @Test
    fun `open words are replaced until they are settled`() {
        val first = CaptionText().open(words("by milk"))
        assertEquals(listOf("by milk"), first.read)
        val second = first.open(words("Buy milk and"))
        assertEquals(listOf("Buy milk and"), second.read)
        val settled = second.settle(words("Buy milk"))
        assertEquals(listOf("Buy milk"), settled.read)
        assertEquals(listOf("Buy milk and bread"), settled.open(words("and bread")).read)
    }

    @Test
    fun `each sentence is a line`() {
        val text = CaptionText().settle(words("Where are you going today? I am going to the shop. Do you"))
        assertEquals(listOf("Where are you going today?", "I am going to the shop.", "Do you"), text.read)
        assertEquals(listOf("امروز کجا می‌روی رضا؟", "من"), CaptionText().settle(words("امروز کجا می‌روی رضا؟ من")).read)
    }

    @Test
    fun `an abbreviation at the start does not end a line`() {
        assertEquals(listOf("Dr. Smith is here."), CaptionText().settle(words("Dr. Smith is here.")).read)
    }

    @Test
    fun `what is said after a whole sentence begins a new line`() {
        val text = CaptionText().settle(words("I am going out."))
        assertEquals(listOf("I am going out.", "will you"), text.open(words("will you")).read)
        assertEquals(text.shown.first().id, text.open(words("will you")).shown.first().id)
    }

    @Test
    fun `a line without an end is cut`() {
        val text = CaptionText().settle(List(100) { Word("a", 0, 0) })
        assertEquals(listOf(40, 40, 20), text.shown.map { it.words.size })
    }

    @Test
    fun `a pause of the recognizer begins a line`() {
        val text = CaptionText().settle(words("so then") + Word("\n\n", 0, 0) + words("anyway"))
        assertEquals(listOf("so then", "anyway"), text.read)
    }

    @Test
    fun `lines keep their numbers when old ones go`() {
        var text = CaptionText()
        repeat(500) { text = text.settle(words("this is number $it.")) }
        assertEquals(CaptionText.MOST_LINES, text.shown.size)
        assertEquals("this is number 499.", text.read.last())
        val before = text.shown
        val after = text.settle(words("and one more line.")).shown
        assertEquals(before.drop(1).map { it.id }, after.dropLast(1).map { it.id })
        assertEquals(after.size, after.map { it.id }.toSet().size)
    }

    @Test
    fun `what is said after a stop does not go on in the same line`() {
        val stopped = CaptionText().settle(words("and then")).open(words("we we…")).end()
        assertEquals(listOf("and then we we…"), stopped.read)
        assertTrue(stopped.shown.last().open.isEmpty())
        assertEquals(listOf("and then we we…", "hello"), stopped.open(words("hello")).read)
        assertSame(stopped, stopped.end())
    }

    @Test
    fun `text gets larger and smaller within limits`() {
        val sizes = generateSequence(TextSize.of(0)) { it.larger }.toList()
        assertEquals(TextSize.entries, sizes)
        assertEquals(TextSize.entries.reversed(), generateSequence(TextSize.entries.last()) { it.smaller }.toList())
        assertTrue(sizes.zipWithNext().all { (a, b) -> a.sp < b.sp })
    }

    @Test
    fun `a stored size that no longer exists is the nearest one`() {
        assertEquals(TextSize.entries.last(), TextSize.of(1_000))
        assertEquals(TextSize.LARGE, TextSize.of(TextSize.LARGE.sp + 1))
        assertFalse(TextSize.of(-5).smaller != null)
    }
}

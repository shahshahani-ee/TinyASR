package app.tinyasr.notes

import app.tinyasr.notes.ask.NoteText
import app.tinyasr.notes.ask.Passages
import app.tinyasr.notes.engine.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PassagesTest {
    /** A word each second. */
    private fun note(id: Long, text: String, createdAt: Long = id, title: String? = null) =
        NoteText(id, createdAt, title, Passages.sentences(text.split(' ').mapIndexed { i, w -> Word(w, i * 100, i * 100 + 90) }))

    private fun chosen(question: String, notes: List<NoteText>, most: Int) = Passages.choose(question, notes, most).map { it.noteId }.distinct()

    @Test
    fun `sentences know when they were said`() {
        val sentences = note(1, "Hello Sara. I send it on Friday! Bye").sentences
        assertEquals(listOf("Hello Sara.", "I send it on Friday!", "Bye"), sentences.map { it.text })
        assertEquals(listOf(0L, 2_000L, 7_000L), sentences.map { it.atMs })
    }

    @Test
    fun `sentences end in other scripts and at new lines`() {
        val words = listOf(Word("سلام؟", 0, 10), Word("خوبی", 10, 20), Word("\n", 20, 20), Word("你好。", 20, 30), Word("再见", 30, 40, join = true))
        assertEquals(listOf("سلام؟", "خوبی", "你好。", "再见"), Passages.sentences(words).map { it.text })
    }

    @Test
    fun `text without full stops is cut into pieces`() {
        val sentences = note(1, List(500) { "word" }.joinToString(" ")).sentences
        assertTrue(sentences.size > 5)
        assertTrue(sentences.all { it.text.length <= 320 })
        assertEquals(500, sentences.sumOf { it.text.split(' ').size })
    }

    @Test
    fun `everything is taken when it fits, oldest first and numbered`() {
        val lines = Passages.choose("anything", listOf(note(2, "Two. More."), note(1, "One.")), most = 1_000)
        assertEquals(listOf("One.", "Two.", "More."), lines.map { it.text })
        assertEquals(listOf(1, 2, 3), lines.map { it.number })
    }

    @Test
    fun `an old note that fits the question comes before new ones`() {
        val others = (2L..40L).map { note(it, "The weather was nice and we went for a walk along the river number $it.") }
        val notes = others + note(1, "I promised Sara to send the contract.")
        assertTrue(1L in chosen("What did I promise Sara?", notes, most = 500))
    }

    @Test
    fun `a title counts too`() {
        val others = (2L..40L).map { note(it, "Something else entirely happened on this day number $it.") }
        assertTrue(1L in chosen("dentist?", others + note(1, "Tuesday at nine.", title = "Dentist"), most = 300))
    }

    @Test
    fun `room that is left goes to the newest notes`() {
        val notes = (1L..40L).map { note(it, "Nothing here fits the question asked, this is number $it.") }
        val ids = chosen("پروژه", notes, most = 300)
        assertTrue(40L in ids)
        assertFalse(1L in ids)
    }

    @Test
    fun `of a long note, the beginning and the end`() {
        val text = (1..200).joinToString(" ") { "Nothing fits in sentence $it." }
        val lines = Passages.choose("پروژه", listOf(note(1, text)), most = 2_500).map { it.text }
        assertTrue("Nothing fits in sentence 1." in lines)
        assertTrue("Nothing fits in sentence 200." in lines)
        assertFalse("Nothing fits in sentence 100." in lines)
    }

    @Test
    fun `never more than asked for`() {
        val notes = (1L..40L).map { note(it, "Sara said that the contract of Sara is number $it. ".repeat(20).trim()) }
        val lines = Passages.choose("Sara contract", notes, most = 2_000)
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.sumOf { it.text.length } <= 2_000)
    }

    @Test
    fun `finds the place in a long note`() {
        val filler = (1..400).joinToString(" ") { "We talked about topic $it for some time." }
        val lines = Passages.choose("When is the plumber coming?", listOf(note(1, "$filler The plumber comes on Monday. $filler")), most = 3_000)
        assertTrue(lines.any { "plumber" in it.text })
    }

    @Test
    fun `Persian is found in either way of writing it`() {
        val others = (2L..40L).map { note(it, "امروز هوا خوب بود و رفتیم کنار رودخانه شماره $it.") }
        assertTrue(1L in chosen("كتاب‌هاي علي کجاست؟", others + note(1, "کتابهای علی روی میز است."), most = 300))
    }

    @Test
    fun `languages without spaces are searched too`() {
        val others = (2L..40L).map { note(it, "今天天气很好我们去河边散步$it。") }
        assertTrue(1L in chosen("合同什么时候寄？", others + note(1, "星期五我把合同寄给她。"), most = 100))
    }

    @Test
    fun `no notes, no lines`() = assertTrue(Passages.choose("a", emptyList(), 100).isEmpty())
}

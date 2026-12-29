package app.tinyasr.notes

import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.Words
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WordsTest {
    private val hello = listOf(Word("Hello", 0, 50), Word("big", 60, 80), Word("world.", 90, 130), Word("\n\n", 130, 130), Word("Bye.", 200, 240))

    @Test
    fun `reads what the library writes`() {
        assertEquals(listOf(Word("Hello,", 50, 91), Word("\n\n", 100, 100, true)), Words.decode("Hello,\t50\t91\t0\n\\n\\n\t100\t100\t1\n"))
        val odd = listOf(Word("a\tb\\n", 1, 2), Word("\\", 3, 4, true))
        assertEquals(odd, Words.decode(Words.encode(odd)))
        assertTrue(Words.decode("").isEmpty())
    }

    @Test
    fun `puts spaces only between words`() {
        assertEquals("Hello big world.\n\nBye.", Words.text(hello))
        assertEquals("你好", Words.text(listOf(Word("你", 0, 1), Word("好", 1, 2, join = true))))
        val text = Words.text(hello)
        for (p in Words.place(hello)) assertEquals(p.word.text, text.substring(p.from, p.to))
    }

    @Test
    fun `splits paragraphs`() {
        assertEquals(listOf(3, 1), Words.paragraphs(hello).map { it.size })
        assertTrue(Words.paragraphs(emptyList()).isEmpty())
    }

    private fun reworded(text: String): List<Word> {
        val words = Words.reword(hello, text)
        assertEquals(text, Words.text(words))
        assertTrue("times in order: $words", words.zipWithNext().all { (a, b) -> a.start <= b.start && a.start <= a.end })
        return words
    }

    @Test
    fun `an unchanged text keeps everything`() = assertEquals(hello, Words.reword(hello, "Hello big world.\n\nBye."))

    @Test
    fun `a replaced word takes the time of the old one`() {
        val words = reworded("Hello small world.\n\nBye.")
        assertEquals(Word("small", 60, 80), words[1])
        assertEquals(hello - hello[1], words - words[1])
    }

    @Test
    fun `two words for one share its time`() {
        val words = reworded("Hello so huge world.\n\nBye.")
        assertEquals(listOf(Word("so", 60, 70), Word("huge", 70, 80)), words.subList(1, 3))
    }

    @Test
    fun `changes at the edges and inside words`() {
        for (text in listOf(
            "Hi big world.\n\nBye.", "Hellos big world.\n\nBye.", "Hello bigworld.\n\nBye.", "Hello big world.\n\nBye. Again", "Oh, Hello big world.\n\nBye.",
            "Hello big world. Bye.", "Hello big\nworld.\n\nBye.", "Hello big world.\n\nBy", "big world.\n\nBye.", "Bye.", "New", "",
        )) reworded(text)
        assertEquals("Bye.", reworded("Hi big world.\n\nBye.").last().text)
        assertEquals(200, reworded("Hi big world.\n\nBye.").last().start)
    }

    @Test
    fun `text written without spaces stays so`() {
        val words = listOf(Word("今", 0, 10), Word("天", 10, 20, true), Word("好", 20, 30, true))
        val changed = Words.reword(words, "今日好")
        assertEquals("今日好", Words.text(changed))
        assertEquals(20, changed.last().start)
        assertEquals("今 天好", Words.text(Words.reword(words, "今 天好")))
    }

    @Test
    fun `text can be written where there was none`() = assertEquals("Now typed", Words.text(Words.reword(emptyList(), "Now typed")))
}

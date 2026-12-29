package app.tinyasr.notes

import app.tinyasr.notes.note.Titles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitlesTest {
    @Test
    fun `is the first sentence`() {
        assertEquals("Buy milk", Titles.from("Buy milk. And bread."))
        assertEquals("Version 2.5 is out", Titles.from("Version 2.5 is out! Nice"))
        assertEquals("今天很冷", Titles.from("今天很冷。明天也是。"))
        assertEquals("no end", Titles.from("  no end"))
    }

    @Test
    fun `is cut between words`() {
        val title = Titles.from("word ".repeat(40))!!
        assertTrue(title, title.length <= 61 && title.endsWith("word…"))
    }

    @Test
    fun `the rest starts with a word in any script`() {
        fun rest(text: String) = Titles.rest(text, Titles.from(text)!!)
        assertEquals("نفهمیدی‌ها؟ با اینا.", rest("خیلی حاضرم چی شد؟ نفهمیدی‌ها؟ با اینا."))
        assertEquals("And bread.", rest("Buy milk?! And bread."))
        assertEquals("“Yes,” they said.", rest("Is it? “Yes,” they said."))
        assertEquals("明天也是。", rest("今天很冷。明天也是。"))
        assertEquals("", rest("Only this."))
    }

    @Test
    fun `is missing without text`() = assertNull(Titles.from(" \n"))
}

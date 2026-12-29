package app.tinyasr.notes

import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.keyboard.Field
import app.tinyasr.notes.keyboard.Typing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypingTest {
    /** A text field with the cursor behind [text] + [composing]. */
    private class FakeField(var text: String = "", private val tells: Boolean = true, private val says: String? = null) : Field {
        var composing = ""
        val all get() = text + composing

        override fun before(length: Int) = says ?: if (tells) all.takeLast(length) else null

        override fun compose(text: String) {
            composing = text
        }

        override fun commit(text: String) {
            this.text += text
            composing = ""
        }

        override fun keep() = commit(composing)
    }

    private fun words(text: String) = text.split(' ').filter { it.isNotEmpty() }.map { Word(it, 0, 0) }

    @Test
    fun `open words change until they are settled`() {
        val field = FakeField()
        val typing = Typing(field)
        typing.open(words("by milk"))
        assertEquals("by milk", field.all)
        typing.open(words("Buy milk and"))
        assertEquals("Buy milk and", field.all)
        typing.settled(words("Buy milk."))
        typing.open(words("And bread"))
        assertEquals("Buy milk." to " And bread", field.text to field.composing)
        typing.settled(words("And bread."))
        typing.open(emptyList())
        assertEquals("Buy milk. And bread.", field.text)
    }

    @Test
    fun `is set apart from what is there only where needed`() {
        fun after(before: String, spoken: Word) = FakeField(before).also { Typing(it).settled(listOf(spoken)) }.text
        assertEquals("سلام خوبی؟", after("سلام", Word("خوبی؟", 0, 0)))
        assertEquals("Hi there", after("Hi ", Word("there", 0, 0)))
        assertEquals("Hi\nthere", after("Hi\n", Word("there", 0, 0)))
        assertEquals("(there", after("(", Word("there", 0, 0)))
        assertEquals("今天冷", after("今天", Word("冷", 0, 0)))
        assertEquals("Hi, you", FakeField("Hi").also { Typing(it).settled(words(", you")) }.text)
    }

    @Test
    fun `paragraphs become one line`() {
        val field = FakeField()
        Typing(field).settled(words("One.") + Word("\n\n", 0, 0) + words("Two."))
        assertEquals("One. Two.", field.text)
    }

    @Test
    fun `stops when the text was sent or the cursor moved`() {
        val field = FakeField()
        val typing = Typing(field)
        typing.open(words("On my way"))
        field.text = ""
        field.composing = ""
        assertFalse(typing.open(words("On my way home")))
        assertEquals("", field.all)
    }

    @Test
    fun `goes on in a new message when nothing was open`() {
        val field = FakeField()
        val typing = Typing(field)
        typing.settled(words("On my way."))
        field.text = ""
        assertTrue(typing.open(words("See you")))
        assertEquals("See you", field.all)
    }

    @Test
    fun `fields that say nothing or change spaces are typed into as well`() {
        val silent = FakeField(tells = false)
        Typing(silent).run {
            assertTrue(open(words("a b")))
            assertTrue(settled(words("a b.")))
        }
        assertEquals("a b.", silent.text)

        val web = FakeField()
        val typing = Typing(web)
        typing.open(words("a b"))
        web.composing = "A\u00A0b"
        assertTrue(typing.settled(words("a b.")))
    }

    @Test
    fun `stops when another field or place is typed into`() {
        val field = FakeField()
        val typing = Typing(field)
        typing.settled(words("On my way."))
        field.text = "Something else"
        assertFalse(typing.open(words("See you")))
        assertEquals("Something else", field.all)
    }

    @Test
    fun `a field that always seems empty is typed into to the end`() {
        val field = FakeField(says = "")
        Typing(field).run {
            assertTrue(open(words("ls")))
            assertTrue(open(words("ls -l")))
            assertTrue(settled(words("ls -l")))
        }
        assertEquals("ls -l", field.text)
    }

    @Test
    fun `Chinese sentences follow each other without a space`() {
        val field = FakeField("天气很好。")
        Typing(field).settled(listOf(Word("我", 0, 0), Word("们", 0, 0, join = true)))
        assertEquals("天气很好。我们", field.text)
    }

    @Test
    fun `searches have no full stop`() {
        val field = FakeField()
        Typing(field, plain = true).settled(words("Weather in London."))
        assertEquals("Weather in London", field.text)
        val question = FakeField()
        Typing(question, plain = true).settled(words("Where is it?"))
        assertEquals("Where is it?", question.text)
    }

    @Test
    fun `dots that expect more are not kept`() {
        val field = FakeField()
        Typing(field).run {
            open(words("I think..."))
            settle()
        }
        assertEquals("I think", field.text)
    }
}

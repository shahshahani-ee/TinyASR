package app.tinyasr.notes

import app.tinyasr.notes.audio.Mic
import app.tinyasr.notes.engine.EngineException
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.WordSink
import app.tinyasr.notes.engine.Words
import app.tinyasr.notes.keyboard.Dictation
import app.tinyasr.notes.keyboard.DictationProblem
import app.tinyasr.notes.keyboard.Field
import app.tinyasr.notes.keyboard.Interpreter
import app.tinyasr.notes.keyboard.Typed
import app.tinyasr.notes.keyboard.Typing
import app.tinyasr.notes.keyboard.typed
import app.tinyasr.notes.language.Catalog
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.translate.TranslationCatalog
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InterpreterTest {
    private class FakeField(var text: String = "") : Field {
        var composing = ""
        val all get() = text + composing

        override fun before(length: Int) = all.takeLast(length)

        override fun compose(text: String) {
            composing = text
        }

        override fun commit(text: String) {
            this.text += text
            composing = ""
        }

        override fun keep() = commit(composing)
    }

    private val field = FakeField()
    private val asked = mutableListOf<String>()

    private fun interpreter(plain: Boolean = false, translate: suspend (String) -> String = { it.uppercase() }) =
        Interpreter(field, Typing(field, plain)) {
            asked += it
            translate(it)
        }

    private fun words(text: String) = text.split(' ').filter { it.isNotEmpty() }.map { Word(it, 0, 0) }

    @Test
    fun `whole sentences are typed for good, the present one can change`() = runBlocking {
        val interpreter = interpreter()
        interpreter.open(words("the meeting has"))
        assertTrue(interpreter.work(last = false))
        assertEquals("" to "THE MEETING HAS", field.text to field.composing)
        interpreter.settled(words("The meeting has moved. Sara"))
        interpreter.open(words("brings"))
        assertTrue(interpreter.work(last = false))
        assertEquals("THE MEETING HAS MOVED." to " SARA BRINGS", field.text to field.composing)
        interpreter.settled(words("brings the contract"))
        interpreter.open(emptyList())
        assertTrue(interpreter.work(last = true))
        interpreter.settle()
        assertEquals("THE MEETING HAS MOVED. SARA BRINGS THE CONTRACT", field.text)
        assertEquals("", field.composing)
    }

    @Test
    fun `nothing is translated twice, or while its words are on their way`() = runBlocking {
        val interpreter = interpreter()
        interpreter.open(words("on my way"))
        repeat(2) { interpreter.work(last = false) }
        interpreter.settled(words("On my"))
        interpreter.work(last = false)
        assertEquals(listOf("on my way"), asked)
        assertEquals("ON MY WAY", field.composing)
    }

    @Test
    fun `stops when the text was sent during the translation`() = runBlocking {
        val interpreter =
            interpreter {
                if (it.startsWith("Second")) {
                    field.text = "Something else"
                }
                it
            }
        interpreter.settled(words("First of all this. Second comes that here."))
        assertFalse(interpreter.work(last = false))
        assertEquals("Something else", field.all)
    }

    @Test
    fun `a sentence of a message that was sent is not typed into the next one`() = runBlocking {
        val interpreter =
            interpreter {
                if (it.startsWith("Second")) field.text = ""
                it
            }
        interpreter.settled(words("First of all this. Second comes that here."))
        assertFalse(interpreter.work(last = false))
        assertEquals("", field.all)
    }

    @Test
    fun `nothing is typed after the end`() = runBlocking {
        lateinit var interpreter: Interpreter
        interpreter =
            interpreter {
                interpreter.settle()
                it
            }
        interpreter.open(words("on my way"))
        assertFalse(interpreter.work(last = false))
        assertEquals("", field.all)
        assertFalse(interpreter.open(words("on my way home")))
    }

    @Test
    fun `searches have no full stop, and dots that expect more are not translated`() = runBlocking {
        interpreter(plain = true).run {
            settled(words("Weather in London."))
            work(last = true)
        }
        assertEquals("WEATHER IN LONDON", field.text)
        interpreter().run {
            open(words("I think…"))
            work(last = true)
        }
        assertEquals("I think", asked.last())
    }

    @Test
    fun `a translation of nothing takes its preview away`() = runBlocking {
        var answer = "HM"
        interpreter { answer }.run {
            open(words("hm"))
            work(last = false)
            answer = " "
            settled(words("hm."))
            assertTrue(work(last = true))
        }
        assertEquals("", field.all)
    }

    @Test
    fun `is typed as spoken if it is the same language or none is wanted`() {
        val catalog = TranslationCatalog.parse(File("src/main/assets/translation.json").readText())
        assertEquals(Typed.AsSpoken, catalog.typed("en", null))
        assertEquals(Typed.AsSpoken, catalog.typed("de", "de"))
        assertEquals("de", (catalog.typed("en", "de") as Typed.Translated).direction.to.code)
        assertTrue(catalog.typed("ku-Sorani", "de") is Typed.Impossible)
    }

    /** Silence, as long as it is wanted. */
    private class SilentMic : Mic {
        override fun start() = Unit

        override fun stop() = Unit

        override fun read(block: ShortArray) = Thread.sleep(5)

        override fun release() = Unit
    }

    private val english: Language = Catalog.parse(File("../../speech/assets/catalog.json").readText()).languages.first { it.code == "en" }

    /** Hears [said] at once, and then waits until the microphone is off. */
    private fun CoroutineScope.dictation(said: String) =
        Dictation(this, hear = { _, _, source, sink: WordSink ->
            sink.onCommit(Words.encode(words(said)))
            while (source.next() != null) Unit
        }) { SilentMic() }

    @Test
    fun `a message is only sent when its last words are translated`() = runBlocking {
        val dictation = dictation("On my way home")
        val translated = CompletableDeferred<Unit>()
        var sent: String? = null
        dictation.start("", english, interpreter { translated.await(); it.uppercase() })
        dictation.stop { sent = field.all }
        withTimeout(5_000) { while (asked.isEmpty()) yield() }
        assertNull(sent)
        translated.complete(Unit)
        withTimeout(5_000) { dictation.state.first { it == null } }
        yield()
        assertEquals("ON MY WAY HOME", sent)
    }

    @Test
    fun `a failed translation ends it, and sends nothing`() = runBlocking {
        val dictation = dictation("The meeting has moved.")
        var sent = false
        dictation.start("", english, interpreter { throw EngineException("broken") })
        dictation.stop { sent = true }
        withTimeout(5_000) { dictation.problem.first { it != null } }
        assertEquals(DictationProblem.NOT_TRANSLATED, dictation.problem.value)
        yield()
        assertFalse(sent)
        assertNull(dictation.state.value)
    }

    @Test
    fun `cancelling during a translation leaves what is there`() = runBlocking {
        val dictation = dictation("The meeting has moved.")
        val translated = CompletableDeferred<Unit>()
        field.text = "Hi"
        dictation.start("", english, interpreter { translated.await(); it })
        withTimeout(5_000) { while (asked.isEmpty()) yield() }
        dictation.cancel()
        translated.complete(Unit)
        assertNull(dictation.state.value)
        repeat(20) { yield() }
        assertEquals("Hi", field.all)
    }
}

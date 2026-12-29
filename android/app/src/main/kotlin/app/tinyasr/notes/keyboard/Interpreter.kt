package app.tinyasr.notes.keyboard

import app.tinyasr.notes.captions.CaptionLine
import app.tinyasr.notes.captions.CaptionText
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.Words
import kotlinx.coroutines.delay

/**
 * Hands on to [typing], which types into [field], what is said in another language, sentence by sentence: only a whole one can be translated well.
 * The one still being spoken is shown as far as it goes, and may change altogether.
 */
class Interpreter(private val field: Field, private val typing: Listener, private val translate: suspend (String) -> String) : Listener {
    private var text = CaptionText()

    /** The last sentence that was typed for good. */
    private var typed = 0L

    /** What was said of the next one, as far as its translation is shown. */
    private var shown = ""

    /** Open words were taken back to come again, final or not. */
    private var incomplete = false
    private var over = false

    override fun settled(words: List<Word>): Boolean {
        text = text.settle(words)
        incomplete = true
        return !over
    }

    override fun open(words: List<Word>): Boolean {
        text = text.open(words)
        incomplete = false
        return !over
    }

    override suspend fun work(last: Boolean): Boolean {
        if (last) text = text.end()
        for (line in text.shown) {
            if (!line.ended || line.id <= typed) continue
            // dots only say that more is expected
            val said = if (last) line.said.removeSuffix("…").removeSuffix("...") else line.said
            if (!type(said, typing::settled)) return false
            typed = line.id
            shown = ""
        }
        return last || incomplete || preview()
    }

    private suspend fun preview(): Boolean {
        val said = text.shown.lastOrNull()?.takeIf { it.id > typed }?.said.orEmpty()
        if (said == shown) return !over
        if (!type(said, typing::open)) return false
        shown = said
        // it changes with every word: not each of them is worth the battery
        delay(PAUSE_MS)
        return !over
    }

    private suspend fun type(said: String, how: (List<Word>) -> Boolean): Boolean {
        val filled = !field.before(1).isNullOrEmpty()
        val translated = if (said.isBlank()) "" else translate(said).trim().replace(SPACES, " ")
        // sent in the meantime: this doesn't belong into the next message
        if (over || (filled && field.before(1)?.isEmpty() == true)) return false
        // a sentence that comes to nothing must not leave its preview behind
        return if (translated.isEmpty()) typing.open(emptyList()) else how(listOf(Word(translated, 0, 0)))
    }

    /** What isn't translated by now is left out. */
    override fun settle() {
        over = true
        typing.settle()
    }

    private val CaptionLine.said get() = Words.text(words + open)

    private companion object {
        const val PAUSE_MS = 500L
        val SPACES = Regex("""\s+""")
    }
}

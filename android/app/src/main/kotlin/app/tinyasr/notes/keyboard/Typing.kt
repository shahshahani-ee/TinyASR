package app.tinyasr.notes.keyboard

import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.Words

/** The text field of some app, at its cursor. */
interface Field {
    /** Up to [length] characters before the cursor; null if the app doesn't tell. */
    fun before(length: Int): CharSequence?

    /** Shows [text] as not final, in place of what was shown so before. */
    fun compose(text: String)

    /** Types [text] for good, in place of what [compose] showed. */
    fun commit(text: String)

    /** Makes what [compose] showed final as it is. */
    fun keep()
}

/**
 * Types spoken words into a [field]: final ones for good, newer ones so that they can still change. The field belongs
 * to somebody else, who may send the text, move the cursor or go to another field at any moment. Then the words typed
 * last are no longer before the cursor, and [settled] and [open] return false: going on would type words a second time
 * or in the wrong place. Only an empty field is fine while nothing is open: the text was sent, and the next one begins.
 *
 * [plain]: for searches and addresses, where a sentence doesn't end in a full stop.
 */
class Typing(private val field: Field, private val plain: Boolean = false) : Listener {
    private var shown = ""
    private var lead = ""

    /** The end of what was typed for good. */
    private var typed = ""

    /** The field takes text but doesn't tell what is in it (terminals, games). */
    private var blind: Boolean? = null

    override fun settled(words: List<Word>): Boolean {
        if (!intact()) return false
        val spoken = words.filterNot { it.isBreak }
        if (spoken.isEmpty()) return true
        val text = Words.text(spoken)
        if (shown.isEmpty()) lead = leadFor(spoken.first())
        val final = lead + if (plain) text.trimEnd(*FULL_STOPS) else text
        field.commit(final)
        typed = final.takeLast(TAIL)
        shown = ""
        return true
    }

    override fun open(words: List<Word>): Boolean {
        if (!intact()) return false
        val spoken = words.filterNot { it.isBreak }
        if (shown.isEmpty()) {
            if (spoken.isEmpty()) return true
            lead = leadFor(spoken.first())
        }
        val text = if (spoken.isEmpty()) "" else lead + Words.text(spoken)
        if (text != shown) field.compose(text)
        shown = text
        if (blind == null && text.isNotEmpty()) blind = field.before(text.length)?.isEmpty() ?: true
        return true
    }

    /** Leaves what is there as it is; nothing more comes. */
    override fun settle() {
        if (shown.isNotEmpty() && intact()) {
            // dots only say that more is expected
            val text = shown.trimEnd('…', '.')
            if (text != shown && (shown.endsWith("…") || shown.endsWith("..."))) field.compose(text)
            field.keep()
        }
        shown = ""
    }

    private fun intact(): Boolean {
        val expected = shown.ifEmpty { typed }
        if (expected.isEmpty() || blind == true) return true
        val there = field.before(expected.length) ?: return true
        if (even(there) == even(expected) || (shown.isEmpty() && there.isEmpty())) return true
        shown = ""
        field.keep()
        return false
    }

    /** Some fields change spaces (no-break ones in web pages) or capitals. */
    private fun even(text: CharSequence) = text.map { if (it.isWhitespace() || it == '\u00A0') ' ' else it.lowercaseChar() }

    /** The space between what is there and [first]. */
    private fun leadFor(first: Word): String {
        val last = field.before(1)?.lastOrNull() ?: return ""
        val next = first.text.first()
        val together = first.join || last.isWhitespace() || last in OPENING || next in CLOSING || (dense(last) && dense(next))
        return if (together) "" else " "
    }

    /** Written without spaces: Chinese, Japanese and their marks. */
    private fun dense(c: Char) = Character.isIdeographic(c.code) || c in '\u3000'..'\u30FF' || c in '\uFF00'..'\uFFEF'

    private companion object {
        const val TAIL = 20
        val FULL_STOPS = charArrayOf('.', '。', '।', '۔', '…')
        const val OPENING = "([{<«„“‘¿¡「『/@#\u200C\u00A0"
        const val CLOSING = ".,!?;:)]}»”’…،؛؟。、！？」』।"
    }
}

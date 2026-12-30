package app.tinyasr.notes.captions

import app.tinyasr.notes.engine.Words
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/** [said] in another language. */
data class TranslatedLine(val said: String, val text: String)

/** Translates captions as they come, the newest first: what was said a while ago can wait. */
class CaptionTranslator(private val translate: suspend (String) -> String) {
    private val _lines = MutableStateFlow<Map<Long, TranslatedLine>>(emptyMap())

    /** By the number of the line. That of a line still being spoken may be a little behind. */
    val lines: StateFlow<Map<Long, TranslatedLine>> = _lines.asStateFlow()

    /** Can be called again later, and then keeps what is translated. Goes on until it is cancelled, or [translate] throws. [text] gives its present state at once, as a StateFlow does. */
    suspend fun follow(text: Flow<CaptionText>) {
        while (true) {
            val now = text.first { waiting(it) != null }
            val line = waiting(now) ?: continue
            val said = line.said
            val translated = TranslatedLine(said, translate(said))
            val shown = now.shown.mapTo(mutableSetOf()) { it.id }
            _lines.value = _lines.value.filterKeys { it in shown } + (line.id to translated)
            // it changes with every word: not each of them is worth the battery
            if (!line.ended) delay(PAUSE_MS)
        }
    }

    private fun waiting(text: CaptionText): CaptionLine? = text.shown.takeLast(NEWEST).lastOrNull { _lines.value[it.id]?.said != it.said }

    private val CaptionLine.said get() = Words.text(words + open)

    companion object {
        const val PAUSE_MS = 800L

        /** Earlier lines stay as they were said: translating them all at once would keep the phone from listening. */
        const val NEWEST = 20
    }
}

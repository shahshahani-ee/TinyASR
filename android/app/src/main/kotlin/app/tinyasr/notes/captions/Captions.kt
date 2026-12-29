package app.tinyasr.notes.captions

import app.tinyasr.notes.audio.Mic
import app.tinyasr.notes.audio.SAMPLE_RATE
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.keyboard.Dictation
import app.tinyasr.notes.keyboard.Hear
import app.tinyasr.notes.keyboard.Listener
import app.tinyasr.notes.keyboard.Patience
import app.tinyasr.notes.language.Language
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Writes down what is said. It listens from [appear] to [disappear], until somebody pauses it. Neither
 * the sound nor the words are stored. Use from the main thread.
 */
class Captions(scope: CoroutineScope, hear: Hear = Dictation.NATIVE, openMic: (onSilenced: (Boolean) -> Unit) -> Mic) {
    private val dictation = Dictation(scope, PATIENCE, hear, openMic)
    val state = dictation.state
    val problem = dictation.problem

    private val _text = MutableStateFlow(CaptionText())
    val text: StateFlow<CaptionText> = _text.asStateFlow()

    /** By somebody, or because it ended by itself: only a tap goes on. */
    var paused = false

    private var disappearing = false

    private val listener =
        object : Listener {
            override fun settled(words: List<Word>) = change { it.settle(words) }

            override fun open(words: List<Word>) = change { it.open(words) }

            override fun settle() {
                change { it.end() }
                if (!disappearing) paused = true
            }

            private fun change(how: (CaptionText) -> CaptionText): Boolean {
                _text.update(how)
                return true
            }
        }

    /** Somebody looks at it. Goes on listening unless somebody paused it. */
    fun appear(model: String, language: Language) {
        if (!paused) dictation.start(model, language, listener)
    }

    /** Nobody reads any more. */
    fun disappear() {
        disappearing = true
        dictation.cancel()
        disappearing = false
    }

    /** Begins anew the next time. */
    fun forget() {
        _text.value = CaptionText()
        paused = false
        dictation.forgetProblem()
    }

    fun resume(model: String, language: Language) {
        paused = false
        dictation.start(model, language, listener)
    }

    /** The last words still come. */
    fun pause() {
        paused = true
        dictation.stop()
    }

    private companion object {
        /** People may be silent for a while, and captions that are far behind are of no use. */
        val PATIENCE = Patience(longestSilence = 15L * 60 * SAMPLE_RATE, blocksBehind = 150, skips = true)
    }
}

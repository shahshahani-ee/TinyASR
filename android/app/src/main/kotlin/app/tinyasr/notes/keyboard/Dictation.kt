package app.tinyasr.notes.keyboard

import android.util.Log
import app.tinyasr.notes.TAG
import app.tinyasr.notes.audio.Mic
import app.tinyasr.notes.audio.SAMPLE_RATE
import app.tinyasr.notes.engine.AudioSource
import app.tinyasr.notes.engine.EngineException
import app.tinyasr.notes.engine.Native
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.WordSink
import app.tinyasr.notes.engine.Words
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.record.Recorder
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the keyboard is hearing. */
data class Dictating(
    val language: Language,
    /** Sound arrives; what is said before that is lost. */
    val hearing: Boolean = false,
    /** The microphone is off, and the last words are being typed. */
    val finishing: Boolean = false,
    /** Another app has the microphone: only silence arrives. */
    val silenced: Boolean = false,
    /** Loudness of the last moments, 0..1, newest last. */
    val levels: List<Float> = emptyList(),
)

enum class DictationProblem { NO_MICROPHONE, FAILED }

/** Types what is said, one dictation at a time. Nothing that is heard is stored. Use from the main thread. */
class Dictation(private val scope: CoroutineScope, private val openMic: (onSilenced: (Boolean) -> Unit) -> Mic) {
    private val _state = MutableStateFlow<Dictating?>(null)
    val state: StateFlow<Dictating?> = _state.asStateFlow()

    private val _problem = MutableStateFlow<DictationProblem?>(null)

    /** Why the last dictation ended, if not by itself; until the next one starts. */
    val problem: StateFlow<DictationProblem?> = _problem.asStateFlow()

    private var current: Run? = null

    fun start(model: String, language: Language, typing: Typing) {
        if (current != null) return
        _problem.value = null
        _state.value = Dictating(language)
        val run = Run(model, language.code, typing)
        current = run
        scope.launch { run.go() }
    }

    /** Stops listening; the last words are still typed, and then [afterwards] happens. */
    fun stop(afterwards: () -> Unit = {}) {
        val run = current ?: return afterwards()
        run.afterwards = afterwards
        run.stopping = true
        run.change { it.copy(finishing = true) }
    }

    /** Ends at once; what has been typed stays. */
    fun cancel() = current?.cancel() ?: Unit

    private sealed interface Heard {
        class Settled(val words: List<Word>) : Heard

        class Open(val words: List<Word>) : Heard
    }

    private inner class Run(val model: String, val language: String, val typing: Typing) {
        @Volatile var stopping = false
        @Volatile var cancelled = false

        /** When the last word came, in samples. */
        @Volatile private var lastWordAt = 0L
        @Volatile private var samples = 0L
        var afterwards: () -> Unit = {}
        private val queue = LinkedBlockingQueue<ShortArray>(LONGEST_QUEUE)
        private val heard = Channel<Heard>(Channel.UNLIMITED)

        /** Threads of a dictation that is over have nothing more to say. */
        fun change(how: (Dictating) -> Dictating) = _state.update { if (cancelled) it else it?.let(how) }

        fun cancel() {
            cancelled = true
            stopping = true
            typing.settle()
            end()
        }

        private fun end() {
            if (current !== this) return
            current = null
            _state.value = null
        }

        suspend fun go() {
            var problem: DictationProblem? = null
            coroutineScope {
                launch(Dispatchers.IO) {
                    val microphone = capture()
                    if (!microphone) problem = DictationProblem.NO_MICROPHONE
                    change { it.copy(finishing = true) }
                    queue.put(END)
                }
                launch(Dispatchers.Default) {
                    if (!listen()) problem = DictationProblem.FAILED
                    heard.close()
                }
                for (words in heard) {
                    if (cancelled) continue
                    val typed =
                        when (words) {
                            is Heard.Settled -> typing.settled(words.words)
                            is Heard.Open -> typing.open(words.words)
                        }
                    if (!typed) cancel()
                }
            }
            if (cancelled) return
            typing.settle()
            _problem.value = problem
            end()
            // words are missing after a failure: a message should not be sent like that
            if (problem != DictationProblem.FAILED) afterwards()
        }

        /** Whether the microphone worked to the end. */
        private fun capture(): Boolean {
            var mic: Mic? = null
            try {
                mic = openMic { silenced -> change { it.copy(silenced = silenced) } }
                mic.start()
                while (!stopping && samples - lastWordAt < LONGEST_SILENCE) {
                    val block = ShortArray(BLOCK)
                    mic.read(block)
                    if (!queue.offer(block)) return true // hopelessly behind: at least the rest is typed
                    samples += block.size
                    val level = Recorder.loudness(block)
                    change { it.copy(hearing = true, levels = (it.levels + level).takeLast(LEVELS)) }
                }
                return true
            } catch (e: IOException) {
                Log.w(TAG, "dictation without microphone", e)
            } catch (e: IllegalStateException) { // AudioRecord
                Log.w(TAG, "dictation without microphone", e)
            } finally {
                mic?.release()
            }
            return cancelled
        }

        /** Whether everything was heard to the end. */
        private fun listen(): Boolean {
            val source =
                object : AudioSource {
                    override fun next(): ShortArray? {
                        val block = queue.take()
                        if (cancelled) throw CancellationException("dictation cancelled")
                        return block.takeIf { it !== END }
                    }
                }
            val sink =
                object : WordSink {
                    override fun onCommit(words: String) = tell(Heard.Settled(Words.decode(words)), words)

                    override fun onPartial(words: String) = tell(Heard.Open(Words.decode(words)), words)

                    private fun tell(what: Heard, words: String) {
                        if (words.isNotEmpty()) lastWordAt = samples
                        heard.trySend(what)
                    }
                }
            return try {
                Native.listen(model, language, source, sink)
                true
            } catch (_: CancellationException) {
                true
            } catch (e: EngineException) {
                Log.e(TAG, "dictation failed", e)
                stopping = true
                queue.clear() // nobody takes from it any more
                cancelled
            }
        }
    }

    private companion object {
        /** A tenth of a second at a time. */
        const val BLOCK = SAMPLE_RATE / 10

        /** A minute that recognition may be behind. */
        const val LONGEST_QUEUE = 600
        const val LEVELS = 64

        /** A forgotten dictation must not listen for ever. */
        const val LONGEST_SILENCE = 30L * SAMPLE_RATE
        val END = ShortArray(0)
    }
}

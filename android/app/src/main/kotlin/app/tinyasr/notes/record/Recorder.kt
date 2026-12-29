package app.tinyasr.notes.record

import android.database.sqlite.SQLiteException
import android.util.Log
import app.tinyasr.notes.TAG
import app.tinyasr.notes.audio.AacWriter
import app.tinyasr.notes.audio.Mic
import app.tinyasr.notes.audio.SAMPLE_RATE
import app.tinyasr.notes.engine.AudioSource
import app.tinyasr.notes.engine.EngineException
import app.tinyasr.notes.engine.Native
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.WordSink
import app.tinyasr.notes.engine.Words
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.language.Languages
import app.tinyasr.notes.note.NoteRepository
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Phase { RECORDING, PAUSED, FINISHING }

/** A recording being made. [settled] words are final; [open] ones may still change. */
data class Recording(
    val noteId: Long,
    val language: Language,
    val phase: Phase = Phase.RECORDING,
    val elapsedMs: Long = 0,
    val settled: List<Word> = emptyList(),
    val open: List<Word> = emptyList(),
    /** Another app has the microphone: only silence arrives. */
    val silenced: Boolean = false,
    /** The words can't be shown while speaking; they are written down afterwards. */
    val wordsLater: Boolean = false,
    /** Loudness of the last moments, 0..1, newest last. */
    val levels: List<Float> = emptyList(),
)

/** How the last recording ended, until somebody has looked at it. */
sealed interface Ending {
    /** [early]: why it ended by itself, if it did. */
    data class Saved(val noteId: Long, val early: Early?) : Ending

    data object NoMicrophone : Ending

    /** The note could not be stored; what was recorded is rescued at the next start of the app. */
    data object NotStored : Ending
}

enum class Early { FAILED, NO_SPACE, LONGEST }

/**
 * Records one note at a time: the microphone goes to a file and, at the same time, to the recognizer. The file comes
 * first: if recognition fails or can't keep up, the note is written down from the file afterwards.
 * Use from the main thread.
 */
class Recorder(
    private val notes: NoteRepository,
    private val languages: Languages,
    private val transcriber: Transcriber,
    private val scope: CoroutineScope,
    private val openMic: (onSilenced: (Boolean) -> Unit) -> Mic,
) {
    private val _state = MutableStateFlow<Recording?>(null)
    val state: StateFlow<Recording?> = _state.asStateFlow()

    private val _ending = MutableStateFlow<Ending?>(null)
    val ending: StateFlow<Ending?> = _ending.asStateFlow()

    /** From [start] until everything is stored; also covers the moment before [state] has something to show. */
    private var busy = false

    @Volatile private var paused = false

    @Volatile private var stopping = false

    @Volatile private var discarding = false

    fun start(language: Language) {
        if (busy) return
        busy = true
        paused = false
        stopping = false
        discarding = false
        _ending.value = null
        scope.launch {
            try {
                record(language)
            } catch (e: SQLiteException) { // no space
                Log.e(TAG, "note not stored", e)
                _ending.value = Ending.NotStored
            } finally {
                _state.value = null
                busy = false
            }
        }
    }

    fun pause() {
        if (_state.value?.phase != Phase.RECORDING) return
        paused = true
        change { it.copy(phase = Phase.PAUSED) }
    }

    fun resume() {
        if (_state.value?.phase != Phase.PAUSED) return
        paused = false
        change { it.copy(phase = Phase.RECORDING) }
    }

    fun stop() {
        if (_state.value == null) return
        stopping = true
        change { it.copy(phase = Phase.FINISHING) }
    }

    /** Ends the recording without keeping anything. */
    fun discard() {
        discarding = true
        stop()
    }

    fun endingSeen() {
        _ending.value = null
    }

    private fun change(how: (Recording) -> Recording) = _state.update { it?.let(how) }

    private suspend fun record(language: Language) {
        val id = notes.begin(language.code)
        _state.value = Recording(id, language)
        val queue = LinkedBlockingQueue<ShortArray>(LONGEST_QUEUE)
        val capture: Capture
        val complete: Boolean
        coroutineScope {
            val listening = async(Dispatchers.Default) { listen(languages.path(language), language.code, queue) }
            capture = withContext(Dispatchers.IO) { capture(notes.unfinishedAudio(id), queue) }
            change { it.copy(phase = Phase.FINISHING, open = if (discarding) emptyList() else it.open) }
            // what won't be used need not be heard, and somebody must be taking from a full queue
            if (discarding || capture.wordsMissing || listening.isCompleted) queue.clear()
            withContext(Dispatchers.IO) { queue.put(END) }
            complete = listening.await() && !capture.wordsMissing
        }
        if (discarding || capture.samples == 0L) {
            notes.purge(id)
            if (!discarding) _ending.value = if (capture.early == Early.NO_SPACE) Ending.NotStored else Ending.NoMicrophone
            return
        }
        withContext(Dispatchers.IO) { finishAudio(notes, id) }
        notes.recorded(id, capture.samples * 1000 / SAMPLE_RATE)
        val words = _state.value?.settled.orEmpty()
        if (complete) notes.setWords(id, words, language.code) else transcriber.transcribe(id, language)
        _ending.value = Ending.Saved(id, capture.early)
    }

    private class Capture(val samples: Long, val wordsMissing: Boolean, val early: Early?)

    private fun capture(file: File, queue: LinkedBlockingQueue<ShortArray>): Capture {
        var samples = 0L
        var wordsMissing = false
        var early: Early? = null
        try {
            openMic { silenced -> change { it.copy(silenced = silenced) } }.useMic { mic ->
                AacWriter(file).use { writer ->
                    while (!stopping && early == null) {
                        if (paused) {
                            waitWhilePaused(mic)
                            continue
                        }
                        if (samples % SPACE_CHECK == 0L && file.usableSpace < LEAST_SPACE) {
                            early = Early.NO_SPACE
                            continue
                        }
                        if (samples >= LONGEST) {
                            early = Early.LONGEST
                            continue
                        }
                        val block = ShortArray(BLOCK)
                        mic.read(block)
                        writer.write(block)
                        samples += block.size
                        if (!wordsMissing && !queue.offer(block)) {
                            wordsMissing = true
                            change { it.copy(wordsLater = true) }
                        }
                        val level = loudness(block)
                        change { it.copy(elapsedMs = samples * 1000 / SAMPLE_RATE, levels = (it.levels + level).takeLast(LEVELS)) }
                    }
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "recording ended by itself", e)
            early = Early.FAILED
        } catch (e: IllegalStateException) { // AudioRecord, MediaCodec
            Log.w(TAG, "recording ended by itself", e)
            early = Early.FAILED
        }
        return Capture(samples, wordsMissing, early)
    }

    private inline fun Mic.useMic(work: (Mic) -> Unit) {
        try {
            start()
            work(this)
        } finally {
            release()
        }
    }

    /** Lets go of the microphone, so that its indicator goes out and other apps can have it. */
    private fun waitWhilePaused(mic: Mic) {
        mic.stop()
        while (paused && !stopping) Thread.sleep(PAUSE_CHECK_MS)
        if (!stopping) mic.start()
    }

    /** Whether everything was heard to the end. */
    private fun listen(model: String, language: String, queue: LinkedBlockingQueue<ShortArray>): Boolean {
        val source =
            object : AudioSource {
                override fun next(): ShortArray? = queue.take().takeIf { it !== END }
            }
        val sink =
            object : WordSink {
                override fun onCommit(words: String) = change { it.copy(settled = it.settled + Words.decode(words)) }

                override fun onReplace(words: String) = change { it.copy(settled = Words.decode(words)) }

                override fun onPartial(words: String) = change { it.copy(open = Words.decode(words)) }
            }
        return try {
            Native.listen(model, language, source, sink)
            true
        } catch (e: EngineException) {
            Log.e(TAG, "live recognition failed", e)
            change { it.copy(wordsLater = true, open = emptyList()) }
            // nobody takes from the queue any more, and the recording must not wait for it
            queue.clear()
            false
        }
    }

    companion object {
        /** A tenth of a second at a time. */
        private const val BLOCK = SAMPLE_RATE / 10

        /** Ten minutes that recognition may be behind. */
        private const val LONGEST_QUEUE = 10 * 60 * 10
        private const val LEVELS = 64

        /** Three hours: all that is said in them still fits into what Android reads from a database at once (2 MB). */
        private const val LONGEST = 3 * 60 * 60 * SAMPLE_RATE

        /** Every ten seconds: stops while there is still room to put the note into its final form. */
        private const val SPACE_CHECK = 10 * SAMPLE_RATE
        private const val LEAST_SPACE = 100L shl 20
        private const val PAUSE_CHECK_MS = 50L
        private const val QUIETEST_DB = 55f
        private val END = ShortArray(0)

        /** Loudness on a scale people hear as even. */
        fun loudness(block: ShortArray): Float {
            var sum = 0.0
            for (s in block) sum += s.toDouble() * s
            val rms = sqrt(sum / block.size.coerceAtLeast(1)) / Short.MAX_VALUE
            if (rms <= 0.0) return 0f
            return ((20 * log10(rms).toFloat() + QUIETEST_DB) / QUIETEST_DB).coerceIn(0f, 1f)
        }

        /** Puts the sound of a note into its final form; if that fails it stays as it was recorded. */
        fun finishAudio(notes: NoteRepository, id: Long) {
            val recorded = notes.unfinishedAudio(id)
            try {
                AacWriter.toM4a(recorded, notes.finishedAudio(id))
                recorded.delete()
            } catch (e: IOException) {
                Log.w(TAG, "note $id keeps its raw audio", e)
            } catch (e: IllegalStateException) { // MediaMuxer
                Log.w(TAG, "note $id keeps its raw audio", e)
            }
        }
    }
}

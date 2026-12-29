package app.tinyasr.notes.record

import android.database.sqlite.SQLiteException
import android.util.Log
import app.tinyasr.notes.TAG
import app.tinyasr.notes.audio.RecordingReader
import app.tinyasr.notes.engine.AudioSource
import app.tinyasr.notes.engine.EngineException
import app.tinyasr.notes.engine.Native
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.WordSink
import app.tinyasr.notes.engine.Words
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.language.Languages
import app.tinyasr.notes.note.NoteRepository
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface Writing {
    /** Waiting for its turn or for the language to arrive. */
    data object Waiting : Writing

    data class Running(val share: Float) : Writing

    data object NoLanguage : Writing

    data object Failed : Writing
}

/** Writes down finished recordings, one after the other. Use from the main thread. */
class Transcriber(
    private val notes: NoteRepository,
    private val languages: Languages,
    private val scope: CoroutineScope,
) {
    private val turn = Mutex()
    private val _state = MutableStateFlow<Map<Long, Writing>>(emptyMap())

    /** What is going on, by note. Nothing for those that are done. */
    val state: StateFlow<Map<Long, Writing>> = _state.asStateFlow()

    /** Replaces the text of note [id] by what is heard in its recording, downloading the language first if needed. */
    fun transcribe(id: Long, language: Language) {
        val now = _state.value[id]
        if (now is Writing.Waiting || now is Writing.Running) return
        report(id, Writing.Waiting)
        scope.launch {
            if (!arrived(language)) return@launch report(id, Writing.NoLanguage)
            turn.withLock {
                try {
                    val words = hear(id, languages.path(language), language.code)
                    notes.setWords(id, words, language.code)
                    _state.update { it - id }
                } catch (e: IOException) {
                    failed(id, e)
                } catch (e: EngineException) {
                    failed(id, e)
                } catch (e: IllegalStateException) { // MediaCodec
                    failed(id, e)
                } catch (e: SQLiteException) { // no space
                    failed(id, e)
                }
            }
        }
    }

    /** Whether [language] is there in the end; not if somebody cancels its download. */
    private suspend fun arrived(language: Language): Boolean =
        try {
            languages.download(language).await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive() // it is this work that was cancelled
            Log.i(TAG, "download cancelled", e)
            false
        }

    private fun failed(id: Long, e: Exception) {
        Log.e(TAG, "note $id could not be written down", e)
        report(id, Writing.Failed)
    }

    private fun report(id: Long, writing: Writing) = _state.update { it + (id to writing) }

    private suspend fun hear(id: Long, model: String, language: String): List<Word> {
        val length = (notes.get(id)?.durationMs ?: 0) / 1000f
        return withContext(Dispatchers.Default) {
            val heard = mutableListOf<Word>()
            RecordingReader(notes.audio(id)).use { reader ->
                val source =
                    object : AudioSource {
                        override fun next(): ShortArray? {
                            ensureActive()
                            return reader.next()
                        }
                    }
                val sink =
                    object : WordSink {
                        override fun onCommit(words: String) {
                            heard += Words.decode(words)
                        }

                        override fun onPosition(seconds: Float) {
                            if (length > 0) report(id, Writing.Running((seconds / length).coerceIn(0f, 1f)))
                        }
                    }
                Native.transcribe(model, language, source, sink)
            }
            heard
        }
    }
}

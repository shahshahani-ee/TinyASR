package app.tinyasr.notes.record

import android.content.SharedPreferences
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.core.content.edit
import app.tinyasr.notes.TAG
import app.tinyasr.notes.audio.AacWriter
import app.tinyasr.notes.audio.SAMPLE_RATE
import app.tinyasr.notes.audio.SoundReader
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.language.Languages
import app.tinyasr.notes.language.LanguagesState
import app.tinyasr.notes.note.NoteRepository
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sound from another app, such as a voice message. */
fun interface SharedSound {
    /**
     * Calls [goOn] now and then, which throws when nobody wants it any more. Throws what [SoundReader] does, and
     * SecurityException.
     */
    fun open(goOn: () -> Unit): SoundReader
}

sealed interface Importing {
    val sounds: List<SharedSound>

    /** Somebody has to say what language is spoken. */
    data class Asking(override val sounds: List<SharedSound>) : Importing

    /** Number [at] of the sounds is being read; [share] of it is done, or null if that can't be told. */
    data class Running(override val sounds: List<SharedSound>, val at: Int = 0, val share: Float? = null) : Importing
}

/** What came of it, until somebody has looked at it. */
data class Imported(val notes: List<Long>, val problem: ImportProblem?)

enum class ImportProblem { UNREADABLE, NO_SPACE, LONGEST }

/** The languages that a shared sound is most likely spoken in: [last] time's, that of notes, and others that are on the phone. */
fun List<Language>.forShared(last: String?, state: LanguagesState): List<Language> {
    val here = filter(state::installed)
    return listOfNotNull(here.find { it.code == last }, state.selected).plus(here).distinctBy { it.code }
}

/** Makes notes of sounds that other apps share, each its own. Use from the main thread. */
class Importer(
    private val notes: NoteRepository,
    private val languages: Languages,
    private val transcriber: Transcriber,
    private val preferences: SharedPreferences,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<Importing?>(null)
    val state: StateFlow<Importing?> = _state.asStateFlow()

    private val _ending = MutableStateFlow<Imported?>(null)
    val ending: StateFlow<Imported?> = _ending.asStateFlow()

    /** Shared while others were still being read. */
    private var waiting = emptyList<SharedSound>()
    private var job: Job? = null

    private val last get() = preferences.getString(LANGUAGE, null)
    val choices get() = languages.catalog.languages.forShared(last, languages.state.value)

    /** Asks for the language, unless it is always the same one. */
    fun offer(sounds: List<SharedSound>) {
        if (sounds.isEmpty()) return
        if (_state.value is Importing.Running) {
            waiting = waiting + sounds
            return
        }
        _state.value = Importing.Asking((_state.value as? Importing.Asking)?.sounds.orEmpty() + sounds)
        choices.singleOrNull()?.takeIf { it.code == last && languages.state.value.installed(it) }?.let(::start)
    }

    fun start(language: Language) {
        val sounds = (_state.value as? Importing.Asking)?.sounds ?: return
        preferences.edit { putString(LANGUAGE, language.code) }
        _state.value = Importing.Running(sounds)
        job =
            scope.launch {
                val self = coroutineContext[Job]
                val made = mutableListOf<Long>()
                var problem: ImportProblem? = null
                try {
                    sounds.forEachIndexed { at, sound ->
                        coroutineContext.ensureActive()
                        _state.value = Importing.Running(sounds, at)
                        val (id, trouble) = take(sound, language)
                        if (id != null) made += id
                        problem = trouble ?: problem
                    }
                    _ending.value = Imported(made, problem)
                } finally {
                    if (job === self) finish()
                }
            }
    }

    private fun finish() {
        job = null
        _state.value = null
        val more = waiting
        waiting = emptyList()
        offer(more)
    }

    /** What is already a note stays one. Another app may be slow to give up its file, which nobody has to wait for. */
    fun cancel() {
        job?.cancel()
        finish()
    }

    fun endingSeen() {
        _ending.value = null
    }

    private suspend fun take(sound: SharedSound, language: Language): Pair<Long?, ImportProblem?> {
        var id: Long? = null
        var kept = false
        try {
            val note = notes.begin(language.code)
            id = note
            val copy = withContext(Dispatchers.IO) { copy(sound, notes.copiedAudio(note)) }
            if (copy.samples == 0L) return null to (copy.problem ?: ImportProblem.UNREADABLE)
            withContext(Dispatchers.IO) {
                if (!notes.copiedAudio(note).renameTo(notes.unfinishedAudio(note))) throw IOException("couldn't name the sound")
                Recorder.finishAudio(notes, note)
            }
            notes.recorded(note, copy.samples * 1000 / SAMPLE_RATE)
            kept = true
            transcriber.transcribe(note, language)
            return note to copy.problem
        } catch (e: SQLiteException) {
            Log.e(TAG, "shared sound not stored", e)
            return null to ImportProblem.NO_SPACE
        } catch (e: IOException) {
            Log.e(TAG, "shared sound not stored", e)
            return null to ImportProblem.NO_SPACE
        } finally {
            if (!kept && id != null) withContext(NonCancellable) { remove(id) }
        }
    }

    private suspend fun remove(id: Long) =
        try {
            notes.purge(id)
        } catch (e: SQLiteException) { // the next start of the app looks after it
            Log.e(TAG, "note $id not removed", e)
        }

    private class Copy(val samples: Long, val problem: ImportProblem?)

    private suspend fun copy(sound: SharedSound, file: File): Copy {
        var samples = 0L
        var problem: ImportProblem? = null
        try {
            sound.open(goOn = coroutineContext::ensureActive).use { reader ->
                AacWriter(file).use { writer ->
                    while (problem == null) {
                        coroutineContext.ensureActive()
                        val block = reader.next() ?: break
                        if (file.usableSpace < Recorder.LEAST_SPACE) problem = ImportProblem.NO_SPACE
                        if (samples + block.size > Recorder.LONGEST) problem = ImportProblem.LONGEST
                        if (problem != null) break
                        writer.write(block)
                        samples += block.size
                        if (coroutineContext.isActive) progress(samples * 1000f / SAMPLE_RATE, reader.durationMs)
                    }
                }
            }
        } catch (e: IOException) {
            problem = if (file.absoluteFile.parentFile!!.usableSpace < Recorder.LEAST_SPACE) ImportProblem.NO_SPACE else unreadable(e)
        } catch (e: IllegalStateException) { // MediaCodec; also a cancellation
            coroutineContext.ensureActive()
            problem = unreadable(e)
        } catch (e: IllegalArgumentException) { // a format this phone doesn't know
            problem = unreadable(e)
        } catch (e: SecurityException) { // the other app took it back
            problem = unreadable(e)
        }
        // half of a message that breaks off is not what was sent
        return Copy(if (problem == ImportProblem.UNREADABLE || problem == ImportProblem.NO_SPACE) 0 else samples, problem)
    }

    /** The name of the file may tell something about people: only the kind of problem is written down. */
    private fun unreadable(e: Exception): ImportProblem {
        Log.w(TAG, "shared sound not readable: ${e.javaClass.simpleName}")
        return ImportProblem.UNREADABLE
    }

    private fun progress(ms: Float, of: Long) {
        if (of <= 0) return
        val share = (ms / of).coerceIn(0f, 1f)
        _state.update { if (it is Importing.Running && share - (it.share ?: 0f) >= STEP) it.copy(share = share) else it }
    }

    private companion object {
        const val LANGUAGE = "shared-language"
        const val STEP = 0.01f
    }
}

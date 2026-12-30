package app.tinyasr.notes.note

import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.Words
import app.tinyasr.notes.todo.Spoken
import app.tinyasr.notes.todo.TodoDao
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Notes: their text and what it says to do in the database, their sound in [folder]. */
class NoteRepository(private val dao: NoteDao, private val todos: TodoDao, private val folder: File) {
    /** Text and title both go into what is searched, so they change one after the other. */
    private val changing = Mutex()

    /** What a recording is written to while it is being made. */
    fun unfinishedAudio(id: Long) = File(folder, "$id.aac")

    /** What is copied from another app; half of it is not worth rescuing. */
    fun copiedAudio(id: Long) = File(folder, "$id.copy")

    fun finishedAudio(id: Long) = File(folder, "$id.m4a")

    /** The sound of a note, also if it could not be put into its final form. */
    fun audio(id: Long): File = finishedAudio(id).takeIf { it.exists() } ?: unfinishedAudio(id)

    fun watch(id: Long): Flow<Note?> = dao.watch(id)

    fun find(query: String): Flow<List<NoteSummary>> = dao.find(query.trim().lowercase())

    suspend fun get(id: Long): Note? = dao.get(id)

    suspend fun written(): List<Long> = dao.written()

    suspend fun begin(language: String): Long {
        withContext(Dispatchers.IO) { folder.mkdirs() }
        return dao.insert(Note(createdAt = System.currentTimeMillis(), language = language, status = NoteStatus.RECORDING))
    }

    /** The sound is complete; the words are not there yet. */
    suspend fun recorded(id: Long, durationMs: Long) = dao.setRecorded(id, NoteStatus.PENDING, durationMs)

    suspend fun setWords(id: Long, words: List<Word>, language: String) =
        changing.withLock {
            val note = dao.get(id) ?: return@withLock
            store(note, words, language)
            findTodos(id, first = note.status != NoteStatus.DONE)
        }

    /** Takes over text changed by hand; words that stayed keep their times. [edited] follows when somebody is done with it. */
    suspend fun edit(id: Long, text: String) =
        changing.withLock {
            val note = dao.get(id) ?: return@withLock
            val words = withContext(Dispatchers.Default) { Words.reword(Words.decode(note.words), text) }
            store(note, words, note.language)
        }

    /** Half-typed sentences would lose what was done with their to-dos, so these are only looked for at the end. */
    suspend fun edited(id: Long) = changing.withLock { findTodos(id, first = false) }

    private suspend fun findTodos(id: Long, first: Boolean) {
        val note = dao.get(id) ?: return
        // "tomorrow" is the day after it was said, also when the text is changed later
        val said = LocalDateTime.ofInstant(Instant.ofEpochMilli(note.createdAt), ZoneId.systemDefault())
        val found = withContext(Dispatchers.Default) { Spoken.read(note.text, note.language, said) }
        todos.update(id, found, System.currentTimeMillis(), first)
    }

    private suspend fun store(note: Note, words: List<Word>, language: String) {
        val (lines, text) = withContext(Dispatchers.Default) { Words.encode(words) to Words.text(words).trim() }
        dao.setTranscript(note.id, lines, text, searchable(text, note.title), language)
    }

    suspend fun rename(id: Long, title: String) =
        changing.withLock {
            val note = dao.get(id) ?: return@withLock
            val chosen = title.trim().ifEmpty { null }
            dao.setTitle(id, chosen, searchable(note.text, chosen))
        }

    /** Hides a note; [purge] ends it for good. */
    suspend fun delete(id: Long) = dao.setDeleted(id, true)

    suspend fun restore(id: Long) = dao.setDeleted(id, false)

    suspend fun purge(id: Long) {
        withContext(Dispatchers.IO) {
            copiedAudio(id).delete()
            unfinishedAudio(id).delete()
            finishedAudio(id).delete()
        }
        dao.remove(id)
    }

    suspend fun purgeDeleted() = dao.deleted().forEach { purge(it) }

    suspend fun unfinished(): List<Note> = dao.unfinished()

    /** The text comes first: a place in it is the same in both ([NoteDao.find]). */
    private fun searchable(text: String, title: String?) = "$text\n${title.orEmpty()}".lowercase()
}

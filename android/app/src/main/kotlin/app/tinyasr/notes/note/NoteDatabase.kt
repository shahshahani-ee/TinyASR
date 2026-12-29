package app.tinyasr.notes.note

import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RoomDatabase
import app.tinyasr.notes.todo.Todo
import app.tinyasr.notes.todo.TodoDao
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {
    @Insert suspend fun insert(note: Note): Long

    @Query("SELECT * FROM note WHERE id = :id AND NOT deleted")
    fun watch(id: Long): Flow<Note?>

    @Query("SELECT * FROM note WHERE id = :id")
    suspend fun get(id: Long): Note?

    /** Newest first. [query] is in lower case; empty finds everything. Excerpts start a little before what was found. */
    @Query(
        """
        SELECT id, createdAt, durationMs, status, title, substr(text, 1, 200) AS opening,
            substr(text, CASE WHEN instr(search, :query) BETWEEN 60 AND length(text) THEN instr(search, :query) - 40 ELSE 1 END, 300) AS excerpt,
            (SELECT min(remindAt) FROM todo WHERE noteId = note.id AND NOT done AND NOT removed AND NOT rung) AS reminder
        FROM note
        WHERE NOT deleted AND status != 'RECORDING' AND (:query = '' OR instr(search, :query) > 0)
        ORDER BY createdAt DESC, id DESC
        """,
    )
    fun find(query: String): Flow<List<NoteSummary>>

    /** Those with text. */
    @Query("SELECT id FROM note WHERE NOT deleted AND text != '' ORDER BY createdAt")
    suspend fun written(): List<Long>

    @Query("SELECT * FROM note WHERE status = 'RECORDING'")
    suspend fun unfinished(): List<Note>

    @Query("SELECT id FROM note WHERE deleted")
    suspend fun deleted(): List<Long>

    @Query("UPDATE note SET status = :status, durationMs = :durationMs WHERE id = :id")
    suspend fun setRecorded(id: Long, status: NoteStatus, durationMs: Long)

    @Query("UPDATE note SET words = :words, text = :text, search = :search, language = :language, status = 'DONE' WHERE id = :id")
    suspend fun setTranscript(id: Long, words: String, text: String, search: String, language: String)

    @Query("UPDATE note SET title = :title, search = :search WHERE id = :id")
    suspend fun setTitle(id: Long, title: String?, search: String)

    @Query("UPDATE note SET deleted = :deleted WHERE id = :id")
    suspend fun setDeleted(id: Long, deleted: Boolean)

    @Query("DELETE FROM note WHERE id = :id")
    suspend fun remove(id: Long)
}

@Database(entities = [Note::class, Todo::class], version = 2, exportSchema = true, autoMigrations = [AutoMigration(from = 1, to = 2)])
abstract class NoteDatabase : RoomDatabase() {
    abstract fun notes(): NoteDao

    abstract fun todos(): TodoDao
}

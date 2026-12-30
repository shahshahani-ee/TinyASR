package app.tinyasr.notes.todo

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import app.tinyasr.notes.note.Note
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow

/**
 * Something to do from a note: an item of the list called [list], or a reminder if that is null. [saidAt] is the time
 * that was heard and [remindAt] the one that counts, which somebody may have changed. [removed] ones are kept, so that
 * they don't come back when the text changes. [rung]: nothing is left to remind of.
 */
@Entity(
    tableName = "todo",
    foreignKeys = [ForeignKey(entity = Note::class, parentColumns = ["id"], childColumns = ["noteId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("noteId")],
)
data class Todo(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val noteId: Long,
    val position: Int,
    val list: String?,
    val text: String,
    val saidAt: Long?,
    val remindAt: Long? = saidAt,
    val done: Boolean = false,
    val removed: Boolean = false,
    val rung: Boolean = false,
)

/**
 * What becomes of the to-dos of a note when [found] is what its text says now: those still there stay as they are.
 * [first]: the text was just written down, so that a time that passed meanwhile is still to be reminded of.
 */
fun List<Todo>.updated(found: List<Found>, noteId: Long, now: Long, first: Boolean, zone: ZoneId = ZoneId.systemDefault()): List<Todo> {
    val left = toMutableList()
    val said =
        found.mapIndexed { i, it ->
            val at = it.at?.atZone(zone)?.toInstant()?.toEpochMilli()
            Todo(noteId = noteId, position = i, list = it.list, text = it.text, saidAt = at, rung = !first && at != null && at <= now)
        }

    fun take(which: (Todo) -> Boolean): Todo? = left.firstOrNull(which)?.also { left -= it }
    val same = said.map { new -> take { it.list == new.list && it.text == new.text && it.saidAt == new.saidAt } }
    val removedLists = filter { it.list != null }.groupBy { it.list }.filterValues { items -> items.all { it.removed } }.keys
    return said.mapIndexed { i, new ->
        val old = same[i] ?: take { it.isEarlier(new) }
        when {
            old == null -> new.copy(removed = new.list in removedLists)
            old.saidAt == new.saidAt -> old.copy(position = i, list = new.list, text = new.text)
            else -> new.copy(id = old.id, done = old.done, removed = old.removed)
        }
    }
}

/** Whether [new] is this one with a corrected word or time. */
private fun Todo.isEarlier(new: Todo): Boolean {
    if (list != null || new.list != null) return list != null && new.list != null && text == new.text
    if (saidAt != null && saidAt == new.saidAt && !removed) return true
    return text.lowercase().split(' ').intersect(new.text.lowercase().split(' ').toSet()).isNotEmpty()
}

@Dao
interface TodoDao {
    @Query("SELECT * FROM todo WHERE noteId = :noteId AND NOT removed ORDER BY position")
    fun watch(noteId: Long): Flow<List<Todo>>

    @Query("SELECT * FROM todo WHERE noteId = :noteId ORDER BY position")
    suspend fun of(noteId: Long): List<Todo>

    /** Reminders with a time that are still to be done. */
    @Query(OPEN)
    fun watchOpen(): Flow<List<Todo>>

    @Query(OPEN)
    suspend fun open(): List<Todo>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(todos: List<Todo>)

    @Query("DELETE FROM todo WHERE noteId = :noteId")
    suspend fun clear(noteId: Long)

    @Transaction
    suspend fun update(noteId: Long, found: List<Found>, now: Long, first: Boolean) {
        val old = of(noteId)
        val new = old.updated(found, noteId, now, first)
        if (new == old) return
        clear(noteId)
        put(new)
    }

    @Query("UPDATE todo SET done = :done WHERE id = :id")
    suspend fun setDone(id: Long, done: Boolean)

    @Query("UPDATE todo SET removed = :removed WHERE id IN (:ids)")
    suspend fun setRemoved(ids: List<Long>, removed: Boolean)

    @Query("UPDATE todo SET remindAt = :at, rung = 0 WHERE id = :id")
    suspend fun setTime(id: Long, at: Long)

    /** Not if the time was changed meanwhile. */
    @Query("UPDATE todo SET rung = 1 WHERE id = :id AND remindAt = :at")
    suspend fun setRung(id: Long, at: Long)

    private companion object {
        const val OPEN =
            "SELECT todo.* FROM todo JOIN note ON note.id = todo.noteId WHERE remindAt IS NOT NULL AND NOT done AND NOT removed AND NOT note.deleted ORDER BY remindAt"
    }
}

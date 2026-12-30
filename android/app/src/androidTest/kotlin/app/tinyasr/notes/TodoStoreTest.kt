package app.tinyasr.notes

import android.app.NotificationManager
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.note.NoteDatabase
import app.tinyasr.notes.note.NoteRepository
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TodoStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun words(text: String) = text.split(' ').mapIndexed { i, word -> Word(word, i * 10, i * 10 + 10) }

    @Test
    fun notesOfTheFirstVersionStay() = runBlocking {
        val file = context.getDatabasePath("test-version-1.db")
        context.deleteDatabase(file.name)
        file.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use {
            it.execSQL(
                "CREATE TABLE note (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, createdAt INTEGER NOT NULL, language TEXT NOT NULL, status TEXT NOT NULL, " +
                    "durationMs INTEGER NOT NULL DEFAULT 0, title TEXT, text TEXT NOT NULL DEFAULT '', words TEXT NOT NULL DEFAULT '', " +
                    "search TEXT NOT NULL DEFAULT '', deleted INTEGER NOT NULL DEFAULT 0)",
            )
            it.execSQL("INSERT INTO note (createdAt, language, status, text) VALUES (1, 'en', 'DONE', 'An old note')")
            it.version = 1
        }
        val database = Room.databaseBuilder(context, NoteDatabase::class.java, file.name).build()
        try {
            assertEquals("An old note", database.notes().find("").first().single().opening)
            assertTrue(database.todos().open().isEmpty())
        } finally {
            database.close()
            context.deleteDatabase(file.name)
        }
    }

    @Test
    fun todosFollowTheTextOfTheirNote() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, NoteDatabase::class.java).build()
        try {
            val notes = NoteRepository(database.notes(), database.todos(), File(context.cacheDir, "test-todos"))
            val id = notes.begin("en")
            notes.recorded(id, 1000)
            notes.setWords(id, words("Remind me tomorrow at 5 to call Ali."), "en")
            val todo = database.todos().open().single()
            assertEquals("Call Ali", todo.text)
            assertEquals(todo.remindAt, notes.find("").first().single().reminder)

            database.todos().setTime(todo.id, todo.remindAt!! + 1)
            notes.edit(id, "Remind me tomorrow at 5 to call Alireza.")
            assertEquals("Call Ali", database.todos().open().single().text)
            notes.edited(id)
            assertEquals(todo.copy(text = "Call Alireza", remindAt = todo.remindAt!! + 1), database.todos().open().single())

            notes.delete(id)
            assertTrue(database.todos().open().isEmpty())
            notes.restore(id)
            assertEquals(1, database.todos().open().size)
            notes.purge(id)
            assertTrue(database.todos().of(id).isEmpty())
        } finally {
            database.close()
        }
    }

    /** With the real alarm and notification; the note it needs is gone afterwards. */
    @Test
    fun ringsWhenDue() = runBlocking {
        val container = context.container
        assumeTrue("Notifications are off", container.reminders.visible)
        val manager = context.getSystemService(NotificationManager::class.java)
        val id = container.notes.begin("fa")
        try {
            container.notes.recorded(id, 1000)
            container.notes.setWords(id, words("فردا ساعت ۵ یادم بنداز به علی زنگ بزنم"), "fa")
            val todo = container.todos.of(id).single()

            fun shown() = manager.activeNotifications.firstOrNull { it.tag == "todo" && it.id == todo.id.toInt() }
            assertNull(shown())
            container.todos.setTime(todo.id, System.currentTimeMillis() + 4_000)
            withTimeout(20_000) { while (shown() == null) delay(100) }
            val late = System.currentTimeMillis() - container.todos.of(id).single().remindAt!!
            assertTrue("$late ms late", late in 0..3_000)

            // "Done" ends it
            val done = shown()!!.notification.actions.first()
            assertNotNull(done)
            done.actionIntent.send()
            withTimeout(5_000) { while (shown() != null) delay(100) }
            assertTrue(container.todos.of(id).single().done)
        } finally {
            container.notes.purge(id)
        }
    }
}

package app.tinyasr.notes

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.tinyasr.notes.ask.AiAccess
import app.tinyasr.notes.ask.AiClient
import app.tinyasr.notes.ask.AiException
import app.tinyasr.notes.ask.AiProblem
import app.tinyasr.notes.ask.AiProvider
import app.tinyasr.notes.ask.AskSettings
import app.tinyasr.notes.ask.Asker
import app.tinyasr.notes.ask.Line
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.note.NoteDatabase
import app.tinyasr.notes.note.NoteRepository
import app.tinyasr.notes.ui.AskModel
import app.tinyasr.notes.ui.AskScreen
import app.tinyasr.notes.ui.NotesTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** With notes, settings and an AI of its own: those of the app are left alone, and nothing is sent. */
@RunWith(AndroidJUnit4::class)
class AskTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val preferences = context.getSharedPreferences("test-ask", Context.MODE_PRIVATE)
    private val database = Room.inMemoryDatabaseBuilder(context, NoteDatabase::class.java).build()
    private val notes = NoteRepository(database.notes(), database.todos(), File(context.cacheDir, "test-ask"))
    private val settings by lazy { AskSettings(preferences) }
    private val asked = mutableListOf<String>()
    private var reply: () -> String = { "" }
    private val ai =
        object : AiClient {
            override suspend fun models(access: AiAccess) = listOf("m")

            override suspend fun ask(access: AiAccess, system: String, user: String, schema: JsonObject): String {
                asked += user
                return reply()
            }
        }
    private val access = AiAccess(AiProvider.GEMINI, "a-secret-key-1234", "m", "")

    @Before
    fun clear() = preferences.edit().clear().commit().let {}

    @After
    fun close() {
        database.close()
        context.deleteSharedPreferences("test-ask")
    }

    private suspend fun note(text: String): Long {
        val id = notes.begin("en")
        notes.recorded(id, 60_000)
        notes.setWords(id, text.split(' ').mapIndexed { i, word -> Word(word, i * 100, i * 100 + 90) }, "en")
        return id
    }

    @Test
    fun theKeyIsStoredEncryptedAndOnlyUntilItIsTurnedOff() = runBlocking {
        assertNull(settings.setup.value)
        settings.turnOn(access)
        assertFalse(preferences.all.values.any { "a-secret" in it.toString() })
        val again = AskSettings(preferences)
        assertEquals("1234", again.setup.value!!.keyEnd)
        assertEquals(access, again.access())
        again.turnOff()
        assertTrue(preferences.all.isEmpty())
        try {
            again.access()
            fail("still there")
        } catch (e: AiException) {
            assertEquals(AiProblem.NO_KEY, e.problem)
        }
    }

    @Test
    fun anAnswerLeadsToTheMoment() {
        val id = runBlocking {
            settings.turnOn(access)
            note("Good morning. I promised Sara the contract.")
        }
        reply = { """{"answer":[{"text":"The contract, to Sara.","lines":[2]}]}""" }
        val opened = mutableListOf<Line>()
        val model = AskModel(Asker(notes, settings, mapOf(AiProvider.GEMINI to ai)), "")
        compose.setContent { NotesTheme { AskScreen(model, { opened += it }, {}, {}) } }

        compose.onNodeWithText(context.getString(R.string.ask_hint)).assertIsDisplayed()
        compose.runOnUiThread { model.write("What did I promise?") }
        compose.onNodeWithContentDescription(context.getString(R.string.ask_send)).performClick()
        compose.waitUntil(5_000) { asked.size == 1 }
        compose.waitForIdle()
        compose.onNodeWithText("The contract, to Sara.").assertIsDisplayed()
        compose.onNodeWithText("I promised Sara the contract.").performClick()
        assertEquals(id, opened.single().noteId)
        assertEquals(2_000L, opened.single().atMs)
    }

    @Test
    fun anotherProviderDoesNotGetEarlierAnswers() = runBlocking {
        settings.turnOn(access)
        note("Something.")
        reply = { """{"answer":[{"text":"Between us.","lines":[]}]}""" }
        val asker = Asker(notes, settings, mapOf(AiProvider.GEMINI to ai, AiProvider.OPENAI_COMPATIBLE to ai))
        val first = asker.ask("First?", emptyList())
        asker.ask("Second?", listOf(first))
        assertTrue("Between us." in asked.last())
        settings.turnOn(access.copy(provider = AiProvider.OPENAI_COMPATIBLE, address = "https://example.org"))
        asker.ask("Third?", listOf(first))
        assertFalse("Between us." in asked.last() || "First?" in asked.last())
    }

    @Test
    fun aProblemIsExplainedAndCanBeTriedAgain() {
        runBlocking {
            settings.turnOn(access)
            note("Something.")
        }
        reply = { throw AiException(AiProblem.OFFLINE) }
        val model = AskModel(Asker(notes, settings, mapOf(AiProvider.GEMINI to ai)), "And?")
        compose.setContent { NotesTheme { AskScreen(model, {}, {}, {}) } }
        compose.onNodeWithContentDescription(context.getString(R.string.ask_send)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.ask_problem_offline)).assertIsDisplayed()
        reply = { """{"answer":[{"text":"Now it works.","lines":[]}]}""" }
        compose.onNodeWithText(context.getString(R.string.ask_again)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Now it works.").assertIsDisplayed()
    }
}

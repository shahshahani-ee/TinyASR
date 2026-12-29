package app.tinyasr.notes

import app.tinyasr.notes.ask.AiException
import app.tinyasr.notes.ask.AiProblem
import app.tinyasr.notes.ask.Answer
import app.tinyasr.notes.ask.Line
import app.tinyasr.notes.ask.Prompt
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerTest {
    private val lines = listOf(Line(1, 7, 0, null, 0, "I promised Sara the contract."), Line(2, 7, 0, null, 3_000, "On Friday."), Line(3, 9, 86_400_000, "Bank", 500, "Call them."))

    private fun read(json: String) = Answer.read(json, lines)

    @Test
    fun `an answer leads to what was said`() {
        val answer = read("""{"answer":[{"text":"You promised the contract by Friday.","lines":[1,2]},{"text":"And a call.","lines":[3]}]}""")
        assertEquals(listOf("You promised the contract by Friday.", "And a call."), answer.map { it.text })
        assertEquals(listOf(1, 2), answer[0].sources.map { it.number })
        assertEquals(500L, answer[1].sources.single().atMs)
    }

    @Test
    fun `lines that were never sent are left out`() =
        assertEquals(listOf(1), read("""{"answer":[{"text":"Yes.","lines":[0,1,1,99]}]}""").single().sources.map { it.number })

    @Test
    fun `words around the JSON don't matter`() = assertEquals("Yes.", read("Here it is:\n```json\n{\"answer\":[{\"text\":\" Yes. \",\"lines\":[]}]}\n```").single().text)

    @Test
    fun `parts that make no sense are left out`() =
        assertEquals(listOf("Yes."), read("""{"answer":[{"text":"","lines":[1]},{"lines":[1]},3,{"text":"Yes.","lines":"x"}]}""").map { it.text })

    @Test
    fun `without an answer there is a problem`() {
        for (bad in listOf("", "no", "{}", """{"answer":[]}""", """{"answer":{}}""", """{"answer":[{"text":"cut o""")) {
            assertEquals(bad, AiProblem.EMPTY_ANSWER, assertThrows(AiException::class.java) { read(bad) }.problem)
        }
    }

    @Test
    fun `the prompt has the notes with their days, and then the question`() {
        val now = ZonedDateTime.of(1970, 1, 5, 9, 30, 0, 0, ZoneOffset.UTC)
        val prompt = Prompt.user("What did I promise?", lines, emptyList(), now, Locale.ENGLISH)
        assertTrue(prompt, "Thursday 1970-01-01" in prompt)
        assertTrue(prompt, "Bank" in prompt)
        assertTrue(prompt, "1| I promised Sara the contract.\n2| On Friday." in prompt)
        assertTrue(prompt, "Monday 1970-01-05 09:30" in prompt)
        assertTrue(prompt.trimEnd().endsWith("What did I promise?"))
    }

    @Test
    fun `earlier questions are told, to understand the next one`() {
        val prompt = Prompt.user("And when?", lines, listOf("What did I promise?" to "The contract."), ZonedDateTime.now(), Locale.ENGLISH)
        assertTrue("What did I promise?" in prompt && "The contract." in prompt)
    }
}

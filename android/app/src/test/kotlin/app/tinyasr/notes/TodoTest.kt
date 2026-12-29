package app.tinyasr.notes

import app.tinyasr.notes.todo.Found
import app.tinyasr.notes.todo.Todo
import app.tinyasr.notes.todo.updated
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoTest {
    private val five = LocalDateTime.of(2026, 12, 30, 17, 0)
    private val now = millis(five.minusDays(1))

    private fun millis(at: LocalDateTime) = at.toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun List<Todo>.with(vararg found: Found) = updated(found.toList(), 1, now, first = false, ZoneOffset.UTC)

    private val stored = emptyList<Todo>().with(Found(null, "Call Ali", five)).map { it.copy(id = 7) }

    @Test
    fun `a new one is to be done at the time that was said`() {
        val todo = stored.single()
        assertEquals(millis(five), todo.remindAt)
        assertFalse(todo.done || todo.rung || todo.removed)
    }

    @Test
    fun `a time that has passed doesn't ring`() = assertTrue(emptyList<Todo>().with(Found(null, "Call Ali", five.minusDays(2))).single().rung)

    @Test
    fun `a time that passed before the note was written down still rings`() {
        val late = emptyList<Todo>().updated(listOf(Found(null, "Call Ali", five.minusDays(2))), 1, now, first = true, ZoneOffset.UTC)
        assertFalse(late.single().rung)
    }

    @Test
    fun `a time chosen for a reminder without one survives a corrected word`() {
        val chosen = emptyList<Todo>().with(Found(null, "Call Ali", null)).map { it.copy(id = 3, remindAt = 5) }
        assertEquals(chosen.map { it.copy(text = "Call Alireza") }, chosen.with(Found(null, "Call Alireza", null)))
    }

    @Test
    fun `another reminder for the time of a removed one is there`() {
        assertFalse(stored.map { it.copy(removed = true) }.with(Found(null, "Buy milk", five)).single().removed)
    }

    @Test
    fun `a removed list stays away when a word in it is corrected`() {
        val removed = emptyList<Todo>().with(Found("Shopping list", "Mlik", null), Found("Shopping list", "Eggs", null)).map { it.copy(removed = true) }
        assertTrue(removed.with(Found("Shopping list", "Milk", null), Found("Shopping list", "Eggs", null)).all { it.removed })
    }

    @Test
    fun `what somebody changed stays when the text is stored again`() {
        val own = stored.map { it.copy(remindAt = 5, done = true) }
        assertEquals(own, own.with(Found(null, "Call Ali", five)))
        val corrected = own.with(Found(null, "Call Alireza", five)).single()
        assertEquals(own.single().copy(text = "Call Alireza"), corrected)
    }

    @Test
    fun `a removed one stays away`() = assertTrue(stored.map { it.copy(removed = true) }.with(Found(null, "Call Ali", five)).single().removed)

    @Test
    fun `a corrected time counts`() {
        val rung = stored.map { it.copy(rung = true) }
        val todo = rung.with(Found(null, "Call Ali", five.plusHours(1))).single()
        assertEquals(7L, todo.id)
        assertEquals(millis(five.plusHours(1)), todo.remindAt)
        assertFalse(todo.rung)
    }

    @Test
    fun `what is no longer said is gone`() {
        val list = emptyList<Todo>().with(Found("Shopping list", "Milk", null), Found("Shopping list", "Milk", null), Found("Shopping list", "Eggs", null))
        val ids = list.mapIndexed { i, todo -> todo.copy(id = i + 1L, done = i == 1) }
        val left = ids.with(Found("Shopping list", "Milk", null), Found("Shopping list", "Milk", null), Found("Shopping list", "Bread", null))
        assertEquals(listOf(1L, 2L, 0L), left.map { it.id })
        assertEquals(listOf(false, true, false), left.map { it.done })
    }
}

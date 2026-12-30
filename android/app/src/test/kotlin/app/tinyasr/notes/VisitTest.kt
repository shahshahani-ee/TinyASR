package app.tinyasr.notes

import app.tinyasr.notes.keyboard.Visit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisitTest {
    @Test
    fun `somebody who switches to the keyboard wants to speak, and then go back`() {
        val visit = Visit(createdAt = 10_000)
        assertTrue(visit.shown(10_400))
        assertTrue(visit.goesBack)
    }

    @Test
    fun `an app may start its field again while the keyboard appears`() {
        val visit = Visit(createdAt = 10_000)
        visit.shown(10_200)
        visit.hidden()
        assertTrue(visit.shown(10_300))
        assertTrue(visit.goesBack)
    }

    @Test
    fun `the next field does not listen by itself, but the keyboard still goes back`() {
        val visit = Visit(createdAt = 10_000)
        visit.shown(10_400)
        assertFalse(visit.shown(60_000))
        assertTrue(visit.goesBack)
    }

    @Test
    fun `a keyboard that stays does not listen by itself`() {
        val visit = Visit(createdAt = 10_000)
        assertFalse(visit.shown(60_000))
        assertFalse(visit.goesBack)
    }

    @Test
    fun `the visit is over when the keyboard was put away`() {
        val visit = Visit(createdAt = 10_000)
        visit.shown(10_400)
        visit.hidden()
        assertFalse(visit.shown(60_000))
        assertFalse(visit.goesBack)
    }
}

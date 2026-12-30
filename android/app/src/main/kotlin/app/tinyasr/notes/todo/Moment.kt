package app.tinyasr.notes.todo

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

/** A part of the day; [hour] is what is meant when no time is said. */
internal enum class Part(val hour: Int) { MORNING(9), NOON(12), AFTERNOON(16), EVENING(17), NIGHT(20) }

/** A piece of what was said about a time. [end]: the word after it. */
internal sealed interface Said {
    val end: Int

    /** [on] gives the day, or null if there is no such day, for the day it was said on. */
    class Day(override val end: Int, val part: Part? = null, val on: (LocalDate) -> LocalDate?) : Said

    /** [hour] as it was said: without [part] an hour up to 12 may be in either half of the day. */
    class Clock(override val end: Int, val hour: Int, val minute: Int = 0, val part: Part? = null) : Said

    class PartOnly(override val end: Int, val part: Part) : Said

    class Later(override val end: Int, val minutes: Long) : Said
}

/** The pieces that together say when. */
internal data class Moment(val day: Said.Day? = null, val clock: Said.Clock? = null, val part: Part? = null, val later: Said.Later? = null) {
    val isEmpty get() = day == null && clock == null && part == null && later == null

    /** With [said] added, or null if that has been said already. */
    fun with(said: Said): Moment? =
        when (said) {
            is Said.Day -> if (day == null && later == null) copy(day = said) else null
            is Said.Clock -> if (clock == null && later == null) copy(clock = said) else null
            is Said.PartOnly -> if (part == null && later == null) copy(part = said.part) else null
            is Said.Later -> if (isEmpty) copy(later = said) else null
        }

    /** The time that was meant at [now], always after it; null if that can't be told. */
    fun after(now: LocalDateTime): LocalDateTime? {
        if (later != null) return now.plusMinutes(later.minutes)
        if (isEmpty) return null
        val today = now.toLocalDate()
        val date = if (day == null) today else day.on(today) ?: return null
        val times = clock?.let { minutes(it, it.part ?: day?.part ?: part) } ?: listOf((day?.part ?: part)?.hour?.times(60) ?: (DEFAULT_HOUR * 60))
        val usual = date.atStartOfDay().plusMinutes(times.first().toLong())
        if (date != today) return usual.takeIf { it > now }
        return times.map { date.atStartOfDay().plusMinutes(it.toLong()) }.firstOrNull { it > now }
            ?: if (day == null) usual.plusDays(1) else null
    }

    /** Minutes from the start of the day; what is meant more often comes first. */
    private fun minutes(clock: Said.Clock, part: Part?): List<Int> {
        val hour = clock.hour
        val hours =
            when {
                hour == 0 || hour > 12 -> listOf(hour)
                part == Part.MORNING -> listOf(hour % 12)
                part == Part.NOON -> listOf(if (hour < 10) hour + 12 else hour)
                // two at night comes after midnight
                part == Part.NIGHT -> listOf(if (hour == 12 || hour < 5) hour % 12 + 24 else hour + 12)
                part != null -> listOf(hour % 12 + 12)
                hour == 12 -> listOf(12, 24)
                hour < EARLIEST_MORNING -> listOf(hour + 12)
                else -> listOf(hour, hour + 12)
            }
        return hours.map { it * 60 + clock.minute }
    }

    private companion object {
        /** When a day is all that was said. */
        const val DEFAULT_HOUR = 9

        /** "At seven" is in the evening, "at eight" in the morning. */
        const val EARLIEST_MORNING = 8
    }
}

/** The next [day], a week from now if it is today. */
internal fun coming(day: DayOfWeek): (LocalDate) -> LocalDate = { it.with(TemporalAdjusters.next(day)) }

/** [day] in the week after this one. */
internal fun nextWeek(day: DayOfWeek, firstDay: DayOfWeek): (LocalDate) -> LocalDate =
    { it.with(TemporalAdjusters.next(firstDay)).with(TemporalAdjusters.nextOrSame(day)) }

/** The next time this date comes, today included. */
internal fun comingDate(month: Int, day: Int): (LocalDate) -> LocalDate? = { today ->
    (today.year..today.year + 1).firstNotNullOfOrNull { year ->
        val first = LocalDate.of(year, month, 1)
        if (day in 1..first.lengthOfMonth()) first.withDayOfMonth(day).takeIf { it >= today } else null
    }
}

internal fun comingPersianDate(month: Int, day: Int): (LocalDate) -> LocalDate? = { today ->
    val year = today.year - 622
    (year..year + 2).firstNotNullOfOrNull { persianDate(it, month, day)?.takeIf { date -> date >= today } }
}

private const val CYCLE_YEARS = 33
private const val CYCLE_DAYS = CYCLE_YEARS * 365 + 8

/** The first day of 1404. */
private val PERSIAN_YEAR = LocalDate.of(2025, 3, 21)

private fun isPersianLeap(year: Int) = (year * 8 + 29) % CYCLE_YEARS < 8

/** A date of the Persian calendar, or null if there is none; leap years by the 33-year cycle, right from 1343 to 1472. */
internal fun persianDate(year: Int, month: Int, day: Int): LocalDate? {
    val length = if (month <= 6) 31 else if (month < 12 || isPersianLeap(year)) 30 else 29
    if (month !in 1..12 || day !in 1..length) return null
    // from the same place in the cycle before or at 1404
    val cycles = Math.floorDiv(year - 1404, CYCLE_YEARS)
    val before = (1404 + cycles * CYCLE_YEARS until year).sumOf { (if (isPersianLeap(it)) 366 else 365).toLong() }
    val dayOfYear = if (month <= 7) (month - 1) * 31 else 186 + (month - 7) * 30
    return PERSIAN_YEAR.plusDays(cycles.toLong() * CYCLE_DAYS + before + dayOfYear + day - 1)
}

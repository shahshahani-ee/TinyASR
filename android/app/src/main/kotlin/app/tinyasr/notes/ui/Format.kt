package app.tinyasr.notes.ui

import android.content.Context
import android.text.format.DateFormat
import app.tinyasr.notes.R
import app.tinyasr.notes.language.Catalog
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/** 65 s → "1:05", an hour → "1:00:00" */
fun duration(ms: Long): String {
    val s = ms / 1000
    return if (s < 3600) "%d:%02d".format(s / 60, s % 60) else "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
}

fun day(epochMs: Long): LocalDate = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()

/** "Today", "Yesterday", "Tomorrow", "Mon, 7 December", or with the year if it is another one. */
fun dayName(context: Context, day: LocalDate, today: LocalDate = LocalDate.now()): String =
    when (day) {
        today -> context.getString(R.string.today)
        today.minusDays(1) -> context.getString(R.string.yesterday)
        today.plusDays(1) -> context.getString(R.string.tomorrow)
        else -> {
            val parts = if (day.year == today.year) "EEEdMMMM" else "dMMMMy"
            day.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), parts)))
        }
    }

fun time(context: Context, epochMs: Long): String = DateFormat.getTimeFormat(context).format(Date(epochMs))

val Catalog.Model.megabytes get() = megabytes(bytes)

fun megabytes(bytes: Long): Int = ((bytes + 500_000) / 1_000_000).toInt()

fun percent(share: Float) = (share * 100).toInt()

package app.tinyasr.notes.todo

import java.time.DayOfWeek

internal object English : Phrases {
    override val before = setOf("to", "that", "about", "of", "for", "please", "and", "so", "okay", "ok", "hey", "can", "could", "would", "will", "you", "also", "just", "then")
    override val after = before + setOf("on", "at", "by", "thanks")
    override val beforeList = setOf("my", "the", "a", "new", "make", "create", "start", "okay", "ok", "so", "here", "here's", "is", "this", "add", "to", "our")
    override val afterList = setOf("is", "are", "includes", "has")
    override val aboutList = setOf("on", "in", "at", "not", "too", "ready", "there", "already", "very", "so", "from", "done", "for", "and")
    override val and = "and"

    private val requests =
        listOf("remind me", "don't let me forget", "don't forget", "do not forget", "set a reminder", "set reminder", "make a reminder", "create a reminder", "add a reminder")
            .map { it.split(' ') }
    private val lists = listOf("shopping list", "grocery list", "groceries list", "packing list", "to do list", "todo list").map { it.split(' ') }

    /** "They always remind me", "remind me how" */
    private val notBefore = setOf("not", "don't", "didn't", "doesn't", "never", "always", "they", "they'll", "he'll", "she'll", "it'll", "will", "i", "we", "it", "that")
    private val asking = setOf("can", "could", "will", "would", "won't")
    private val notAfter = setOf("how", "why", "what", "who", "where", "when")

    override fun reminder(words: List<String>, i: Int): Int? {
        val phrase = requests.firstOrNull { words.has(i, it) } ?: return null
        val end = i + phrase.size
        val last = words.getOrNull(i - 1)
        // "can you remind me", but not "you remind me of …"
        val told = last in notBefore || (last == "you" && words.getOrNull(i - 2) !in asking)
        return end.takeIf { !told && words.getOrNull(end) !in notAfter }
    }

    override fun list(words: List<String>, i: Int): Int? = lists.firstOrNull { words.has(i, it) }?.let { i + it.size }

    override fun time(words: List<String>, i: Int): Said? {
        val w = Words(words)
        return w.later(i) ?: w.clock(i) ?: w.day(i) ?: w.partAlone(i) ?: if (words[i] in leads) w.clock(i + 1) ?: w.day(i + 1) else null
    }

    private val leads = setOf("on", "at", "by", "around", "for", "from")
    private val small =
        "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen"
            .split(' ').withIndex().associate { it.value to it.index }
    private val tens = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50)
    private val ordinals =
        "first second third fourth fifth sixth seventh eighth ninth tenth eleventh twelfth thirteenth fourteenth fifteenth sixteenth seventeenth eighteenth nineteenth twentieth"
            .split(' ').withIndex().associate { it.value to it.index + 1 } + ("thirtieth" to 30)
    private val weekdays = DayOfWeek.entries.associateBy { it.name.lowercase() }
    private val months =
        "january february march april may june july august september october november december"
            .split(' ').withIndex().associate { it.value to it.index + 1 }
    private val parts = mapOf("morning" to Part.MORNING, "afternoon" to Part.AFTERNOON, "evening" to Part.EVENING, "night" to Part.NIGHT)

    /** Each function reads what starts at a place, or gives null. */
    private class Words(val words: List<String>) {
        private fun word(i: Int) = words.getOrNull(i)

        private fun number(i: Int): Pair<Int, Int>? {
            val word = word(i) ?: return null
            word.toIntOrNull()?.let { return it to i + 1 }
            small[word]?.let { return it to i + 1 }
            val ten = tens[word] ?: return null
            val one = small[word(i + 1)]?.takeIf { it in 1..9 } ?: return ten to i + 1
            return ten + one to i + 2
        }

        private fun ordinal(i: Int): Pair<Int, Int>? {
            val word = word(i) ?: return null
            ordinals[word]?.let { return it to i + 1 }
            tens[word]?.let { ten -> ordinals[word(i + 1)]?.takeIf { it < 10 }?.let { return ten + it to i + 2 } }
            val (number, end) = number(i) ?: return null
            return number to if (word(end) in setOf("st", "nd", "rd", "th")) end + 1 else end
        }

        fun later(i: Int): Said? {
            val start = if (word(i) == "in") i + 1 else i
            val said = amount(start) ?: return null
            if (start > i) return said
            return if (words.has(said.end, listOf("from", "now"))) moved(said, said.end + 2) else null
        }

        private fun moved(said: Said, end: Int): Said =
            when (said) {
                is Said.Later -> Said.Later(end, said.minutes)
                is Said.Day -> Said.Day(end, said.part, said.on)
                else -> said
            }

        private fun amount(i: Int): Said? {
            if (words.has(i, listOf("half", "an", "hour"))) return Said.Later(i + 3, 30)
            if (words.has(i, listOf("a", "quarter", "of", "an", "hour"))) return Said.Later(i + 5, 15)
            var (number, end) = if (word(i) == "a" || word(i) == "an") 1 to i + 1 else number(i)?.takeIf { it.first <= MOST_COUNTED } ?: return null
            if (words.has(end, listOf("couple", "of"))) {
                number = 2
                end += 2
            }
            var half = words.has(end, HALF_MORE)
            if (half) end += HALF_MORE.size
            val unit = word(end)?.removeSuffix("s") ?: return null
            end++
            if (!half && words.has(end, HALF_MORE)) {
                half = true
                end += HALF_MORE.size
            }
            return when (unit) {
                "minute" -> Said.Later(end, number.toLong())
                "hour" -> Said.Later(end, number * 60L + if (half) 30 else 0)
                "day" -> Said.Day(end) { it.plusDays(number.toLong()) }
                "week" -> Said.Day(end) { it.plusWeeks(number.toLong()) }
                "month" -> Said.Day(end) { it.plusMonths(number.toLong()) }
                else -> null
            }
        }

        fun day(i: Int): Said.Day? {
            val word = word(i)
            weekdays[word]?.let { day -> return withPart(i + 1, coming(day)) }
            return when (word) {
                "today" -> withPart(i + 1) { it }
                "tonight" -> Said.Day(i + 1, Part.NIGHT) { it }
                "tomorrow" -> withPart(i + 1) { it.plusDays(1) }
                "the" -> if (words.has(i + 1, AFTER_TOMORROW)) day(i + 1) else date(i + 1)?.takeIf { ordinal(i + 1) != null }
                "day" -> if (words.has(i, AFTER_TOMORROW)) withPart(i + 3) { it.plusDays(2) } else null
                "this" -> parts[word(i + 1)]?.let { part -> Said.Day(i + 2, part) { it } } ?: weekdays[word(i + 1)]?.let { withPart(i + 2, coming(it)) }
                "next" ->
                    when (val next = word(i + 1)) {
                        "week" -> withPart(i + 2) { it.plusWeeks(1) }
                        "month" -> withPart(i + 2) { it.plusMonths(1) }
                        else -> weekdays[next]?.let { withPart(i + 2, nextWeek(it, DayOfWeek.MONDAY)) }
                    }
                else -> date(i)
            }
        }

        private fun date(i: Int): Said.Day? {
            months[word(i)]?.let { month ->
                val (day, end) = ordinal(i + 1) ?: return null
                return withPart(end, comingDate(month, day))
            }
            val (day, end) = ordinal(i) ?: return null
            val at = if (word(end) == "of") end + 1 else end
            val month = months[word(at)] ?: return null
            return withPart(at + 1, comingDate(month, day))
        }

        private fun withPart(end: Int, on: (java.time.LocalDate) -> java.time.LocalDate?): Said.Day {
            parts[word(end)]?.let { return Said.Day(end + 1, it, on) }
            return part(end)?.let { Said.Day(it.end, it.part, on) } ?: Said.Day(end, null, on)
        }

        /** "in the morning", "at night" */
        private fun part(i: Int): Said.PartOnly? =
            when {
                words.has(i, listOf("in", "the")) -> parts[word(i + 2)]?.let { Said.PartOnly(i + 3, it) }
                words.has(i, listOf("at", "night")) -> Said.PartOnly(i + 2, Part.NIGHT)
                else -> null
            }

        fun partAlone(i: Int): Said? = part(i)

        fun clock(i: Int): Said.Clock? {
            val lead = word(i) in CLOCK_LEADS
            val at = if (lead) i + 1 else i
            if (word(at) == "noon") return Said.Clock(at + 1, 12, part = Part.NOON)
            if (word(at) == "midnight") return Said.Clock(at + 1, 12, part = Part.NIGHT)
            around(at)?.let { (hour, minute, end) -> return half(end, hour, minute) }
            word(at)?.takeIf { ':' in it }?.let { time ->
                val (hour, minute) = time.split(':').map(String::toInt)
                return half(at + 1, hour, minute)
            }
            val (hour, end) = number(at) ?: return null
            val minutes = number(end)?.takeIf { it.first in 10..59 }
            val said = half(minutes?.second ?: end, hour, minutes?.first ?: 0) ?: return null
            val clear = said.part != null || word(said.end - 1) == "o'clock"
            return said.takeIf { clear || lead }
        }

        /** "half past five", "ten to six" */
        private fun around(i: Int): Triple<Int, Int, Int>? {
            val from = if (word(i) == "a") i + 1 else i
            val (minutes, after) =
                when (word(from)) {
                    "half" -> 30 to from + 1
                    "quarter" -> 15 to from + 1
                    else -> number(from) ?: return null
                }
            val way = if (word(after) == "minutes") after + 1 else after
            val (hour, end) = number(way + 1)?.takeIf { it.first in 1..12 } ?: return null
            return when (word(way)) {
                "past", "after" -> Triple(hour, minutes, end)
                "to", "before" -> Triple(if (hour == 1) 12 else hour - 1, 60 - minutes, end).takeIf { minutes in 1..59 }
                else -> null
            }
        }

        private fun half(end: Int, hour: Int, minute: Int): Said.Clock? {
            if (hour !in 0..23 || minute !in 0..59) return null
            val at = if (word(end) == "o'clock") end + 1 else end
            return when (word(at)) {
                "am" -> Said.Clock(at + 1, hour, minute, Part.MORNING)
                "pm" -> Said.Clock(at + 1, hour, minute, Part.AFTERNOON)
                else -> part(at)?.let { Said.Clock(it.end, hour, minute, it.part) } ?: Said.Clock(at, hour, minute)
            }
        }
    }

    private val HALF_MORE = listOf("and", "a", "half")
    private val AFTER_TOMORROW = listOf("day", "after", "tomorrow")
    private val CLOCK_LEADS = setOf("at", "by", "around")
}

/** Whether [phrase] stands at [i]. */
internal fun List<String>.has(i: Int, phrase: List<String>): Boolean = i + phrase.size <= size && phrase.indices.all { this[i + it] == phrase[it] }

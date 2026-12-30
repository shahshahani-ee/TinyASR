package app.tinyasr.notes.todo

import java.time.DayOfWeek
import java.time.LocalDate

/** Persian, spoken and written. Words joined by a half space are two words here. */
internal object Persian : Phrases {
    override val before = setOf("که", "تا", "و", "رو", "را", "برای", "لطفا", "خب", "خوب", "باشه", "مرسی", "ممنون", "حالا", "پس", "من", "بهم")
    override val after = setOf("که", "و", "رو", "را", "لطفا", "باشه", "مرسی", "ممنون", "در", "برای", "تا")
    override val beforeList = setOf("خب", "خوب", "این", "یه", "یک", "توی", "تو", "به", "من", "اضافه", "کن", "بنویس", "جدید")
    override val afterList = setOf("من", "م", "ام", "این", "اینه", "اینا", "ایناست", "هست", "است", "شامل", "اضافه", "کن")
    override val aboutList = setOf("رو", "را", "توی", "تو", "روی", "در", "از", "کجاست", "کو", "آماده", "هم", "که")
    override val and = "و"

    private val requests =
        (
            listOf("بنداز", "بینداز", "بیانداز", "بندازی", "بندازید", "بندازین", "بیار", "بیاور", "باشه", "باشد", "نره", "نرود").map { "یادم $it" } +
                listOf("کن", "کنی", "کنید", "کنین", "بکن").flatMap { listOf("یادآوری $it", "یاد آوری $it") } +
                listOf("یاد من بنداز", "یاد من بیار", "نذار یادم بره")
        ).map { it.split(' ') }
    private val leadsToRequest = listOf("به من", "به", "بهم", "لطفا").map { it.split(' ') }

    override fun reminder(words: List<String>, i: Int): Int? {
        requests.firstOrNull { words.has(i, it) }?.let { return i + it.size }
        val lead = leadsToRequest.firstOrNull { words.has(i, it) } ?: return null
        return reminder(words, i + lead.size)
    }

    private val lists = setOf("لیست", "فهرست")
    private val listsOf = setOf("خرید", "خریدها", "کار", "کارها", "کارهای", "سفر", "وسایل")
    private val listDays = setOf("امروز", "فردا")

    override fun list(words: List<String>, i: Int): Int? {
        if (words[i] !in lists || words.getOrNull(i + 1) !in listsOf) return null
        val end = if (words.getOrNull(i + 2) in setOf("ها", "های")) i + 3 else i + 2
        return if (words.getOrNull(end) in listDays) end + 1 else end
    }

    override fun time(words: List<String>, i: Int): Said? {
        val w = Words(words)
        return w.later(i) ?: w.clock(i) ?: w.day(i) ?: if (words[i] in leads) w.clock(i + 1) ?: w.day(i + 1) else null
    }

    private val leads = setOf("در", "برای", "واسه", "حدود", "حوالی", "سر", "راس", "تا", "روز")
    private val small =
        "صفر یک دو سه چهار پنج شش هفت هشت نه ده یازده دوازده سیزده چهارده پانزده شانزده هفده هجده نوزده"
            .split(' ').withIndex().associate { it.value to it.index } +
            mapOf("یه" to 1, "شیش" to 6, "پونزده" to 15, "شونزده" to 16, "هیفده" to 17, "هیجده" to 18, "هیژده" to 18)
    private val tens = mapOf("بیست" to 20, "سی" to 30, "چهل" to 40, "پنجاه" to 50)
    private val weekdays =
        mapOf(
            "شنبه" to DayOfWeek.SATURDAY,
            "یکشنبه" to DayOfWeek.SUNDAY,
            "دوشنبه" to DayOfWeek.MONDAY,
            "سهشنبه" to DayOfWeek.TUESDAY,
            "چهارشنبه" to DayOfWeek.WEDNESDAY,
            "چارشنبه" to DayOfWeek.WEDNESDAY,
            "پنجشنبه" to DayOfWeek.THURSDAY,
            "پنشنبه" to DayOfWeek.THURSDAY,
            "جمعه" to DayOfWeek.FRIDAY,
        )
    private val months =
        "فروردین اردیبهشت خرداد تیر مرداد شهریور مهر آبان آذر دی بهمن اسفند".split(' ').withIndex().associate { it.value to it.index + 1 }
    private val westernMonths =
        "ژانویه فوریه مارس آوریل مه ژوئن ژوئیه اوت سپتامبر اکتبر نوامبر دسامبر".split(' ').withIndex().associate { it.value to it.index + 1 } +
            mapOf("جولای" to 7, "آگوست" to 8)
    private val parts =
        mapOf(
            "صبح" to Part.MORNING,
            "ظهر" to Part.NOON,
            "بعدازظهر" to Part.AFTERNOON,
            "عصر" to Part.EVENING,
            "غروب" to Part.EVENING,
            "شب" to Part.NIGHT,
        )
    private val next = setOf("بعد", "بعدی", "دیگه", "دیگر", "آینده")

    /** Each function reads what starts at a place, or gives null. */
    private class Words(val words: List<String>) {
        private fun word(i: Int) = words.getOrNull(i)

        private fun number(i: Int): Pair<Int, Int>? {
            val word = word(i) ?: return null
            word.toIntOrNull()?.let { return it to i + 1 }
            small[word]?.let { return it to i + 1 }
            val ten = tens[word] ?: return null
            val one = small[word(i + 2)]?.takeIf { word(i + 1) == "و" && it in 1..9 } ?: return ten to i + 1
            return ten + one to i + 3
        }

        /** "پنج", "پنجم", "بیست و سوم", "15 ام" */
        private fun ordinal(i: Int): Pair<Int, Int>? {
            val word = word(i) ?: return null
            if (word == "اول" || word == "یکم") return 1 to i + 1
            tens[word]?.let { ten -> if (word(i + 1) == "و") small(word(i + 2))?.takeIf { it in 1..9 }?.let { return ten + it to i + 3 } }
            val (number, end) = small(word)?.let { it to i + 1 } ?: number(i) ?: return null
            return number to if (word(end) == "ام" || word(end) == "م") end + 1 else end
        }

        /** Of an ordinal, or of the number itself. */
        private fun small(word: String?): Int? =
            when (word) {
                null -> null
                "یکم" -> 1
                "سوم" -> 3
                else -> small[word] ?: small[word.removeSuffix("م")] ?: tens[word.removeSuffix("م")]
            }

        /** After "ی" that joins words: "شنبه‌ی هفته‌ی بعد" */
        private fun joined(i: Int) = if (word(i) == "ی" || word(i) == "ء") i + 1 else i

        /** Whether what starts at [i] means "from now", which "بعد از …" doesn't. */
        private fun isNext(i: Int) = word(i) in next && word(i + 1) != "از"

        fun later(i: Int): Said? {
            if (word(i) == "نیم" && word(i + 1) == "ساعت" && isNext(i + 2)) return Said.Later(i + 3, 30)
            val (number, unitAt) = number(i)?.takeIf { it.first <= MOST_COUNTED } ?: return null
            var end = unitAt + 1
            val unit = word(unitAt)
            var minutes = 0
            if (unit == "ساعت" && word(end) == "و") {
                val more = number(end + 1)
                if (word(end + 1) == "نیم" || word(end + 1) == "ربع") {
                    minutes = if (word(end + 1) == "نیم") 30 else 15
                    end += 2
                } else if (more != null && word(more.second) == "دقیقه") {
                    minutes = more.first
                    end = more.second + 1
                }
            }
            if (!isNext(end)) return null
            end++
            return when (unit) {
                "دقیقه", "دیقه" -> Said.Later(end, number.toLong())
                "ربع" -> Said.Later(end, number * 15L)
                "ساعت" -> Said.Later(end, number * 60L + minutes)
                "روز" -> withPart(end) { it.plusDays(number.toLong()) }
                "هفته" -> withPart(end) { it.plusWeeks(number.toLong()) }
                "ماه" -> withPart(end) { it.plusMonths(number.toLong()) }
                else -> null
            }
        }

        fun day(i: Int): Said.Day? {
            // "صبح فردا", "عصر روز جمعه"; "شب جمعه" is the evening before
            part(i)?.takeIf { it.part != Part.NIGHT }?.let { part ->
                val at = if (word(part.end) == "روز") part.end + 1 else part.end
                return plainDay(at)?.takeIf { it.part == null }?.let { Said.Day(it.end, part.part, it.on) }
            }
            return plainDay(i)
        }

        private fun plainDay(i: Int): Said.Day? {
            weekday(i)?.let { (day, end) ->
                val at = joined(end)
                if (word(at) == "هفته" && isNext(joined(at + 1))) return withPart(joined(at + 1) + 1, nextWeek(day, DayOfWeek.SATURDAY))
                return withPart(if (isNext(at)) at + 1 else end, coming(day))
            }
            return when (word(i)) {
                "امروز" -> withPart(i + 1) { it }
                "امشب" -> Said.Day(i + 1, Part.NIGHT) { it }
                "فردا" -> withPart(i + 1) { it.plusDays(1) }
                "فرداشب" -> Said.Day(i + 1, Part.NIGHT) { it.plusDays(1) }
                "پسفردا" -> withPart(i + 1) { it.plusDays(2) }
                "پس" -> if (word(i + 1) == "فردا") withPart(i + 2) { it.plusDays(2) } else null
                "هفته" -> if (isNext(joined(i + 1))) withPart(joined(i + 1) + 1) { it.plusWeeks(1) } else null
                "ماه" -> if (isNext(joined(i + 1))) withPart(joined(i + 1) + 1) { it.plusMonths(1) } else null
                else -> date(i)
            }
        }

        private fun weekday(i: Int): Pair<DayOfWeek, Int>? {
            weekdays[word(i)]?.let { return it to i + 1 }
            if (word(i + 1) != "شنبه") return null
            return weekdays[word(i) + "شنبه"]?.let { it to i + 2 }
        }

        private fun date(i: Int): Said.Day? {
            val (day, end) = ordinal(i) ?: return null
            val at = joined(end)
            val on = months[word(at)]?.let { comingPersianDate(it, day) } ?: westernMonths[word(at)]?.let { comingDate(it, day) } ?: return null
            return withPart(if (word(at + 1) == "ماه") at + 2 else at + 1, on)
        }

        private fun withPart(end: Int, on: (LocalDate) -> LocalDate?): Said.Day = part(end)?.let { Said.Day(it.end, it.part, on) } ?: Said.Day(end, null, on)

        private fun part(i: Int): Said.PartOnly? {
            if (words.has(i, AFTERNOON)) return Said.PartOnly(i + 3, Part.AFTERNOON)
            return parts[word(i)]?.let { Said.PartOnly(i + 1, it) }
        }

        fun clock(i: Int): Said.Clock? {
            val named = word(i) == "ساعت"
            val at = if (named) i + 1 else i
            before(at)?.let { (hour, minute, end) -> return half(end, hour, minute) }
            word(at)?.takeIf { ':' in it }?.let { time ->
                val (hour, minute) = time.split(':').map(String::toInt)
                return half(at + 1, hour, minute)
            }
            val (hour, end) = number(at) ?: return null
            val (minute, after) = minutes(end)
            val said = half(after, hour, minute) ?: return null
            // "سه شب" is three nights
            return said.takeIf { named || (it.part != null && it.part != Part.NIGHT && word(at) != "یه") }
        }

        /** "و نیم", "و بیست دقیقه" */
        private fun minutes(i: Int): Pair<Int, Int> {
            if (word(i) != "و") return 0 to i
            if (word(i + 1) == "نیم") return 30 to i + 2
            if (word(i + 1) == "ربع") return 15 to i + 2
            val (minutes, end) = number(i + 1)?.takeIf { it.first in 1..59 } ?: return 0 to i
            return minutes to if (word(end) == "دقیقه") end + 1 else end
        }

        /** "یه ربع به شش", "ده دقیقه به ساعت پنج" */
        private fun before(i: Int): Triple<Int, Int, Int>? {
            val (count, unit) = if (word(i) == "ربع") 1 to i else number(i) ?: return null
            val minutes =
                when (word(unit)) {
                    "ربع" -> count * 15
                    "دقیقه" -> count
                    else -> return null
                }
            if (word(unit + 1) != "به" || minutes !in 1..59) return null
            val at = if (word(unit + 2) == "ساعت") unit + 3 else unit + 2
            val (hour, end) = number(at)?.takeIf { it.first in 1..23 } ?: return null
            return Triple(if (hour == 1) 12 else hour - 1, 60 - minutes, end)
        }

        private fun half(end: Int, hour: Int, minute: Int): Said.Clock? {
            if (hour !in 0..23 || minute !in 0..59) return null
            val part = part(end) ?: return Said.Clock(end, hour, minute)
            return Said.Clock(part.end, hour, minute, part.part)
        }
    }

    private val AFTERNOON = listOf("بعد", "از", "ظهر")
}

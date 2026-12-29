package app.tinyasr.notes.todo

import java.time.LocalDateTime

/** Something to do that was said in a note: an item of the list called [list], or a reminder, [at] a time if one was said. */
data class Found(val list: String?, val text: String, val at: LocalDateTime?)

/** More minutes, days or months than this are not an appointment. */
internal const val MOST_COUNTED = 1000

/** A word as it is compared, and its place in the text. */
internal class Token(val text: String, val from: Int, val to: Int)

/** How people ask for reminders and lists in one language. Places are indices into the words of a sentence. */
internal interface Phrases {
    /** The end of a request to be reminded that starts at [i], or null. */
    fun reminder(words: List<String>, i: Int): Int?

    /** The end of the name of a list that starts at [i], or null. */
    fun list(words: List<String>, i: Int): Int?

    /** Something about a time that starts at [i]. */
    fun time(words: List<String>, i: Int): Said?

    /** Words that only lead to the task, or away from it. */
    val before: Set<String>
    val after: Set<String>

    /** Words around the name of a list: "my shopping list is …". */
    val beforeList: Set<String>
    val afterList: Set<String>

    /** The list itself is talked about: "the shopping list is on the table". */
    val aboutList: Set<String>
    val and: String
}

/**
 * Finds reminders ("remind me tomorrow at five to call Ali") and lists ("shopping list: milk, bread and eggs") in what
 * was said. Only clear requests count: missing one is better than a reminder nobody asked for.
 */
object Spoken {
    private val TOKEN = Regex("""\b[ap]\.\s?m\b\.?|\d{1,2}:\d{2}|\d+|[\p{L}\p{M}]+(?:'\p{L}+)*""")
    private val SENTENCE_END = Regex("""[.!?…](\s|$)|[؟\n]""")
    private val ITEM_END = Regex("""[,،;؛:.!?؟\n]""")
    private val MARKS = Regex("""\p{M}+""")

    private val ABBREVIATIONS = setOf("dr", "mr", "mrs", "ms", "st", "prof")

    private const val LONGEST_ITEM = 8
    private const val LONGEST_ITEM_SENTENCE = 4
    private const val MOST_ITEMS = 50

    /** How far before a request its time is looked for. */
    private const val TIME_BEFORE = 12

    private fun phrases(language: String): Phrases? =
        when (language) {
            "en" -> English
            "fa" -> Persian
            else -> null
        }

    /** What is found in [text], said at [now], in the order it was said. */
    fun read(text: String, language: String, now: LocalDateTime): List<Found> {
        val phrases = phrases(language) ?: return emptyList()
        return Reading(text, sentences(text), phrases, now).all()
    }

    /** Written the same way whoever wrote it; every character keeps its place. */
    private fun plain(c: Char): Char =
        when (c) {
            in '۰'..'۹' -> '0' + (c - '۰')
            in '٠'..'٩' -> '0' + (c - '٠')
            'ي', 'ى' -> 'ی'
            'ك' -> 'ک'
            'أ' -> 'ا'
            '’' -> '\''
            else -> c.lowercaseChar()
        }

    /** Whether a sentence of [text] ends between [last] and the word at [next]. */
    private fun ends(text: String, last: Token, next: Int): Boolean {
        val gap = text.substring(last.to, next)
        // the dot of "p.m." belongs to the word, and may end a sentence as well
        if (text[last.to - 1] == '.') return text[next].isUpperCase() || SENTENCE_END.containsMatchIn(gap)
        return SENTENCE_END.containsMatchIn(gap) && !(last.text in ABBREVIATIONS && gap.trim() == ".")
    }

    private fun sentences(text: String): List<List<Token>> {
        val plain = String(CharArray(text.length) { plain(text[it]) })
        val out = mutableListOf(mutableListOf<Token>())
        for (m in TOKEN.findAll(plain)) {
            val last = out.last().lastOrNull()
            if (last != null && ends(text, last, m.range.first)) out += mutableListOf<Token>()
            val short = if ('.' in m.value) m.value.filter { it.isLetter() } else m.value
            out.last() += Token(short.replace(MARKS, ""), m.range.first, m.range.last + 1)
        }
        return out.filter { it.isNotEmpty() }
    }

    private class Reading(val text: String, val sentences: List<List<Token>>, val phrases: Phrases, val now: LocalDateTime) {
        private class Request(val from: Int, val to: Int)

        /** Words that say when, and the others. */
        private class Timed(val moment: Moment, val rest: List<Token>)

        private val requests = sentences.map(::requests)

        fun all(): List<Found> {
            val out = mutableListOf<Found>()
            var i = 0
            while (i < sentences.size) {
                val list = if (requests[i].isEmpty()) list(i) else null
                if (list != null) {
                    out += list.first
                    i = list.second
                    continue
                }
                i = if (reminders(i, out)) i + 2 else i + 1
            }
            return out
        }

        private fun requests(sentence: List<Token>): List<Request> {
            val words = sentence.map { it.text }
            val out = mutableListOf<Request>()
            var i = 0
            while (i < words.size) {
                val end = phrases.reminder(words, i)
                if (end != null) out += Request(i, end)
                i = end ?: (i + 1)
            }
            return out
        }

        /** Adds the reminders of sentence [i]; true if the one after it belongs to them. */
        private fun reminders(i: Int, out: MutableList<Found>): Boolean {
            val sentence = sentences[i]
            val next = sentences.getOrNull(i + 1)?.takeIf { requests[i + 1].isEmpty() }
            var usedNext = false
            requests[i].forEachIndexed { r, request ->
                val last = r == requests[i].lastIndex
                val before = if (r == 0) sentence.subList(0, request.from) else emptyList()
                val after = timed(sentence.subList(request.to, if (last) sentence.size else requests[i][r + 1].from))
                var moment = after.moment
                var task = task(after.rest)
                if (task.isEmpty()) {
                    // "calling the bank, remind me tomorrow"
                    val all = timed(before)
                    if (moment.isEmpty) moment = all.moment
                    task = task(all.rest)
                } else if (moment.isEmpty) {
                    moment = timeAtEnd(before)
                }
                if (last && next != null) {
                    val following = timed(next)
                    if (task.isEmpty()) {
                        task = task(following.rest)
                        if (moment.isEmpty) moment = following.moment
                        usedNext = true
                    } else if (moment.isEmpty && !following.moment.isEmpty && following.rest.isEmpty()) {
                        moment = following.moment
                        usedNext = true
                    }
                }
                if (task.isNotEmpty()) out += Found(null, written(task), moment.after(now))
            }
            return usedNext
        }

        private fun timed(tokens: List<Token>): Timed {
            val words = tokens.map { it.text }
            var moment = Moment()
            val rest = mutableListOf<Token>()
            var i = 0
            while (i < tokens.size) {
                val said = phrases.time(words, i)
                val more = said?.let(moment::with)
                if (more == null) {
                    rest += tokens[i++]
                } else {
                    moment = more
                    i = said.end
                }
            }
            return Timed(moment, rest)
        }

        /** The time said right before a request: "tomorrow at five, remind me …" */
        private fun timeAtEnd(tokens: List<Token>): Moment {
            val near = tokens.takeLast(TIME_BEFORE).dropLastWhile { it.text in phrases.before }
            return near.indices.map { timed(near.drop(it)) }.firstOrNull { it.rest.isEmpty() }?.moment ?: Moment()
        }

        private fun task(tokens: List<Token>) = tokens.dropWhile { it.text in phrases.before }.dropLastWhile { it.text in phrases.after }

        /** The items of the list that sentence [i] begins, and the sentence after it. */
        private fun list(i: Int): Pair<List<Found>, Int>? {
            val sentence = sentences[i]
            val words = sentence.map { it.text }
            val start = words.indices.firstOrNull { phrases.list(words, it) != null } ?: return null
            var end = phrases.list(words, start)!!
            // "shopping list for tomorrow: …"
            val colon = (end - 1..minOf(end + 2, words.lastIndex)).firstOrNull { ':' in gap(sentence, it) }
            if (colon == null && words.subList(0, start).any { it !in phrases.beforeList }) return null
            if (colon != null) end = colon + 1
            val name = text.substring(sentence[start].from, sentence[end - 1].to)
            while (end < words.size && words[end] in phrases.afterList) end++
            if (words.getOrNull(end) in phrases.aboutList) return null

            var next = i + 1
            var items = items(sentence.drop(end))
            if (end == words.size) {
                while (next < sentences.size && sentences[next].size <= LONGEST_ITEM_SENTENCE && requests[next].isEmpty()) items += items(sentences[next++])
            }
            items = items.takeWhile { it.size <= LONGEST_ITEM }.take(MOST_ITEMS)
            if (items.size < 2) return null
            return items.map { Found(capital(name), written(it), null) } to next
        }

        private fun items(tokens: List<Token>): List<List<Token>> {
            val parts = split(tokens) { ITEM_END.containsMatchIn(gap(tokens, it)) }
            // after commas, "and" stands only before the last one
            val last = parts.lastOrNull() ?: return emptyList()
            val ends = split(last) { last.getOrNull(it + 1)?.text == phrases.and }
            return (parts.dropLast(1) + ends).map { item -> item.dropWhile { it.text == phrases.and } }.filter { it.isNotEmpty() }
        }

        private fun split(tokens: List<Token>, after: (Int) -> Boolean): List<List<Token>> {
            val out = mutableListOf<List<Token>>()
            var from = 0
            for (i in tokens.indices) {
                if (i == tokens.lastIndex || after(i)) {
                    out += tokens.subList(from, i + 1)
                    from = i + 1
                }
            }
            return out
        }

        /** What is written between a word and the next one. */
        private fun gap(tokens: List<Token>, i: Int): String = tokens.getOrNull(i + 1)?.let { text.substring(tokens[i].to, it.from) }.orEmpty()

        /** The words as they are in the text, also when some between them were left out. */
        private fun written(tokens: List<Token>): String =
            capital(
                buildString {
                    tokens.forEachIndexed { i, token ->
                        val last = tokens.getOrNull(i - 1)
                        if (last != null) {
                            val between = text.substring(last.to, token.from)
                            append(if (between.any { it.isLetterOrDigit() }) " " else between)
                        }
                        append(text, token.from, token.to)
                    }
                },
            )

        private fun capital(s: String) = s.replaceFirstChar { it.titlecase() }
    }
}

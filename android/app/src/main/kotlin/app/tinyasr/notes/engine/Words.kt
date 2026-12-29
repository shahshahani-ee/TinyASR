package app.tinyasr.notes.engine

/**
 * A word and when it is heard, in hundredths of a second. [join]: written without a space before it (Chinese, Khmer).
 * Paragraph breaks are words too, made of newlines.
 */
data class Word(val text: String, val start: Int, val end: Int, val join: Boolean = false) {
    val isBreak get() = text.isNotEmpty() && text.all { it == '\n' }
}

/** A word's place in the text of all of them. */
data class Placed(val word: Word, val from: Int, val to: Int)

object Words {
    private val TOKEN = Regex("""\s*\n\s*|\S+""")

    /** A line for each word: text, start, end, join; also what the Rust library writes (native/src/words.rs). */
    fun encode(words: List<Word>): String =
        buildString {
            for (w in words) {
                append(w.text.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t"))
                append('\t').append(w.start).append('\t').append(w.end).append('\t').append(if (w.join) 1 else 0).append('\n')
            }
        }

    fun decode(lines: String): List<Word> =
        lines.lineSequence().filter { it.isNotEmpty() }.map { line ->
            val (text, start, end, join) = line.split('\t')
            Word(unescape(text), start.toInt(), end.toInt(), join == "1")
        }.toList()

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        return buildString {
            var i = 0
            while (i < s.length) {
                val c = s[i++]
                if (c != '\\' || i == s.length) {
                    append(c)
                } else {
                    append(when (val e = s[i++]) { 'n' -> '\n'; 't' -> '\t'; else -> e })
                }
            }
        }
    }

    /** Where each word goes when they are written out. */
    fun place(words: List<Word>): List<Placed> {
        var at = 0
        var afterBreak = true
        return words.map { w ->
            val from = if (w.join || w.isBreak || afterBreak) at else at + 1
            at = from + w.text.length
            afterBreak = w.isBreak
            Placed(w, from, at)
        }
    }

    fun text(words: List<Word>): String =
        buildString {
            for ((w, from) in place(words)) {
                if (from > length) append(' ')
                append(w.text)
            }
        }

    /** Paragraphs without the breaks between them. */
    fun paragraphs(words: List<Word>): List<List<Word>> {
        val out = mutableListOf<List<Word>>()
        var from = 0
        for (i in 0..words.size) {
            if (i == words.size || words[i].isBreak) {
                if (i > from) out += words.subList(from, i)
                from = i + 1
            }
        }
        return out
    }

    /**
     * The words of [text], which somebody made by changing the text of [words]. Those before and after the change keep
     * their times; new ones share the time of what they replace.
     */
    fun reword(words: List<Word>, text: String): List<Word> {
        val old = text(words)
        if (old == text) return words
        val placed = place(words)
        val same = old.commonPrefixWith(text).length
        val rest = minOf(old.length, text.length) - same
        val sameEnd = old.commonSuffixWith(text).length.coerceAtMost(rest)
        val shift = text.length - old.length

        val before = placed.takeWhile { it.to < same || (it.to == same && (same == text.length || text[same].isWhitespace())) }
        val after =
            placed.drop(before.size).takeLastWhile {
                val start = old.length - sameEnd
                it.from > start || (it.from == start && startsCleanly(it.word, text, start + shift))
            }
        val replaced = words.subList(before.size, words.size - after.size)
        val from = before.lastOrNull()?.to ?: 0
        val to = after.firstOrNull()?.let { it.from + shift } ?: text.length

        val earliest = replaced.firstOrNull()?.start ?: before.lastOrNull()?.word?.end ?: 0
        val latest = replaced.lastOrNull()?.end ?: after.firstOrNull()?.word?.start ?: earliest
        return before.map { it.word } + tokens(text, from, to, earliest, maxOf(earliest, latest)) + after.map { it.word }
    }

    /** Whether [word], found again at [at], is still written apart from what comes before it as it was. */
    private fun startsCleanly(word: Word, text: String, at: Int): Boolean =
        word.isBreak || at == 0 || text[at - 1].isWhitespace() != word.join

    private fun tokens(text: String, from: Int, to: Int, start: Int, end: Int): List<Word> {
        val found = TOKEN.findAll(text.substring(from, to)).toList()
        return found.mapIndexed { i, m ->
            val at = from + m.range.first
            val broken = '\n' in m.value
            Word(
                text = if (broken) m.value.filter { it == '\n' } else m.value,
                start = start + (end - start) * i / found.size,
                end = start + (end - start) * (i + 1) / found.size,
                join = !broken && at > 0 && !text[at - 1].isWhitespace(),
            )
        }
    }
}

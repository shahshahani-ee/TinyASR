package app.tinyasr.notes.ask

import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.Words
import kotlin.math.ln

data class Sentence(val text: String, val atMs: Long)

/** A note as it can be asked about. */
data class NoteText(val id: Long, val createdAt: Long, val title: String?, val sentences: List<Sentence>)

/** A sentence that is sent, under the [number] an answer refers to it by. */
data class Line(val number: Int, val noteId: Long, val createdAt: Long, val title: String?, val atMs: Long, val text: String)

/** Decides on the phone what of the notes is sent for a question. */
object Passages {
    private const val LONGEST_SENTENCE = 300
    private const val PASSAGE = 1_000

    /** How much of the room goes to what fits the question; the rest is for the newest notes ("what did I do this week?"). */
    private const val FITTING_SHARE = 0.6
    private const val STEM = 5
    private const val TITLE_WEIGHT = 2
    private val SENTENCE_END = Regex("""[.!?…؟。！？।]["'”’»)\]」』]*$""")
    private val TOKEN = Regex("""[\p{L}\p{N}]+""")
    private val MARKS = Regex("""[\p{Mn}\u200C\u0640]""")

    fun sentences(words: List<Word>): List<Sentence> {
        val out = mutableListOf<Sentence>()
        var from = 0
        var length = 0
        fun end(to: Int) {
            if (to > from) out += Sentence(Words.text(words.subList(from, to)).trim(), words[from].start * 10L)
            from = to
            length = 0
        }
        words.forEachIndexed { i, word ->
            if (word.isBreak) {
                end(i)
                from = i + 1
                return@forEachIndexed
            }
            if (length > 0 && length + word.text.length > LONGEST_SENTENCE) end(i)
            length += word.text.length + 1
            if (SENTENCE_END.containsMatchIn(word.text)) end(i + 1)
        }
        end(words.size)
        return out
    }

    /** Neighbouring sentences of one note. */
    private class Passage(val note: NoteText, val first: Int, val sentences: List<Sentence>) {
        val length = sentences.sumOf { it.text.length }
        val terms by lazy { terms(sentences.joinToString(" ") { it.text }).groupingBy { it }.eachCount() }
        val title by lazy { terms(note.title.orEmpty()).toSet() }

        /** How many sentences there are to the nearer end of the note. */
        val inside = minOf(first, note.sentences.size - first - sentences.size)

        fun has(term: String) = term in terms || term in title
    }

    /** Up to [most] characters of [notes]: first what fits [question], then the newest; in the order it was said. */
    fun choose(question: String, notes: List<NoteText>, most: Int): List<Line> {
        val passages = notes.flatMap(::passages)
        val taken = mutableSetOf<Passage>()
        var room = most
        fun take(from: List<Passage>, leave: Int) {
            for (passage in from) {
                if (passage in taken || room - passage.length < leave) continue
                taken += passage
                room -= passage.length
            }
        }
        if (passages.sumOf { it.length } > most) take(fitting(question, passages), leave = most - (most * FITTING_SHARE).toInt())
        // of a note that is too long, how it begins and ends says more than its middle
        take(passages.sortedWith(compareByDescending<Passage> { it.note.createdAt }.thenBy { it.inside }), leave = 0)
        return taken
            .sortedWith(compareBy({ it.note.createdAt }, { it.note.id }, { it.first }))
            .flatMap { passage -> passage.sentences.map { passage.note to it } }
            .mapIndexed { i, (note, sentence) -> Line(i + 1, note.id, note.createdAt, note.title, sentence.atMs, sentence.text) }
    }

    private fun passages(note: NoteText): List<Passage> {
        val out = mutableListOf<Passage>()
        var from = 0
        var length = 0
        note.sentences.forEachIndexed { i, sentence ->
            if (length > 0 && length + sentence.text.length > PASSAGE) {
                out += Passage(note, from, note.sentences.subList(from, i))
                from = i
                length = 0
            }
            length += sentence.text.length
        }
        if (length > 0) out += Passage(note, from, note.sentences.subList(from, note.sentences.size))
        return out
    }

    /** Those with words of the question, best first. Words that are in few passages say more than those that are in many. */
    private fun fitting(question: String, passages: List<Passage>): List<Passage> {
        val weights = terms(question).distinct().associateWith { term -> ln((passages.size + 1.0) / (passages.count { it.has(term) } + 0.5)) }
        return passages
            .map { passage ->
                passage to weights.entries.sumOf { (term, weight) ->
                    val count = passage.terms[term] ?: 0
                    // saying a word ten times doesn't make it ten times as fitting
                    weight.coerceAtLeast(0.0) * (count / (count + 1.0) + if (term in passage.title) TITLE_WEIGHT else 0)
                }
            }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Passage, Double>> { it.second }.thenByDescending { it.first.note.createdAt })
            .map { it.first }
    }

    /**
     * What words are compared by: their beginnings, so that "promise" finds "promised"; pairs of characters in
     * languages without spaces.
     */
    private fun terms(text: String): List<String> {
        val plain = text.lowercase().replace('ي', 'ی').replace('ك', 'ک').replace(MARKS, "")
        return TOKEN.findAll(plain).flatMap { token ->
            val word = token.value
            when {
                word.any(::isWrittenWithoutSpaces) -> if (word.length == 1) listOf(word) else word.windowed(2)
                word.length > 1 -> listOf(word.take(STEM))
                else -> emptyList()
            }
        }.toList()
    }

    private fun isWrittenWithoutSpaces(c: Char) =
        when (Character.UnicodeScript.of(c.code)) {
            Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA,
            Character.UnicodeScript.THAI,
            Character.UnicodeScript.KHMER,
            Character.UnicodeScript.LAO,
            Character.UnicodeScript.MYANMAR,
            -> true
            else -> false
        }
}

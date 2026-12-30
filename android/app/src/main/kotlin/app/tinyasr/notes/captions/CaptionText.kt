package app.tinyasr.notes.captions

import app.tinyasr.notes.engine.Word
import kotlin.math.abs

/** A line of captions, with a number of its own. [open] words, always last, may still change. */
data class CaptionLine(val id: Long, val words: List<Word>, val open: List<Word> = emptyList(), val ended: Boolean = false)

/** What was said last, a line for each sentence. Old lines are forgotten. */
data class CaptionText(private val settled: List<CaptionLine> = emptyList(), private val open: List<Word> = emptyList()) {
    val isEmpty get() = settled.isEmpty() && open.isEmpty()

    /** What to show, the newest last. No line is empty. */
    val shown: List<CaptionLine> by lazy {
        val last = settled.lastOrNull()
        when {
            open.isEmpty() -> settled
            last == null || last.ended -> settled + CaptionLine(nextId(settled), emptyList(), open)
            else -> settled.dropLast(1) + last.copy(open = open)
        }
    }

    /** [words] take the place of what was open before. */
    fun open(words: List<Word>): CaptionText = copy(open = words.filterNot { it.isBreak })

    /** [words] are final; open ones come again, with [open]. */
    fun settle(words: List<Word>): CaptionText = CaptionText(words.fold(settled, ::add).takeLast(MOST_LINES))

    /** Nothing more belongs to what was said so far. */
    fun end(): CaptionText {
        val last = shown.lastOrNull() ?: return this
        if (last.ended) return this
        return CaptionText(shown.dropLast(1) + CaptionLine(last.id, last.words + last.open, ended = true))
    }

    private fun add(lines: List<CaptionLine>, word: Word): List<CaptionLine> {
        val last = lines.lastOrNull()?.takeUnless { it.ended }
        if (word.isBreak) return if (last == null) lines else lines.dropLast(1) + last.copy(ended = true)
        val words = last?.words.orEmpty() + word
        val line = CaptionLine(last?.id ?: nextId(lines), words, ended = ends(words))
        return (if (last == null) lines else lines.dropLast(1)) + line
    }

    private fun nextId(lines: List<CaptionLine>) = (lines.lastOrNull()?.id ?: 0) + 1

    /** Very short sentences share a line with the next one; that also keeps “Dr.” with its name. */
    private fun ends(words: List<Word>) = (words.size >= SHORTEST_LINE && words.last().text.last() in SENTENCE_ENDS) || words.size >= LONGEST_LINE

    companion object {
        /** Some ten minutes to scroll back to. */
        const val MOST_LINES = 200
        private const val SHORTEST_LINE = 4
        private const val LONGEST_LINE = 40
        private const val SENTENCE_ENDS = ".!?…。！？؟।۔"
    }
}

/** How large captions are written, for reading from a distance or without glasses. */
enum class TextSize(val sp: Int) {
    SMALL(24),
    MEDIUM(30),
    LARGE(38),
    LARGER(48),
    HUGE(60),
    LARGEST(76),
    ;

    val larger get() = entries.getOrNull(ordinal + 1)
    val smaller get() = entries.getOrNull(ordinal - 1)

    companion object {
        /** The one nearest to [sp]. */
        fun of(sp: Int): TextSize = entries.minBy { abs(it.sp - sp) }
    }
}

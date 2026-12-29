package app.tinyasr.notes.note

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** Names are stored: add to them, never rename. */
enum class NoteStatus {
    /** Being recorded, or cut off while it was. */
    RECORDING,

    /** Recorded, but not (completely) written down yet. */
    PENDING,

    DONE,
}

/**
 * [words] ([app.tinyasr.notes.engine.Words.encode]) is the content; [text] is the same as plain text and [search] in
 * lower case together with the title. [title] is null until somebody chooses one.
 */
@Entity(tableName = "note")
data class Note(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long,
    val language: String,
    val status: NoteStatus,
    @ColumnInfo(defaultValue = "0") val durationMs: Long = 0,
    val title: String? = null,
    @ColumnInfo(defaultValue = "") val text: String = "",
    @ColumnInfo(defaultValue = "") val words: String = "",
    @ColumnInfo(defaultValue = "") val search: String = "",
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
)

/**
 * What the list shows. [excerpt] is from the start, or from around what was searched for. [reminder]: when the next one
 * is due.
 */
data class NoteSummary(
    val id: Long,
    val createdAt: Long,
    val durationMs: Long,
    val status: NoteStatus,
    val title: String?,
    val opening: String,
    val excerpt: String,
    val reminder: Long?,
)

object Titles {
    private const val LONGEST = 60
    private const val OPENING = "\"'“‘«„(¿¡「『"
    private val SENTENCE_END = Regex("""[.!?…]+(\s|$)|[。！？؟।]|\n""")

    /** A title for a note without one: its first sentence, or as much of it as fits. */
    fun from(text: String): String? {
        val start = text.trimStart()
        val end = SENTENCE_END.find(start)?.range?.first ?: start.length
        val sentence = start.substring(0, end).trim()
        if (sentence.length <= LONGEST) return sentence.ifEmpty { null }
        val cut = sentence.lastIndexOf(' ', LONGEST).takeIf { it > LONGEST / 2 } ?: LONGEST
        return sentence.substring(0, cut).trimEnd(',', ';', ':', ' ') + "…"
    }

    /** What follows [title], as made by [from], in [text]: without the mark that ended the sentence, in any script. */
    fun rest(text: String, title: String): String =
        text.trimStart().drop(title.trimEnd('…').length).trimStart { !it.isLetterOrDigit() && it !in OPENING }
}

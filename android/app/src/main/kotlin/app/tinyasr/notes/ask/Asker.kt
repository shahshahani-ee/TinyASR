package app.tinyasr.notes.ask

import app.tinyasr.notes.engine.Words
import app.tinyasr.notes.note.NoteRepository
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [read]: the notes something of was sent to [provider] at [address], newest first, each by one of its lines. */
data class Answered(val question: String, val parts: List<AnswerPart>, val read: List<Line>, val provider: AiProvider, val address: String)

/** Answers questions from the notes. Everything here throws [AiException] when it can't. */
class Asker(private val notes: NoteRepository, private val settings: AskSettings, private val clients: Map<AiProvider, AiClient> = online()) {
    private fun client(access: AiAccess) = clients.getValue(access.provider)

    suspend fun ask(question: String, before: List<Answered>): Answered = guarded {
        val access = settings.access()
        // what one provider answered is none of another's business
        val earlier =
            before.filter { it.provider == access.provider && it.address == access.address }.takeLast(REMEMBERED)
                .map { it.question to it.parts.joinToString(" ") { part -> part.text } }
        // "and when?" is about what was asked before
        val about = (earlier.takeLast(1).map { it.first } + question).joinToString(" ")
        val lines = withContext(Dispatchers.Default) { Passages.choose(about, texts(), MOST_CHARACTERS) }
        if (lines.isEmpty()) throw AiException(AiProblem.NOTHING_WRITTEN)
        val reply = client(access).ask(access, Prompt.SYSTEM, Prompt.user(question, lines, earlier, ZonedDateTime.now()), Prompt.SCHEMA)
        Answered(question, Answer.read(reply, lines), lines.distinctBy { it.noteId }.reversed(), access.provider, access.address)
    }

    private suspend fun texts(): List<NoteText> =
        notes.written().mapNotNull { id ->
            val note = notes.get(id) ?: return@mapNotNull null
            NoteText(id, note.createdAt, note.title, Passages.sentences(Words.decode(note.words)))
        }

    /** Tries it with a question about nothing: key, model, and whether it can answer in the form that is needed. */
    suspend fun check(access: AiAccess) = guarded {
        if (!isPlausibleModel(access.model)) throw AiException(AiProblem.BAD_MODEL_NAME)
        Answer.read(client(access).ask(access, "You are checking that a connection works.", """Reply with this JSON: {"answer": [{"text": "OK", "lines": []}]}""", Prompt.SCHEMA), emptyList())
    }

    suspend fun models(access: AiAccess): List<String> = guarded { client(access).models(access).sorted() }

    /** Whatever else goes wrong, in the database or in a library, is no reason for the app to end. */
    private suspend fun <T> guarded(work: suspend () -> T): T =
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiException) {
            throw e
        } catch (e: RuntimeException) {
            throw AiException(AiProblem.UNKNOWN, cause = e)
        }

    companion object {
        /** Some 20 pages. */
        const val MOST_CHARACTERS = 40_000

        /** So many answers before, for questions that follow on them. */
        const val REMEMBERED = 3

        fun online(): Map<AiProvider, AiClient> =
            mapOf(AiProvider.ANTHROPIC to Claude(), AiProvider.OPENAI_COMPATIBLE to OpenAiCompatible(), AiProvider.GEMINI to Gemini())
    }
}

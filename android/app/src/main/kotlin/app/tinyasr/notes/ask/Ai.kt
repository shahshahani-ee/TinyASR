package app.tinyasr.notes.ask

import kotlinx.serialization.json.JsonObject

/** Whom the notes are sent to. Names are stored: add to them, never rename. [model]: a good one to start with, if known. */
enum class AiProvider(val model: String) {
    ANTHROPIC("claude-opus-5-6"),

    /** Any server that speaks like OpenAI: OpenAI itself, OpenRouter, Groq, … */
    OPENAI_COMPATIBLE(""),
    GEMINI(""),
}

/** What is needed to ask an AI. [address] is only for [AiProvider.OPENAI_COMPATIBLE]. */
data class AiAccess(val provider: AiProvider, val key: String, val model: String, val address: String) {
    override fun toString() = "AiAccess($provider, $model)"
}

/** What can go wrong, as far as somebody can do something about it. */
enum class AiProblem {
    NO_KEY,

    /** The phone can't encrypt it. */
    KEY_NOT_STORED,

    /** There is no text to answer from. */
    NOTHING_WRITTEN,
    BAD_KEY,
    NO_CREDIT,
    RATE_LIMIT,

    /** The free requests of today are used up. */
    DAILY_LIMIT,

    /** A free model is used up for everybody, not for this key. */
    BUSY_SHARED,
    BAD_MODEL_NAME,
    MODEL_NOT_FOUND,

    /** The model exists, but nobody runs it right now. */
    MODEL_DOWN,

    /** A model for something other than writing. */
    NOT_CHAT_MODEL,

    /** The account's privacy settings exclude everybody who runs this model. */
    DATA_POLICY,
    REGION,
    BAD_ADDRESS,
    BAD_REQUEST,
    TOO_LONG,
    OFFLINE,
    SLOW,
    SERVER,
    REFUSED,
    EMPTY_ANSWER,
    UNKNOWN,
}

/** [said]: the provider's own words, for people and not for the log, because they may repeat what was sent. */
class AiException(val problem: AiProblem, val said: String? = null, cause: Throwable? = null) : Exception(problem.name, cause)

interface AiClient {
    /** The names of the models that can be used with this key. */
    suspend fun models(access: AiAccess): List<String>

    /** Asks for JSON in the form of [schema], and returns what came; whoever asks checks it. Throws [AiException]. */
    suspend fun ask(access: AiAccess, system: String, user: String, schema: JsonObject): String
}

/** Anything else is usually text that was pasted by mistake. */
fun isPlausibleModel(name: String) = Regex("[A-Za-z0-9._:/@+-]{1,160}").matches(name)

/** Leaves room for thinking before the answer, which counts too. */
const val MOST_TOKENS = 16_000

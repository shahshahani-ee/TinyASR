package app.tinyasr.notes.ask

import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** For the providers without a library of their own. */
internal object Http {
    private const val LONGEST_REPLY = 8L * 1024 * 1024
    private val LOOPBACK = setOf("127.0.0.1", "localhost")

    /** Not redirected: the key would be shown to whoever is at the other address. */
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(ANSWER_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    /** Only encrypted, except to this phone itself. */
    fun address(text: String): HttpUrl {
        val url = text.trim().trimEnd('/').toHttpUrlOrNull() ?: throw AiException(AiProblem.BAD_ADDRESS)
        if (!url.isHttps && url.host !in LOOPBACK) throw AiException(AiProblem.BAD_ADDRESS)
        return url
    }

    /** Gets, or posts [body]. */
    suspend fun send(url: HttpUrl, headers: Map<String, String>, body: JsonObject? = null): JsonElement? {
        val request =
            try {
                Request.Builder().url(url).apply {
                    headers.forEach { (name, value) -> header(name, value) }
                    if (body != null) post(body.toString().toRequestBody("application/json".toMediaType()))
                }.build()
            } catch (_: IllegalArgumentException) {
                // a key with characters that can't be in one; the message would repeat it
                throw AiException(AiProblem.BAD_KEY)
            }
        val (status, text) =
            try {
                client.newCall(request).result { it.code to it.peekBody(LONGEST_REPLY).string() }
            } catch (e: IOException) {
                throw AiException(problemFor(e), cause = e)
            }
        if (status in 300..399) throw AiException(AiProblem.BAD_ADDRESS)
        if (status >= 400) throw AiException(problemFor(status, text), said(text))
        return parse(text)
    }

    /** Stops the request too when nobody waits for it any more. */
    private suspend fun <T> Call.result(read: (Response) -> T): T =
        suspendCancellableCoroutine { waiting ->
            waiting.invokeOnCancellation { cancel() }
            enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)

                    override fun onResponse(call: Call, response: Response) = waiting.resumeWith(runCatching { response.use(read) })
                },
            )
        }

    fun parse(text: String): JsonElement? =
        try {
            Json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            null
        } catch (_: StackOverflowError) {
            // endless brackets: not an answer either
            null
        }

    /** The message in an error, wherever it is. OpenRouter hides the reason of whoever runs the model behind its own. */
    private fun said(text: String): String? {
        val root = parse(text)
        val error = root["error"]
        val message = error.text ?: error["message"].text ?: root["message"].text
        val reason = error["metadata"]["raw"].text
        return shortened(if (reason != null && message.orEmpty().startsWith("Provider returned error")) reason else message)
    }

    fun shortened(message: String?): String? = message?.trim()?.ifEmpty { null }?.let { if (it.length > LONGEST_SAID) it.take(LONGEST_SAID) + "…" else it }

    private const val LONGEST_SAID = 240
}

internal const val CONNECT_SECONDS = 20L
internal const val ANSWER_SECONDS = 180L

// Replies come from outside: anything may be missing, or something else.
internal operator fun JsonElement?.get(name: String): JsonElement? = (this as? JsonObject)?.get(name)

internal val JsonElement?.items: List<JsonElement> get() = (this as? JsonArray).orEmpty()

internal val JsonElement?.text: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

internal fun problemFor(e: IOException): AiProblem =
    when (e) {
        is SocketTimeoutException -> AiProblem.SLOW
        is InterruptedIOException -> AiProblem.SLOW
        is UnknownServiceException -> AiProblem.BAD_ADDRESS // unencrypted, which Android doesn't allow
        else -> AiProblem.OFFLINE
    }

/**
 * What an error means. The text says more than the status: Gemini has 400 for a bad key, OpenRouter 404 for a model
 * that is down and 429 with a hint about credits for the daily limit. So the order matters.
 */
internal fun problemFor(status: Int, text: String): AiProblem {
    val said = text.lowercase()
    fun has(vararg parts: String) = parts.any { it in said }
    return when {
        has("location is not supported", "unsupported_country", "country, region", "not available in your region", "unsupported region") -> AiProblem.REGION
        status == 401 || has("api_key_invalid", "api key not valid", "invalid api key", "incorrect api key", "invalid x-api-key", "no auth credentials") -> AiProblem.BAD_KEY
        has("free-models-per-day", "per_day", "perday", "per day") && (status == 429 || has("quota", "rate limit")) -> AiProblem.DAILY_LIMIT
        has("rate-limited upstream", "rate limited upstream") -> AiProblem.BUSY_SHARED
        status == 402 || has("insufficient_quota", "insufficient credits", "insufficient balance", "credit balance", "billing", "requires more credits") -> AiProblem.NO_CREDIT
        has("data policy") -> AiProblem.DATA_POLICY
        has("embedding model", "/embeddings", "not supported for generatecontent", "does not support chat", "not a chat model") -> AiProblem.NOT_CHAT_MODEL
        has("context length", "context window", "maximum context", "prompt is too long", "too many tokens") -> AiProblem.TOO_LONG
        has("not a valid model", "model_not_found", "invalid model") || (has("model") && has("not found", "does not exist")) -> AiProblem.MODEL_NOT_FOUND
        has("no endpoints found", "no allowed providers") || (status == 404 && has("provider returned error")) -> AiProblem.MODEL_DOWN
        status == 403 -> AiProblem.BAD_KEY
        status == 404 -> AiProblem.MODEL_NOT_FOUND
        status == 429 -> AiProblem.RATE_LIMIT
        status == 408 || status == 504 -> AiProblem.SLOW
        status >= 500 -> AiProblem.SERVER
        status == 400 || status == 422 -> AiProblem.BAD_REQUEST
        else -> AiProblem.UNKNOWN
    }
}

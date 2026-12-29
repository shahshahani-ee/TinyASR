package app.tinyasr.notes.ask

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.MessageCreateParams
import com.anthropic.models.models.ModelListParams
import java.io.IOException
import java.time.Duration
import kotlin.jvm.optionals.getOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Claude, with Anthropic's own library. */
class Claude(private val address: String = "https://api.anthropic.com") : AiClient {
    private val requests = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override suspend fun models(access: AiAccess): List<String> =
        call(access.key) { client -> client.models().list(ModelListParams.builder().limit(MOST_MODELS).build()).data().map { it.id() } }

    override suspend fun ask(access: AiAccess, system: String, user: String, schema: JsonObject): String =
        call(access.key) { client ->
            fun send(plain: Boolean): BetaMessage {
                ensureActive()
                return client.beta().messages().create(message(access.model, system, user, schema.takeUnless { plain }))
            }
            var reply =
                try {
                    send(plain = false)
                } catch (e: AnthropicServiceException) {
                    // older models know neither effort nor schemas; the instructions describe the form too
                    if (problemFor(e) != AiProblem.BAD_REQUEST) throw e
                    send(plain = true)
                }
            if (reply.stop == "schema_enforcement_failed") reply = send(plain = false)
            when (reply.stop) {
                "end_turn" -> reply.answer
                "refusal" -> throw AiException(AiProblem.REFUSED)
                else -> throw AiException(AiProblem.EMPTY_ANSWER)
            }
        }

    private fun message(model: String, system: String, user: String, schema: JsonObject?): MessageCreateParams {
        val message = MessageCreateParams.builder().model(model).maxTokens(MOST_TOKENS.toLong()).system(system).addUserMessage(user)
        if (schema != null) {
            val form = BetaJsonOutputFormat.Schema.builder()
            schema.forEach { (name, value) -> form.putAdditionalProperty(name, JsonValue.from(value.plain())) }
            message.outputConfig(
                BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.MEDIUM)
                    .format(BetaJsonOutputFormat.builder().schema(form.build()).build())
                    .build(),
            )
            // a question that is declined by mistake is answered by another model
            if (model in WITH_FALLBACK) message.addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01).fallbacksDefault()
        }
        return message.build()
    }

    private val BetaMessage.stop get() = stopReason().getOrNull()?.asString()

    /** Before a change of model there may be half an answer of the first one. */
    private val BetaMessage.answer get() = content().takeLastWhile { !it.isFallback() }.mapNotNull { it.text().getOrNull()?.text() }.joinToString("")

    private suspend fun <T> call(key: String, block: CoroutineScope.(AnthropicClient) -> T): T {
        // refused here, because the library's message would repeat it
        if (key.any { it !in '!'..'~' }) throw AiException(AiProblem.BAD_KEY)
        // the library can't be interrupted: who stops waiting leaves it to finish the request it is at, but nothing more is sent
        val request =
            requests.async {
                val client = AnthropicOkHttpClient.builder().baseUrl(address).apiKey(key).maxRetries(0).timeout(Duration.ofSeconds(ANSWER_SECONDS)).build()
                try {
                    block(client)
                } finally {
                    client.close()
                }
            }
        return try {
            request.await()
        } catch (e: CancellationException) {
            request.cancel()
            throw e
        } catch (e: AnthropicServiceException) {
            throw AiException(problemFor(e), Http.shortened(e.apiMessage().getOrNull()), e)
        } catch (e: AnthropicIoException) {
            throw AiException((e.cause as? IOException)?.let(::problemFor) ?: AiProblem.OFFLINE, cause = e)
        } catch (e: AnthropicException) {
            // a reply that isn't what the library knows
            throw AiException(AiProblem.EMPTY_ANSWER, cause = e)
        }
    }

    private fun problemFor(e: AnthropicServiceException) = problemFor(e.statusCode(), e.body().toString())

    private companion object {
        const val MOST_MODELS = 100L
        val WITH_FALLBACK =
            setOf("claude-fable-5-2", "claude-fable-5-1", "claude-opus-5-6", "claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-6", "claude-sonnet-5-5")
    }
}

/** As the maps and lists Anthropic's library takes. */
private fun JsonElement.plain(): Any? =
    when (this) {
        is JsonNull -> null
        is JsonObject -> mapValues { it.value.plain() }
        is JsonArray -> map { it.plain() }
        is JsonPrimitive -> if (isString) content else booleanOrNull ?: content.toLongOrNull() ?: content.toDouble()
    }

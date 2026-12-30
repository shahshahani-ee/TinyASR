package app.tinyasr.notes.ask

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

private fun String?.orNoAnswer() = this?.takeIf { it.isNotBlank() } ?: throw AiException(AiProblem.EMPTY_ANSWER)

/** Servers that speak like OpenAI's chat completions. */
class OpenAiCompatible : AiClient {
    private fun headers(access: AiAccess) = mapOf("Authorization" to "Bearer ${access.key}")

    private fun url(access: AiAccess, path: String) = Http.address(access.address).newBuilder().addPathSegments(path).build()

    override suspend fun models(access: AiAccess): List<String> = Http.send(url(access, "models"), headers(access))["data"].items.mapNotNull { it["id"].text }

    override suspend fun ask(access: AiAccess, system: String, user: String, schema: JsonObject): String =
        try {
            chat(access, system, user, schema)
        } catch (e: AiException) {
            // not every model can be held to a schema; the instructions describe the form too
            if (e.problem == AiProblem.BAD_REQUEST) chat(access, system, user, null) else throw e
        }

    private suspend fun chat(access: AiAccess, system: String, user: String, schema: JsonObject?): String {
        val body =
            buildJsonObject {
                put("model", access.model)
                if (schema != null) {
                    putJsonObject("response_format") {
                        put("type", "json_schema")
                        putJsonObject("json_schema") {
                            put("name", "answer")
                            put("strict", true)
                            put("schema", schema)
                        }
                    }
                }
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "system")
                        put("content", system)
                    }
                    addJsonObject {
                        put("role", "user")
                        put("content", user)
                    }
                }
            }
        val reply = Http.send(url(access, "chat/completions"), headers(access), body)
        return reply["choices"].items.firstOrNull()["message"]["content"].text.orNoAnswer()
    }
}

class Gemini(address: String = "https://generativelanguage.googleapis.com") : AiClient {
    private val base = "$address/v1beta/models"

    /** Not in the address, which ends up in logs. */
    private fun headers(access: AiAccess) = mapOf("x-goog-api-key" to access.key)

    override suspend fun models(access: AiAccess): List<String> =
        Http.send(Http.address("$base?pageSize=200"), headers(access))["models"].items
            .filter { model -> model["supportedGenerationMethods"].items.any { it.text == "generateContent" } }
            .mapNotNull { it["name"].text?.removePrefix("models/") }

    override suspend fun ask(access: AiAccess, system: String, user: String, schema: JsonObject): String {
        val body =
            buildJsonObject {
                putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", system) } } }
                putJsonArray("contents") {
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("parts") { addJsonObject { put("text", user) } }
                    }
                }
                // its schemas are of another kind, so the form comes from the instructions alone
                putJsonObject("generationConfig") {
                    put("maxOutputTokens", MOST_TOKENS)
                    put("responseMimeType", "application/json")
                }
            }
        val reply = Http.send(Http.address("$base/${access.model.removePrefix("models/")}:generateContent"), headers(access), body)
        val answer = reply["candidates"].items.firstOrNull()
        if (answer == null && reply["promptFeedback"] != null) throw AiException(AiProblem.REFUSED)
        return answer["content"]["parts"].items.mapNotNull { it["text"].text }.joinToString("").orNoAnswer()
    }
}

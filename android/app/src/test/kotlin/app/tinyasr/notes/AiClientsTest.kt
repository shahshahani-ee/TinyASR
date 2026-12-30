package app.tinyasr.notes

import app.tinyasr.notes.ask.AiAccess
import app.tinyasr.notes.ask.AiClient
import app.tinyasr.notes.ask.AiException
import app.tinyasr.notes.ask.AiProblem
import app.tinyasr.notes.ask.AiProvider
import app.tinyasr.notes.ask.Claude
import app.tinyasr.notes.ask.Gemini
import app.tinyasr.notes.ask.Http
import app.tinyasr.notes.ask.OpenAiCompatible
import app.tinyasr.notes.ask.Prompt
import app.tinyasr.notes.ask.isPlausibleModel
import app.tinyasr.notes.ask.problemFor
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiClientsTest {
    private data class Request(val path: String, val headers: Map<String, String>, val body: String) {
        val json: JsonObject get() = Json.parseToJsonElement(body).jsonObject
    }

    private val requests = mutableListOf<Request>()

    /** Answers in turn; the last one again and again. */
    private var replies = listOf(200 to "{}")
    private var pauseMs = 0L
    private val threads = Executors.newCachedThreadPool()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = threads
            createContext("/") { exchange ->
                val headers = exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString() }
                requests += Request(exchange.requestURI.toString(), headers, exchange.requestBody.readBytes().decodeToString())
                val (status, body) = replies[minOf(requests.size, replies.size) - 1]
                if (pauseMs > 0) Thread.sleep(pauseMs)
                if (status in 300..399) exchange.responseHeaders.add("Location", "http://127.0.0.1:${address.port}/elsewhere")
                exchange.responseHeaders.add("Content-Type", "application/json")
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.write(bytes)
                exchange.close()
            }
            start()
        }
    private val url = "http://127.0.0.1:${server.address.port}"
    private val claude = Claude(url)
    private val openAi = OpenAiCompatible()
    private val gemini = Gemini(url)

    @After
    fun stop() {
        server.stop(0)
        threads.shutdownNow()
    }

    private fun access(provider: AiProvider, model: String = "a-model") = AiAccess(provider, "secret-key", model, "$url/v1")

    private fun ask(client: AiClient, access: AiAccess) = runBlocking { client.ask(access, "Be brief.", "Why?", Prompt.SCHEMA) }

    private fun problem(client: AiClient, provider: AiProvider) = assertThrows(AiException::class.java) { ask(client, access(provider)) }.problem

    private fun claudeSays(content: String, stop: String = "end_turn") =
        """{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-6","content":[$content],"stop_reason":"$stop","stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":1}}"""

    @Test
    fun `asks Claude`() {
        replies = listOf(200 to claudeSays("""{"type":"thinking","thinking":"","signature":"x"},{"type":"text","text":"Because."}"""))
        assertEquals("Because.", ask(claude, access(AiProvider.ANTHROPIC, "claude-opus-5-6")))
        val request = requests.single()
        assertTrue(request.path.startsWith("/v1/messages"))
        assertEquals("Bearer secret-key", request.headers["authorization"])
        assertFalse("secret-key" in request.path || "secret-key" in request.body)
        assertEquals("claude-opus-5-6", request.json["model"]!!.jsonPrimitive.content)
        assertEquals("default", request.json["fallbacks"]!!.jsonPrimitive.content)
        assertTrue("server-side-fallback" in request.headers["anthropic-beta"]!!)
        assertEquals("json_schema", request.json["output_config"]!!.jsonObject["format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `only what came after a change of model counts`() {
        val fallback = """{"type":"fallback","from":{"model":"claude-opus-5-6"},"to":{"model":"claude-opus-4-8"},"trigger":{"type":"refusal","category":null}}"""
        replies = listOf(200 to claudeSays("""{"type":"text","text":"half"},$fallback,{"type":"text","text":"Whole."}"""))
        assertEquals("Whole.", ask(claude, access(AiProvider.ANTHROPIC, "claude-opus-5-6")))
    }

    @Test
    fun `an older Claude is asked again in the plain way`() {
        replies = listOf(400 to """{"type":"error","error":{"type":"invalid_request_error","message":"effort is not supported"}}""", 200 to claudeSays("""{"type":"text","text":"Yes."}"""))
        assertEquals("Yes.", ask(claude, access(AiProvider.ANTHROPIC, "claude-haiku-4-5")))
        assertFalse("output_config" in requests.last().json)
        assertFalse("fallbacks" in requests.last().json)
    }

    @Test
    fun `an answer that missed the form is asked for once more`() {
        replies = listOf(200 to claudeSays("", "schema_enforcement_failed"), 200 to claudeSays("""{"type":"text","text":"Yes."}"""))
        assertEquals("Yes.", ask(claude, access(AiProvider.ANTHROPIC)))
        assertEquals(2, requests.size)
    }

    @Test
    fun `Claude declines`() {
        replies = listOf(200 to claudeSays("", "refusal"))
        assertEquals(AiProblem.REFUSED, problem(claude, AiProvider.ANTHROPIC))
    }

    @Test
    fun `an answer that was cut off is no answer`() {
        replies = listOf(200 to claudeSays("""{"type":"text","text":"{"}""", "max_tokens"))
        assertEquals(AiProblem.EMPTY_ANSWER, problem(claude, AiProvider.ANTHROPIC))
    }

    @Test
    fun `Claude doesn't know the key`() {
        replies = listOf(401 to """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}""")
        assertEquals(AiProblem.BAD_KEY, problem(claude, AiProvider.ANTHROPIC))
    }

    @Test
    fun `lists the models of Claude`() {
        replies = listOf(200 to """{"data":[{"type":"model","id":"claude-opus-5-6","display_name":"Claude Opus 5.6","created_at":"2026-01-01T00:00:00Z"}],"has_more":false,"first_id":null,"last_id":null}""")
        assertEquals(listOf("claude-opus-5-6"), runBlocking { claude.models(access(AiProvider.ANTHROPIC)) })
    }

    @Test
    fun `asks a server that speaks like OpenAI`() {
        replies = listOf(200 to """{"choices":[{"message":{"content":"Because."}}]}""")
        assertEquals("Because.", ask(openAi, access(AiProvider.OPENAI_COMPATIBLE)))
        assertEquals("/v1/chat/completions", requests.single().path)
        assertEquals("Bearer secret-key", requests.single().headers["authorization"])
        assertTrue("response_format" in requests.single().json)
    }

    @Test
    fun `a server that knows no schemas is asked without`() {
        replies = listOf(400 to """{"error":{"message":"response_format unsupported"}}""", 200 to """{"choices":[{"message":{"content":"Yes."}}]}""")
        assertEquals("Yes.", ask(openAi, access(AiProvider.OPENAI_COMPATIBLE)))
        assertFalse("response_format" in requests.last().json)
    }

    @Test
    fun `the key doesn't follow to another address`() {
        replies = listOf(302 to "")
        assertEquals(AiProblem.BAD_ADDRESS, problem(openAi, AiProvider.OPENAI_COMPATIBLE))
        assertEquals(1, requests.size)
    }

    @Test
    fun `the key isn't sent without encryption`() {
        for (address in listOf("http://example.com/v1", "ftp://example.com", "nonsense", "", "http://127.0.0.1.example.com")) {
            val access = AiAccess(AiProvider.OPENAI_COMPATIBLE, "k", "m", address)
            assertEquals(address, AiProblem.BAD_ADDRESS, assertThrows(AiException::class.java) { ask(openAi, access) }.problem)
        }
    }

    @Test
    fun `asks Gemini`() {
        replies = listOf(200 to """{"candidates":[{"content":{"parts":[{"text":"Be"},{"text":"cause."}]}}]}""")
        assertEquals("Because.", ask(gemini, access(AiProvider.GEMINI, "models/gemini-x")))
        val request = requests.single()
        assertTrue(request.path, request.path.endsWith("/models/gemini-x:generateContent"))
        assertEquals("secret-key", request.headers["x-goog-api-key"])
        assertFalse("secret-key" in request.path)
    }

    @Test
    fun `Gemini declines`() {
        replies = listOf(200 to """{"promptFeedback":{"blockReason":"SAFETY"}}""")
        assertEquals(AiProblem.REFUSED, problem(gemini, AiProvider.GEMINI))
    }

    @Test
    fun `lists only what can write`() {
        replies = listOf(200 to """{"models":[{"name":"models/a","supportedGenerationMethods":["generateContent"]},{"name":"models/b","supportedGenerationMethods":["embedContent"]}]}""")
        assertEquals(listOf("a"), runBlocking { gemini.models(access(AiProvider.GEMINI)) })
    }

    @Test
    fun `replies that aren't what was expected are a problem and no crash`() {
        for (body in listOf("", "<html>", "[]", "{}", """{"choices":3}""", """{"choices":[{"message":{"content":null}}]}""", """{"candidates":[{"content":{}}]}""")) {
            replies = listOf(200 to body)
            assertEquals(body, AiProblem.EMPTY_ANSWER, problem(openAi, AiProvider.OPENAI_COMPATIBLE))
            assertEquals(body, AiProblem.EMPTY_ANSWER, problem(gemini, AiProvider.GEMINI))
            assertEquals(body, AiProblem.EMPTY_ANSWER, problem(claude, AiProvider.ANTHROPIC))
        }
    }

    @Test
    fun `without a connection`() {
        server.stop(0)
        assertEquals(AiProblem.OFFLINE, problem(openAi, AiProvider.OPENAI_COMPATIBLE))
        assertEquals(AiProblem.OFFLINE, problem(claude, AiProvider.ANTHROPIC))
    }

    @Test
    fun `endless brackets are no answer`() = assertEquals(null, Http.parse("[".repeat(1_000_000)))

    @Test
    fun `stopping doesn't wait for the answer`() = runBlocking {
        pauseMs = 20_000
        for ((client, provider) in listOf(openAi to AiProvider.OPENAI_COMPATIBLE, claude to AiProvider.ANTHROPIC)) {
            val job = launch { client.ask(access(provider), "s", "u", Prompt.SCHEMA) }
            delay(1_500)
            withTimeout(3_000) {
                job.cancel()
                job.join()
            }
        }
    }

    @Test
    fun `says what is wrong`() {
        assertEquals(AiProblem.REGION, problemFor(400, "User location is not supported for the API use."))
        assertEquals(AiProblem.BAD_KEY, problemFor(400, "API key not valid. Please pass a valid API key."))
        assertEquals(AiProblem.DAILY_LIMIT, problemFor(429, "Rate limit exceeded: free-models-per-day. Add credits"))
        assertEquals(AiProblem.BUSY_SHARED, problemFor(429, "x is temporarily rate-limited upstream"))
        assertEquals(AiProblem.NO_CREDIT, problemFor(400, "Your credit balance is too low"))
        assertEquals(AiProblem.TOO_LONG, problemFor(400, "prompt is too long: 1 > 0"))
        assertEquals(AiProblem.MODEL_NOT_FOUND, problemFor(404, "model: claude-x not found"))
        assertEquals(AiProblem.MODEL_DOWN, problemFor(404, "Provider returned error"))
        assertEquals(AiProblem.RATE_LIMIT, problemFor(429, ""))
        assertEquals(AiProblem.SERVER, problemFor(529, "overloaded_error"))
        assertEquals(AiProblem.BAD_REQUEST, problemFor(400, "effort is not supported"))
    }

    @Test
    fun `tells a model's name from pasted text`() {
        assertTrue(isPlausibleModel("google/gemma-4-31b-it:free"))
        assertFalse(isPlausibleModel("hello there") || isPlausibleModel(""))
    }

    @Test
    fun `a key is never part of what is logged`() = assertFalse("secret-key" in access(AiProvider.GEMINI).toString())
}

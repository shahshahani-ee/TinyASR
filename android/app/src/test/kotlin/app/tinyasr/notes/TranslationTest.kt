package app.tinyasr.notes

import app.tinyasr.notes.captions.CaptionText
import app.tinyasr.notes.captions.CaptionTranslator
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.language.Catalog
import app.tinyasr.notes.language.Download
import app.tinyasr.notes.language.DownloadProblem
import app.tinyasr.notes.language.ModelStore
import app.tinyasr.notes.translate.Direction
import app.tinyasr.notes.translate.Translation
import app.tinyasr.notes.translate.TranslationCatalog
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TranslationTest {
    @get:Rule val folder = TemporaryFolder()
    private val published = TranslationCatalog.parse(File("src/main/assets/translation.json").readText())
    private val asked = mutableListOf<String>()
    private var broken: String? = null
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val name = exchange.requestURI.path.removePrefix("/").removeSuffix(".ttpack.gz")
                asked += name
                val body = if (name == broken) ByteArray(body(name).size) else body(name)
                exchange.sendResponseHeaders(206, body.size.toLong())
                exchange.responseBody.write(body)
                exchange.close()
            }
            start()
        }

    private fun body(name: String) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(name.toByteArray()) } }.toByteArray()

    /** The published languages, with parts that hold nothing but their name. */
    private val catalog by lazy {
        val file = folder.newFile()
        published.copy(parts = published.parts.map { Catalog.Model(it.id, body(it.id).size.toLong(), ModelStore.blobHash(file.apply { writeBytes(body(it.id)) })) })
    }
    private val dir by lazy { File(folder.root, "translation") }

    private fun direction(from: String, to: String) = Direction(published.language(from)!!, published.language(to)!!)

    private fun packs(work: suspend (Translation) -> Unit) = runBlocking {
        val store = ModelStore(dir, "http://127.0.0.1:${server.address.port}", retryPauseMs = 0, suffix = ".ttpack")
        withTimeout(20_000) { work(Translation(catalog, store, this) { _, text -> text.uppercase() }) }
    }

    private suspend fun Translation.settled(direction: Direction) = state.first { it.downloads[direction] !is Download.Running }

    @After fun stop() = server.stop(0)

    @Test
    fun `every language has all its parts, and every spoken one can be translated`() {
        val parts = published.parts.map { it.id }.toSet()
        for (language in published.languages) assertTrue(language.code, parts.containsAll(Direction.partsOf(language.pack)))
        assertTrue(Direction.CORE in parts)
        assertEquals(published.languages.size, published.languages.map { it.code }.toSet().size)
        val spoken = Catalog.parse(File("../../speech/assets/catalog.json").readText()).languages.map { it.code }
        assertEquals(listOf("ku-Sorani"), spoken.filter { published.spoken(it) == null })
        assertEquals("German", published.spoken("de")?.name)
        assertEquals("zh", published.spoken("zh-Hant")?.pack)
        assertEquals("sr", published.spoken("sr_latn")?.pack)
    }

    @Test
    fun `the second language only needs its own parts`() = packs { translation ->
        val first = direction("fa", "de")
        assertFalse(translation.state.value.ready(first))
        translation.download(first)
        assertTrue(translation.settled(first).ready(first))
        assertEquals(listOf("core", "fa", "fa_in", "de", "de_out"), asked)
        assertEquals(0, translation.missingBytes(first))
        asked.clear()
        val back = direction("de", "fa")
        translation.download(back)
        assertTrue(translation.settled(back).ready(back))
        assertEquals(listOf("de_in", "fa_out"), asked)
    }

    @Test
    fun `two downloads at once share what both need`() = packs { translation ->
        val (one, two) = direction("en", "de") to direction("en", "fa")
        translation.download(one)
        translation.download(two)
        translation.settled(one)
        assertTrue(translation.settled(two).ready(two))
        assertEquals(asked.toSet().size, asked.size)
    }

    @Test
    fun `a damaged part is told, and only the rest is fetched again`() = packs { translation ->
        val direction = direction("en", "de")
        broken = "de"
        translation.download(direction)
        assertEquals(Download.Failed(DownloadProblem.DAMAGED), translation.settled(direction).downloads[direction])
        broken = null
        asked.clear()
        translation.download(direction)
        assertTrue(translation.settled(direction).ready(direction))
        assertEquals(listOf("de", "de_out"), asked)
    }

    @Test
    fun `what all share goes with the last language`() = packs { translation ->
        val direction = direction("en", "de")
        translation.download(direction)
        translation.settled(direction)
        translation.remove(direction.to)
        assertEquals(setOf("core", "en", "en_in"), translation.state.value.installed)
        assertFalse(translation.state.value.has(direction.to))
        translation.remove(direction.from)
        assertEquals(emptySet<String>(), translation.state.value.installed)
        assertEquals(0, dir.list()!!.size)
    }

    @Test
    fun `a download that was stopped goes on with what is there`() = packs { translation ->
        val direction = direction("en", "de")
        translation.download(direction)
        translation.state.first { "core" in it.installed }
        translation.cancel(direction)
        assertNull(translation.state.value.downloads[direction])
        translation.download(direction)
        assertTrue(translation.settled(direction).ready(direction))
        assertEquals(1, asked.count { it == "core" })
    }

    @Test
    fun `captions go on where they were`() = runBlocking {
        val order = mutableListOf<String>()
        val translator = CaptionTranslator { it.also(order::add) }
        val text = MutableStateFlow(CaptionText().settle(words("this is the first.")))
        repeat(2) {
            val following = launch(Dispatchers.Default) { translator.follow(text) }
            withTimeout(10_000) { translator.lines.first { it.isNotEmpty() } }
            following.cancelAndJoin()
        }
        assertEquals(1, order.size)
    }

    private fun words(text: String) = text.split(' ').map { Word(it, 0, 0) }

    @Test
    fun `captions are translated newest first and followed while they change`() = runBlocking {
        val order = mutableListOf<String>()
        val translator = CaptionTranslator { it.also(order::add).uppercase() }
        val text = MutableStateFlow(CaptionText().settle(words("this is the first. that is the second.")).open(words("and")))
        val following = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { translator.follow(text) }
        withTimeout(10_000) {
            translator.lines.first { it.size == 3 }
            assertEquals(listOf("and", "that is the second.", "this is the first."), order.toList())
            text.value = text.value.open(emptyList()).settle(words("and a third one."))
            val lines = translator.lines.first { it[3]?.text == "AND A THIRD ONE." }
            assertEquals(3, lines.size)
        }
        assertEquals(4, order.size)
        following.cancel()
    }

    @Test
    fun `translations go with their lines`() = runBlocking {
        val translator = CaptionTranslator { it }
        val text = MutableStateFlow(CaptionText().settle(words("this will be forgotten.")))
        val following = launch(Dispatchers.Default) { translator.follow(text) }
        withTimeout(10_000) {
            assertNotNull(translator.lines.first { it.isNotEmpty() }[1])
            repeat(CaptionText.MOST_LINES) { i -> text.value = text.value.settle(words("this is number $i.")) }
            val lines = translator.lines.first { 1L !in it && it.size >= CaptionTranslator.NEWEST }
            assertTrue(lines.values.any { it.said == "this is number ${CaptionText.MOST_LINES - 1}." })
        }
        following.cancel()
    }
}

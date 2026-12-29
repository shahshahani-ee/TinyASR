package app.tinyasr.notes

import app.tinyasr.notes.language.Catalog
import app.tinyasr.notes.language.DownloadException
import app.tinyasr.notes.language.DownloadProblem
import app.tinyasr.notes.language.ModelStore
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val data = Random(1).nextBytes(300_000)
    private val body = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(data) } }.toByteArray()
    private val starts = mutableListOf<Int>()
    private var served = body
    private var cut = emptySet<Int>()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val from = exchange.requestHeaders.getFirst("Range").removePrefix("bytes=").substringBefore('-').toInt()
                val rest = served.copyOfRange(from, served.size)
                val dropped = starts.size in cut
                starts += from
                exchange.sendResponseHeaders(206, rest.size.toLong())
                exchange.responseBody.write(rest, 0, if (dropped) rest.size / 2 else rest.size)
                exchange.close()
            }
            start()
        }
    private val dir by lazy { File(folder.root, "models") }
    private val store by lazy { ModelStore(dir, "http://127.0.0.1:${server.address.port}", retryPauseMs = 0) }
    private val model by lazy {
        val file = folder.newFile().apply { writeBytes(body) }
        Catalog.Model("xx", body.size.toLong(), ModelStore.blobHash(file), emptyList())
    }

    @After fun stop() = server.stop(0)

    private fun assertComplete() {
        assertTrue(store.installed(model))
        assertArrayEquals(data, store.file(model).readBytes())
        assertEquals(listOf("xx.tzf"), dir.list()!!.toList())
    }

    @Test
    fun `hashes like git`() = assertEquals("e69de29bb2d1d6434b8b29ae775ad8c2e48c5391", ModelStore.blobHash(folder.newFile()))

    @Test
    fun `goes on after a dropped connection`() {
        cut = setOf(0)
        val seen = mutableListOf<Long>()
        store.download(model) { seen += it }
        assertComplete()
        assertTrue(starts.size == 2 && starts[1] > 0)
        assertEquals(body.size.toLong(), seen.last())
    }

    @Test
    fun `continues an earlier download`() {
        dir.mkdirs()
        File(dir, "xx.tzf.gz.part").writeBytes(body.copyOf(40_000))
        store.download(model) {}
        assertEquals(listOf(40_000), starts)
        assertComplete()
    }

    @Test
    fun `discards damaged data`() {
        served = body.clone().also { it[30_000] = (it[30_000] + 1).toByte() }
        val e = assertThrows(DownloadException::class.java) { store.download(model) {} }
        assertEquals(DownloadProblem.DAMAGED, e.problem)
        assertFalse(store.installed(model))
        assertEquals(0, dir.list()!!.size)
    }

    @Test
    fun `gives up without a connection`() {
        model // before the server goes
        server.stop(0)
        val e = assertThrows(DownloadException::class.java) { store.download(model) {} }
        assertEquals(DownloadProblem.NETWORK, e.problem)
    }

    @Test
    fun `stopping keeps what arrived`() {
        assertThrows(IllegalStateException::class.java) { store.download(model) { check(it < 100_000) } }
        assertFalse(store.installed(model))
        assertTrue(File(dir, "xx.tzf.gz.part").length() >= 100_000)
    }
}

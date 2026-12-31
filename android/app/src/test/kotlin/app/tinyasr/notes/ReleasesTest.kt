package app.tinyasr.notes

import app.tinyasr.notes.language.DownloadException
import app.tinyasr.notes.language.DownloadProblem
import app.tinyasr.notes.update.Release
import app.tinyasr.notes.update.ReleaseSource
import app.tinyasr.notes.update.Version
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.security.MessageDigest
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReleasesTest {
    @get:Rule val folder = TemporaryFolder()
    private val app = Random(1).nextBytes(200_000)
    private val hash = MessageDigest.getInstance("SHA-256").digest(app).joinToString("") { "%02x".format(it) }
    private var status = 200
    private var served = app
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.sendResponseHeaders(status, served.size.toLong())
                exchange.responseBody.use { it.write(served) }
            }
            start()
        }
    private val address = "http://127.0.0.1:${server.address.port}"
    private val source = ReleaseSource("$address/list", "$address/download/")
    private val file by lazy { File(folder.root, "new/app.apk") }

    @After fun stop() = server.stop(0)

    private fun entry(tag: String, name: String = "TinyNotes_1.apk", url: String = "$address/download/$tag/a.apk", digest: String? = "sha256:$hash", more: String = "") =
        """{"tag_name":"$tag","unknown":1,$more"assets":[{"name":"SHA256SUMS.txt","size":9,"digest":null,"browser_download_url":"x"},
            {"name":"$name","size":${app.size},"digest":${digest?.let { "\"$it\"" }},"browser_download_url":"$url"}]}"""

    private fun newest(vararg entries: String) = source.newest(entries.joinToString(",", "[", "]"))

    @Test
    fun `versions are compared by number`() {
        assertTrue(Version.parse("0.12.0")!! > Version.parse("0.9.9")!!)
        assertTrue(Version.parse("1.0")!! > Version.parse("0.99.1")!!)
        assertEquals(0, Version.parse("1.0")!!.compareTo(Version.parse("1.0.0")!!))
        for (none in listOf("", "1.", "1.x", "v1", "1.0-beta", "99999999999")) assertNull(none, Version.parse(none))
    }

    @Test
    fun `finds the newest among other releases`() {
        val found = newest(entry("v9.0.0"), entry("notes-v0.9.0"), entry("notes-v0.12.0"), entry("notes-v0.11.0"))!!
        assertEquals(Release("0.12.0", "$address/download/notes-v0.12.0/a.apk", app.size.toLong(), hash), found)
    }

    @Test
    fun `leaves out what is not for everybody or can't be checked`() {
        assertNull(newest(entry("notes-v1.0.0", more = """"draft":true,""")))
        assertNull(newest(entry("notes-v1.0.0", more = """"prerelease":true,""")))
        assertNull(newest(entry("notes-v1.0.0", digest = null)))
        assertNull(newest(entry("notes-v1.0.0", digest = "sha256:12")))
        assertNull(newest(entry("notes-v1.0.0", name = "TinyNotes.zip")))
        assertNull(newest(entry("notes-v1.0.0", url = "https://example.com/a.apk")))
        assertNull(newest())
    }

    @Test
    fun `reads the list from the network`() {
        served = "[${entry("notes-v0.12.0")}]".toByteArray()
        assertEquals("0.12.0", source.newest()!!.version)
        status = 403
        assertThrows(IOException::class.java) { source.newest() }
        status = 200
        served = "<html>sign in to this network</html>".toByteArray()
        assertThrows(IOException::class.java) { source.newest() }
    }

    private fun release(size: Int = app.size, sha256: String = hash) = Release("0.12.0", "$address/download/a.apk", size.toLong(), sha256)

    private fun problem(release: Release) = assertThrows(DownloadException::class.java) { source.download(release, file) {} }.problem

    @Test
    fun `downloads the app`() {
        val seen = mutableListOf<Long>()
        source.download(release(), file) { seen += it }
        assertArrayEquals(app, file.readBytes())
        assertEquals(app.size.toLong(), seen.last())
        assertEquals(listOf("app.apk"), file.parentFile!!.list()!!.toList())
    }

    @Test
    fun `keeps nothing that is not the app`() {
        assertEquals(DownloadProblem.DAMAGED, problem(release(sha256 = "0".repeat(64))))
        assertEquals(DownloadProblem.DAMAGED, problem(release(size = app.size - 1)))
        assertEquals(DownloadProblem.NETWORK, problem(release(size = app.size + 1)))
        status = 404
        assertEquals(DownloadProblem.NETWORK, problem(release()))
        assertFalse(file.exists())
        assertEquals(0, file.parentFile!!.list()!!.size)
    }

    @Test
    fun `can be stopped`() {
        assertThrows(IllegalStateException::class.java) { source.download(release(), file) { error("stopped") } }
        assertEquals(0, file.parentFile!!.list()!!.size)
    }
}

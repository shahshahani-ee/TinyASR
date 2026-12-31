package app.tinyasr.notes

import android.content.SharedPreferences
import app.tinyasr.notes.language.DownloadProblem
import app.tinyasr.notes.update.Release
import app.tinyasr.notes.update.ReleaseSource
import app.tinyasr.notes.update.Step
import app.tinyasr.notes.update.Updates
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdatesTest {
    @get:Rule val folder = TemporaryFolder()
    private val kept = mutableMapOf<String, Any?>()
    private val announced = mutableListOf<String>()
    private var allowed = true
    private var latest: String? = "0.13.0"
    private var app = ByteArray(300_000) { it.toByte() }
    private var hash = MessageDigest.getInstance("SHA-256").digest(app).joinToString("") { "%02x".format(it) }
    private var asked = 0
    private var now = 1_000_000_000_000
    private var hold: CountDownLatch? = null
    private var broken = false
    private val threads = Executors.newCachedThreadPool()
    private val server: HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = threads
            createContext("/list") { exchange ->
                asked++
                val list = latest?.let { """[{"tag_name":"notes-v$it","assets":[{"name":"a.apk","size":${app.size},"digest":"sha256:$hash","browser_download_url":"${this@UpdatesTest.address}/app/$it"}]}]""" } ?: "[]"
                exchange.sendResponseHeaders(200, list.length.toLong())
                exchange.responseBody.use { it.write(list.toByteArray()) }
            }
            createContext("/app/") { exchange ->
                exchange.sendResponseHeaders(200, app.size.toLong())
                exchange.responseBody.write(app, 0, 1_000)
                exchange.responseBody.flush()
                val breaks = broken
                hold?.await()
                if (breaks) exchange.close() else runCatching { exchange.responseBody.use { it.write(app, 1_000, app.size - 1_000) } }
            }
            start()
        }
    private val address: String get() = "http://127.0.0.1:${server.address.port}"
    private val files get() = File(folder.root, "update")

    @After
    fun stop() {
        hold?.countDown()
        server.stop(0)
        threads.shutdownNow()
    }

    private val preferences: SharedPreferences = run {
        lateinit var editor: SharedPreferences.Editor
        editor =
            Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
                if (method.name.startsWith("put")) kept[args[0] as String] = args[1]
                if (method.name == "remove") kept -= args[0] as String
                if (method.returnType == SharedPreferences.Editor::class.java) editor else null
            } as SharedPreferences.Editor
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            if (method.name == "edit") editor else kept.getOrDefault(args[0] as String, args[1])
        } as SharedPreferences
    }

    private fun CoroutineScope.updates(installed: String = "0.12.0") =
        Updates(ReleaseSource("$address/list", "$address/app/"), installed, files, preferences, this, { release: Release -> allowed.also { if (it) announced += release.version } }, { now })

    private fun test(work: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000, work) }

    @Test
    fun `tells about a version once, also after a restart`() = test {
        val updates = updates()
        updates.check()
        updates.check()
        assertEquals("0.13.0", updates.state.value!!.release.version)
        val again = updates()
        assertEquals("0.13.0", again.state.value!!.release.version)
        again.check()
        assertEquals(listOf("0.13.0"), announced)
        latest = "0.14.0"
        again.check()
        assertEquals(listOf("0.13.0", "0.14.0"), announced)
    }

    @Test
    fun `tells later what it could not tell`() = test {
        val updates = updates()
        allowed = false
        updates.check()
        assertEquals("0.13.0", updates.state.value!!.release.version)
        allowed = true
        updates.check()
        assertEquals(listOf("0.13.0"), announced)
    }

    @Test
    fun `is quiet about old versions`() = test {
        val updates = updates("0.13.0")
        updates.check()
        latest = null
        updates.check()
        assertNull(updates.state.value)
        assertTrue(announced.isEmpty())
    }

    @Test
    fun `forgets a version once it is installed`() = test {
        updates().check()
        files.mkdirs()
        File(files, "TinyNotes_0.13.0_00000000.apk").writeText("x")
        test { assertNull(updates("0.13.0").state.value) }
        assertEquals(0, files.list()!!.size)
    }

    @Test
    fun `looks now and then, and not when that is turned off`() {
        test { updates().checkNowAndThen() }
        test { updates().checkNowAndThen() }
        assertEquals(1, asked)
        now += 24 * 60 * 60 * 1000L
        test { updates().checkNowAndThen() }
        assertEquals(2, asked)
        test {
            val updates = updates()
            updates.want(false)
            assertNull(updates.state.value)
            updates.check()
            assertFalse(updates().wanted.value)
        }
        assertEquals(2, asked)
        test { updates().want(true) }
        assertEquals(3, asked)
    }

    @Test
    fun `stays with what it knows without a connection`() = test {
        val updates = updates()
        updates.check()
        server.stop(0)
        updates.check()
        assertEquals("0.13.0", updates.state.value!!.release.version)
        updates.download()
        updates.state.first { it!!.step is Step.Failed }
        assertEquals(Step.Failed(DownloadProblem.NETWORK), updates.state.value!!.step)
    }

    @Test
    fun `downloads once and hands it over`() = test {
        val updates = updates()
        updates.download()
        assertNull(updates.state.value)
        updates.check()
        updates.download()
        val file = updates.installing.filterNotNull().first()
        assertArrayEquals(app, file.readBytes())
        assertEquals(Step.Ready(file), updates.state.value!!.step)
        updates.installing.value = null
        server.stop(0)
        updates.download()
        assertEquals(file, updates.installing.filterNotNull().first())
    }

    @Test
    fun `a cancelled download does not come back`() = test {
        hold = CountDownLatch(1)
        val updates = updates()
        updates.check()
        updates.download()
        updates.state.first { (it!!.step as Step.Downloading).share > 0 }
        updates.cancel()
        assertEquals(Step.Offered, updates.state.value!!.step)
        val first = hold!!
        hold = null
        updates.download()
        first.countDown()
        val file = updates.installing.filterNotNull().first()
        assertArrayEquals(app, file.readBytes())
    }

    @Test
    fun `a cancelled download that fails later leaves the next one alone`() = test {
        val (first, second) = CountDownLatch(1) to CountDownLatch(1)
        hold = first
        broken = true
        val updates = updates()
        updates.check()
        updates.download()
        updates.state.first { (it!!.step as Step.Downloading).share > 0 }
        updates.cancel()
        hold = second
        broken = false
        updates.download()
        updates.state.first { (it!!.step as Step.Downloading).share > 0 }
        first.countDown()
        delay(500)
        assertTrue(updates.state.value!!.step is Step.Downloading)
        second.countDown()
        assertArrayEquals(app, updates.installing.filterNotNull().first().readBytes())
    }

    @Test
    fun `a version that was published again is downloaded again`() = test {
        val updates = updates()
        updates.check()
        updates.download()
        updates.installing.filterNotNull().first()
        updates.installing.value = null
        app = ByteArray(200_000) { 7 }
        hash = MessageDigest.getInstance("SHA-256").digest(app).joinToString("") { "%02x".format(it) }
        updates.check()
        assertEquals(Step.Offered, updates.state.value!!.step)
        updates.download()
        assertArrayEquals(app, updates.installing.filterNotNull().first().readBytes())
    }

    @Test
    fun `what is not the app is not installed`() = test {
        val updates = updates()
        hash = "0".repeat(64)
        updates.check()
        updates.download()
        updates.state.first { it!!.step is Step.Failed }
        assertEquals(Step.Failed(DownloadProblem.DAMAGED), updates.state.value!!.step)
        assertNull(updates.installing.value)
        assertEquals(0, files.list()!!.size)
    }
}

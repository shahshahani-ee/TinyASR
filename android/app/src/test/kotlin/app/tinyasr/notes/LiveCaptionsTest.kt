package app.tinyasr.notes

import android.content.SharedPreferences
import app.tinyasr.notes.audio.Mic
import app.tinyasr.notes.audio.MixedSound
import app.tinyasr.notes.audio.Tap
import app.tinyasr.notes.captions.CaptionSettings
import app.tinyasr.notes.captions.CaptionSource
import app.tinyasr.notes.captions.Hold
import app.tinyasr.notes.captions.LiveCaptions
import app.tinyasr.notes.captions.PhoneAccess
import app.tinyasr.notes.captions.WindowSize
import app.tinyasr.notes.engine.Word
import app.tinyasr.notes.engine.Words
import app.tinyasr.notes.language.Catalog
import app.tinyasr.notes.language.Languages
import app.tinyasr.notes.language.ModelStore
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCaptionsTest {
    private val elsewhere = MutableStateFlow(false)
    private val opened = CopyOnWriteArrayList<String>()

    private open inner class FakeSound(private val name: String, private val value: Short = 0) : Tap {
        init {
            opened += name
        }

        override fun start() = Unit

        override fun stop() = Unit

        override fun take(block: ShortArray, from: Int): Int {
            block.fill(value, from)
            return block.size - from
        }

        override fun read(block: ShortArray) {
            Thread.sleep(2)
            take(block, 0)
        }

        override fun release() = Unit
    }

    private inner class FakeAccess : PhoneAccess {
        var ended = false

        override fun open(): Tap = FakeSound("phone")

        override fun end() {
            ended = true
        }
    }

    private fun preferences(): SharedPreferences {
        val values = mutableMapOf<String, Any?>()
        lateinit var editor: SharedPreferences.Editor
        editor =
            Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
                if (method.name.startsWith("put")) values[args[0] as String] = args[1]
                if (method.returnType == SharedPreferences.Editor::class.java) editor else null
            } as SharedPreferences.Editor
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            if (method.name == "edit") editor else values[args[0] as String] ?: args[1]
        } as SharedPreferences
    }

    /** English is on the phone; "Hello to all of you." is heard at once. */
    private fun live(test: suspend (LiveCaptions) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        val folder = Files.createTempDirectory("captions").toFile()
        val catalog = Catalog.parse(File("../../speech/assets/catalog.json").readText())
        val store = ModelStore(folder, "http://localhost:1")
        val english = catalog.languages.first { it.code == "en" }
        store.file(english.model).writeText("model")
        val preferences = preferences()
        val languages = Languages(catalog, store, preferences, scope).also { it.select(english) }
        val live =
            LiveCaptions(scope, CaptionSettings(preferences), languages, { error("nobody asked for a translation") }, { FakeSound("microphone") }, elsewhere) { _, _, source, sink ->
                sink.onCommit(Words.encode("Hello to all of you.".split(' ').map { Word(it, 0, 0) }))
                while (source.next() != null) Unit
            }
        try {
            withTimeout(20_000) { test(live) }
        } finally {
            live.stop()
            scope.cancel()
            folder.deleteRecursively()
        }
    }

    private suspend fun LiveCaptions.listening() = captions.state.first { it?.hearing == true }

    private suspend fun LiveCaptions.silent() {
        assertNull(captions.state.value)
        repeat(5) { yield() }
        assertNull(captions.state.value)
    }

    @Test
    fun `listens while the screen is there, and forgets with it`() = live { live ->
        live.screenOpened(paused = false)
        live.appear()
        live.listening()
        live.captions.text.first { !it.isEmpty }
        live.disappear()
        live.silent()
        assertFalse(live.captions.text.value.isEmpty)
        live.screenClosed()
        assertTrue(live.captions.text.value.isEmpty)
        assertEquals(listOf("microphone"), opened)
    }

    @Test
    fun `the phone is only heard after somebody allowed it`() = live { live ->
        live.screenOpened(paused = false)
        live.appear()
        live.listening()
        live.choose(CaptionSource.PHONE)
        assertTrue(live.needsAccess)
        live.resume()
        live.silent()
        val access = FakeAccess()
        live.allow(access)
        live.listening()
        assertEquals("phone", opened.last())
        live.choose(CaptionSource.MICROPHONE)
        assertTrue(access.ended)
        assertNull(live.access.value)
        live.listening()
        assertEquals("microphone", opened.last())
    }

    @Test
    fun `both are opened together`() = live { live ->
        live.settings.choose(CaptionSource.BOTH)
        live.screenOpened(paused = false)
        live.appear()
        live.allow(FakeAccess())
        live.listening()
        assertEquals(setOf("microphone", "phone"), opened.toSet())
    }

    @Test
    fun `goes on in the window when the screen is left, until that is closed`() = live { live ->
        val access = FakeAccess()
        live.settings.choose(CaptionSource.PHONE)
        live.screenOpened(paused = false)
        live.appear()
        live.float()
        live.allow(access)
        live.disappear()
        live.listening()
        live.screenClosed()
        assertFalse(access.ended)
        live.close()
        live.silent()
        assertTrue(access.ended)
        assertTrue(live.captions.text.value.isEmpty)
    }

    @Test
    fun `the screen takes over from the window`() = live { live ->
        live.screenOpened(paused = false)
        live.appear()
        live.float()
        live.disappear()
        live.listening()
        live.appear()
        assertFalse(live.viewers.value.window)
        live.listening()
        assertEquals(1, opened.size)
    }

    @Test
    fun `is silent when the phone's sound is taken back, and can be allowed again`() = live { live ->
        val access = FakeAccess()
        live.settings.choose(CaptionSource.PHONE)
        live.screenOpened(paused = false)
        live.appear()
        live.allow(access)
        live.listening()
        live.denied(FakeAccess()) // an older one
        live.listening()
        live.denied(access)
        live.silent()
        assertTrue(live.needsAccess)
        live.allow(FakeAccess())
        live.listening()
    }

    @Test
    fun `leave that comes when nobody looks any more is given back`() = live { live ->
        val access = FakeAccess()
        live.settings.choose(CaptionSource.PHONE)
        live.allow(access)
        assertTrue(access.ended)
        assertNull(live.access.value)
    }

    @Test
    fun `hears nothing while the screen is off or somebody dictates`() = live { live ->
        live.screenOpened(paused = false)
        live.float()
        live.listening()
        live.hold(Hold.SCREEN_OFF, true)
        live.silent()
        elsewhere.value = true
        live.silent()
        live.hold(Hold.SCREEN_OFF, false)
        live.silent()
        elsewhere.value = false
        live.listening()
        live.captions.pause()
        live.captions.state.first { it == null }
        live.hold(Hold.SCREEN_OFF, true)
        live.hold(Hold.SCREEN_OFF, false)
        live.silent()
    }

    @Test
    fun `paused stays paused, also with another source`() = live { live ->
        live.screenOpened(paused = true)
        live.appear()
        live.silent()
        live.choose(CaptionSource.BOTH)
        live.choose(CaptionSource.MICROPHONE)
        live.silent()
        live.resume()
        live.listening()
    }

    @Test
    fun `two sounds are added without running over`() {
        fun mixed(a: Short, b: Short, had: Int = 4): ShortArray {
            val main = FakeSound("a", a)
            val other =
                object : FakeSound("b", b) {
                    override fun take(block: ShortArray, from: Int): Int {
                        block.fill(value(), from, had)
                        return had
                    }

                    private fun value() = b
                }
            return ShortArray(4).also { MixedSound(main as Mic, other).read(it) }
        }
        assertArrayEquals(shortArrayOf(300, 300, 300, 300), mixed(100, 200))
        assertArrayEquals(shortArrayOf(300, 300, 100, 100), mixed(100, 200, had = 2))
        assertArrayEquals(ShortArray(4) { Short.MAX_VALUE }, mixed(30_000, 30_000))
        assertArrayEquals(ShortArray(4) { Short.MIN_VALUE }, mixed(-30_000, -30_000))
    }

    @Test
    fun `settings are kept`() {
        val preferences = preferences()
        CaptionSettings(preferences).run {
            assertEquals(CaptionSource.MICROPHONE, source.value)
            choose(CaptionSource.BOTH)
            window = WindowSize(300, 150)
        }
        assertEquals(CaptionSource.BOTH, CaptionSettings(preferences).source.value)
        assertEquals(WindowSize(300, 150), CaptionSettings(preferences).window)
    }
}

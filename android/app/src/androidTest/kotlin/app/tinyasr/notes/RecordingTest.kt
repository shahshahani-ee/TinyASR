package app.tinyasr.notes

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.tinyasr.notes.audio.AacWriter
import app.tinyasr.notes.audio.Mic
import app.tinyasr.notes.audio.SoundReader
import app.tinyasr.notes.captions.Captions
import app.tinyasr.notes.engine.EngineException
import app.tinyasr.notes.engine.Native
import app.tinyasr.notes.engine.Words
import app.tinyasr.notes.keyboard.Dictation
import app.tinyasr.notes.keyboard.DictationProblem
import app.tinyasr.notes.keyboard.Field
import app.tinyasr.notes.keyboard.Typing
import app.tinyasr.notes.language.Catalog
import app.tinyasr.notes.language.Languages
import app.tinyasr.notes.language.ModelStore
import app.tinyasr.notes.note.Note
import app.tinyasr.notes.note.NoteDatabase
import app.tinyasr.notes.note.NoteRepository
import app.tinyasr.notes.note.NoteStatus
import app.tinyasr.notes.record.Early
import app.tinyasr.notes.record.Ending
import app.tinyasr.notes.record.ImportProblem
import app.tinyasr.notes.record.Imported
import app.tinyasr.notes.record.Importer
import app.tinyasr.notes.record.Importing
import app.tinyasr.notes.record.Phase
import app.tinyasr.notes.record.Recorder
import app.tinyasr.notes.record.SharedSound
import app.tinyasr.notes.record.Transcriber
import app.tinyasr.notes.record.Writing
import app.tinyasr.notes.record.rescueUnfinished
import app.tinyasr.notes.ui.NoteModel
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real speech through the real recognizer. Skipped unless English is on the device: download it in the app, or put
 * en-ru-uk.tzf into files/models with run-as.
 */
@RunWith(AndroidJUnit4::class)
class RecordingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = MainScope()
    private val folder = File(context.cacheDir, "test-notes")
    private val database = Room.inMemoryDatabaseBuilder(context, NoteDatabase::class.java).build()
    private val notes = NoteRepository(database.notes(), database.todos(), folder)
    private val catalog = Catalog.parse(context.assets.open("catalog.json").use { it.reader().readText() })
    private val languages =
        Languages(catalog, ModelStore(File(context.filesDir, "models"), "http://127.0.0.1:9"), context.getSharedPreferences("test", 0), scope)
    private val transcriber = Transcriber(notes, languages, scope)
    private val english = catalog.language("en")!!

    /** 16 kHz mono, 16 bits, after a header of 44 or more bytes. */
    private val speech: ShortArray =
        InstrumentationRegistry.getInstrumentation().context.assets.open("en.wav").use { it.readBytes() }.let { bytes ->
            val shorts = ByteBuffer.wrap(bytes, 46, bytes.size - 46).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            ShortArray(shorts.remaining()).also { shorts.get(it) }
        }

    /** Plays [speech], then silence; much faster than real time. */
    private inner class FakeMic(private val failAt: Int = Int.MAX_VALUE) : Mic {
        @Volatile var at = 0
        @Volatile var running = false

        override fun start() {
            running = true
        }

        override fun stop() {
            running = false
        }

        override fun read(block: ShortArray) {
            check(running)
            if (at >= failAt) throw IOException("gone")
            for (i in block.indices) block[i] = speech.getOrElse(at + i) { 0 }
            at += block.size
            Thread.sleep(5)
        }

        override fun release() {
            running = false
        }
    }

    @Before
    fun prepare() {
        assumeTrue("English is not on this device", languages.state.value.installed(english))
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After
    fun cleanUp() {
        scope.cancel()
        database.close()
        folder.deleteRecursively()
    }

    private fun onMain(work: suspend () -> Unit) = runBlocking { withTimeout(60_000) { withContext(scope.coroutineContext) { work() } } }

    private fun assertHeard(text: String) {
        val heard = text.lowercase()
        for (part in listOf("weather in london is cold today", "bring your umbrella", "talk about the new project")) assertTrue(text, part in heard)
    }

    private suspend fun done(id: Long): Note = notes.watch(id).filterNotNull().first { it.status == NoteStatus.DONE }

    @Test
    fun recordsWhatIsSaidAndWritesItDownAgain() = onMain {
        val mic = FakeMic()
        val recorder = Recorder(notes, languages, transcriber, scope) { mic }
        recorder.start(english)
        recorder.state.first { mic.at > SECOND * 5 && it!!.settled.size + it.open.size > 3 }
        recorder.pause()
        recorder.state.first { !mic.running }
        val pausedAt = mic.at
        Thread.sleep(200)
        assertEquals(pausedAt, mic.at)
        recorder.resume()
        recorder.state.first { mic.at > speech.size + SECOND }
        recorder.stop()
        assertEquals(Phase.FINISHING, recorder.state.value!!.phase)
        val ending = recorder.ending.filterNotNull().first() as Ending.Saved
        assertNull(ending.early)

        val note = done(ending.noteId)
        assertHeard(note.text)
        assertEquals(mic.at * 1000L / SECOND, note.durationMs)
        assertTrue(notes.finishedAudio(note.id).length() > 10_000)
        assertFalse(notes.unfinishedAudio(note.id).exists())
        val words = Words.decode(note.words)
        assertTrue(words.zipWithNext().all { (a, b) -> a.start <= b.start } && words.last().end * 10 <= note.durationMs)
        assertEquals(listOf(note.id), notes.find("UMBRELLA").first().map { it.id })
        assertTrue(notes.find("elephant").first().isEmpty())

        notes.edit(note.id, "Something else")
        transcriber.transcribe(note.id, english)
        transcriber.state.first { note.id !in it }
        assertHeard(notes.get(note.id)!!.text)
    }

    @Test
    fun keepsWhatWasRecordedWhenTheMicrophoneFails() = onMain {
        val recorder = Recorder(notes, languages, transcriber, scope) { FakeMic(failAt = SECOND * 6) }
        recorder.start(english)
        val ending = recorder.ending.filterNotNull().first() as Ending.Saved
        assertEquals(Early.FAILED, ending.early)
        assertTrue("weather in london" in done(ending.noteId).text.lowercase())
    }

    @Test
    fun saysWhenThereIsNoMicrophone() = onMain {
        val recorder = Recorder(notes, languages, transcriber, scope) { throw IOException("none") }
        recorder.start(english)
        assertEquals(Ending.NoMicrophone, recorder.ending.filterNotNull().first())
        assertTrue(notes.find("").first().isEmpty())
    }

    private fun importer() = Importer(notes, languages, transcriber, context.getSharedPreferences("test", 0), scope)

    /** As WhatsApp and Telegram send it: Opus in Ogg. */
    private fun voiceMessage() =
        File(context.cacheDir, "voice.ogg").apply {
            InstrumentationRegistry.getInstrumentation().context.assets.open("voice.ogg").use { from -> outputStream().use(from::copyTo) }
        }

    @Test
    fun aVoiceMessageBecomesANote() = onMain {
        val file = voiceMessage()
        val importer = importer()
        importer.offer(listOf(SharedSound { SoundReader(file) }))
        importer.start(english)
        val imported = importer.ending.filterNotNull().first()
        assertNull(imported.problem)
        val note = done(imported.notes.single())
        assertHeard(note.text)
        assertEquals(speech.size * 1000.0 / SECOND, note.durationMs.toDouble(), 100.0)
        assertTrue(notes.finishedAudio(note.id).length() > 10_000)
        assertEquals("en", importer.choices.first().code)
    }

    @Test
    fun whatIsSharedInTheMeantimeIsNotLost() = onMain {
        val file = voiceMessage()
        val importer = importer()
        importer.offer(listOf(SharedSound { SoundReader(file) }))
        importer.offer(listOf(SharedSound { SoundReader(file) }))
        assertEquals(2, (importer.state.value as Importing.Asking).sounds.size)
        importer.start(english)
        importer.offer(listOf(SharedSound { SoundReader(file) }))
        importer.state.first { it is Importing.Asking }
        assertEquals(2, importer.ending.value!!.notes.size)
        assertEquals(1, importer.state.value!!.sounds.size)
        importer.cancel()
        assertNull(importer.state.value)
    }

    @Test
    fun whatIsNoSoundLeavesNoNote() = onMain {
        val file = File(context.cacheDir, "voice.ogg").apply { writeText("not a sound") }
        val importer = importer()
        importer.offer(listOf(SharedSound { SoundReader(file) }, SharedSound { throw SecurityException("taken back") }))
        importer.start(english)
        assertEquals(Imported(emptyList(), ImportProblem.UNREADABLE), importer.ending.filterNotNull().first())
        assertTrue(notes.find("").first().isEmpty())
        assertEquals(0, folder.list()!!.size)
    }

    @Test
    fun cancellingLeavesNothing() = onMain {
        val importer = importer()
        val file = voiceMessage()
        importer.offer(listOf(SharedSound { Thread.sleep(300); SoundReader(file) }))
        importer.start(english)
        delay(100)
        importer.cancel()
        assertNull(importer.state.value)
        delay(1_000)
        assertTrue(notes.find("").first().isEmpty())
        assertEquals(0, folder.list()!!.size)
        assertNull(importer.ending.value)
    }

    @Test
    fun discardingLeavesNothing() = onMain {
        val mic = FakeMic()
        val recorder = Recorder(notes, languages, transcriber, scope) { mic }
        recorder.start(english)
        val id = recorder.state.first { mic.at > SECOND }!!.noteId
        recorder.discard()
        recorder.state.first { it == null }
        assertNull(notes.get(id))
        assertNull(recorder.ending.value)
        assertEquals(0, folder.list()!!.size)
    }

    @Test
    fun aRecordingCutOffByACrashIsRescued() = onMain {
        val id = notes.begin("en")
        val file = notes.unfinishedAudio(id)
        AacWriter(file).use { it.write(speech) }
        file.writeBytes(file.readBytes().let { it.copyOf(it.size * 2 / 3) }) // ends in the middle of a packet
        val empty = notes.begin("en")
        rescueUnfinished(notes, transcriber, catalog, System.currentTimeMillis() + 1)
        val note = done(id)
        assertTrue(note.text, "weather in london is cold today" in note.text.lowercase())
        assertTrue("${note.durationMs}", note.durationMs in 7_000..12_000)
        assertNull(notes.get(empty))
    }

    @Test
    fun soundThatCannotBeReadIsKept() = onMain {
        val id = notes.begin("en")
        notes.unfinishedAudio(id).writeBytes(ByteArray(5_000) { 7 })
        rescueUnfinished(notes, transcriber, catalog, System.currentTimeMillis() + 1)
        transcriber.state.first { it[id] == Writing.Failed }
        assertEquals(NoteStatus.PENDING, notes.get(id)!!.status)
        assertEquals(5_000, notes.audio(id).length())
    }

    @Test
    fun aCancelledDownloadCanBeTriedAgain() = onMain {
        val id = notes.begin("de")
        val german = catalog.language("de")!!
        assumeTrue(!languages.state.value.installed(german))
        repeat(2) {
            transcriber.transcribe(id, german)
            languages.state.first { it.download(german) != null }
            languages.cancel(german)
            transcriber.state.first { it[id] == Writing.NoLanguage }
        }
    }

    @Test
    fun titleAndTextChangedAtOnceAreBothStored() = onMain {
        val container = context.container
        val id = container.notes.begin("en")
        try {
            container.notes.setWords(id, Words.decode("Old\t0\t10\t0\n"), "en")
            val model = NoteModel(id, container)
            model.rename("My title")
            model.startEditing("Old")
            model.edit("Old and new")
            model.finishEditing()
            val note = container.notes.watch(id).filterNotNull().first { it.title != null && it.text != "Old" }
            assertEquals("My title" to "Old and new", note.title to note.text)
        } finally {
            container.notes.purge(id)
        }
    }

    /** The field of another app. */
    private class FakeField : Field {
        var text = ""
        var composing = ""
        val all get() = text + composing

        override fun before(length: Int) = all.takeLast(length)

        override fun compose(text: String) {
            composing = text
        }

        override fun commit(text: String) {
            this.text += text
            composing = ""
        }

        override fun keep() = commit(composing)
    }

    @Test
    fun dictationTypesWhatIsSaid() = onMain {
        val mic = FakeMic()
        val field = FakeField()
        val dictation = Dictation(scope) { mic }
        var entered = ""
        var done = 0
        dictation.start(languages.path(english), english, Typing(field)) { done++ }
        dictation.state.first { mic.at > speech.size + SECOND }
        dictation.stop { entered = field.text }
        dictation.state.first { it == null }
        assertHeard(field.text)
        assertEquals("", field.composing)
        assertEquals(field.text, entered)
        assertEquals(1, done)
        assertFalse(mic.running)
        assertNull(dictation.problem.value)
    }

    @Test
    fun dictationEndsWhenTheTextIsSent() = onMain {
        val mic = FakeMic()
        val field = FakeField()
        val dictation = Dictation(scope) { mic }
        dictation.start(languages.path(english), english, Typing(field))
        while (field.composing.length < 5) delay(5)
        field.text = ""
        field.composing = ""
        dictation.state.first { it == null }
        delay(500)
        assertEquals("", field.all)
        assertFalse(mic.running)
    }

    @Test
    fun aCancelledDictationKeepsItsWordsAndAnotherCanStart() = onMain {
        val dictation = Dictation(scope) { FakeMic() }
        val field = FakeField()
        dictation.start(languages.path(english), english, Typing(field)) { error("cancelled is not done") }
        while (field.all.length < 5) delay(5)
        dictation.cancel()
        val kept = field.text
        assertTrue(kept.isNotEmpty() && field.composing.isEmpty())
        val other = FakeField()
        dictation.start(languages.path(english), english, Typing(other))
        while (other.all.length < 5) delay(5)
        dictation.cancel()
        assertEquals(kept, field.all)
    }

    @Test
    fun dictationSaysWhatIsWrong() = onMain {
        val dictation = Dictation(scope) { throw IOException("none") }
        dictation.start(languages.path(english), english, Typing(FakeField()))
        assertEquals(DictationProblem.NO_MICROPHONE, dictation.problem.filterNotNull().first())
        val broken = Dictation(scope) { FakeMic() }
        broken.start("/no/such/model", english, Typing(FakeField()))
        assertEquals(DictationProblem.FAILED, broken.problem.filterNotNull().first())
        assertNull(broken.state.value)
    }

    @Test
    fun captionsShowWhatIsSaidUntilTheyArePaused() = onMain {
        val mic = FakeMic()
        val captions = Captions(scope) { mic }
        val model = languages.path(english)
        captions.appear(model, english)
        captions.state.first { mic.at > speech.size + SECOND }
        captions.pause()
        captions.state.first { it == null }
        val shown = captions.text.value.shown
        assertHeard(shown.joinToString(" ") { Words.text(it.words) })
        assertTrue(shown.all { it.open.isEmpty() })
        assertFalse(mic.running)
        captions.appear(model, english)
        assertNull("paused stays paused", captions.state.value)
        captions.resume(model, english)
        captions.state.first { it!!.hearing }
        captions.disappear()
        assertNull(captions.state.value)
        captions.appear(model, english)
        captions.state.first { it!!.hearing }
        captions.disappear()
        assertNull(captions.problem.value)
    }

    @Test
    fun captionsThatFailedWaitForATap() = onMain {
        val captions = Captions(scope) { throw IOException("none") }
        captions.appear(languages.path(english), english)
        assertEquals(DictationProblem.NO_MICROPHONE, captions.problem.filterNotNull().first())
        captions.appear(languages.path(english), english)
        assertNull(captions.state.value)
        assertTrue(captions.paused)
    }

    @Test
    fun theSoundIsReadAsItWasRecorded() {
        val adts = File(folder, "a.aac")
        val m4a = File(folder, "a.m4a")
        AacWriter(adts).use { it.write(speech) }
        AacWriter.toM4a(adts, m4a)
        val read = SoundReader(m4a).use { reader -> generateSequence(reader::next).sumOf { it.size } }
        assertTrue("$read of ${speech.size}", read in speech.size - 100..speech.size + 4_096)
    }

    @Test
    fun aBrokenModelIsAnException() {
        val file = File(folder, "bad.tzf").apply { writeText("not a model") }
        assertThrows(EngineException::class.java) { Native.load(file.path) }
        assertThrows(EngineException::class.java) { Native.load("/no/such/model") }
    }

    private companion object {
        const val SECOND = 16_000
    }
}

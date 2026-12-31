package app.tinyasr.notes

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.Log
import android.widget.Toast
import androidx.room.Room
import app.tinyasr.notes.ask.AiException
import app.tinyasr.notes.ask.AskSettings
import app.tinyasr.notes.ask.Asker
import app.tinyasr.notes.audio.PhoneMic
import app.tinyasr.notes.engine.Native
import app.tinyasr.notes.captions.CaptionSettings
import app.tinyasr.notes.captions.LiveCaptions
import app.tinyasr.notes.keyboard.Dictation
import app.tinyasr.notes.keyboard.KeyboardLanguage
import app.tinyasr.notes.language.Catalog
import app.tinyasr.notes.language.Languages
import app.tinyasr.notes.language.ModelStore
import app.tinyasr.notes.note.NoteDatabase
import app.tinyasr.notes.note.NoteRepository
import app.tinyasr.notes.record.Importer
import app.tinyasr.notes.record.Recorder
import app.tinyasr.notes.record.Transcriber
import app.tinyasr.notes.record.rescueUnfinished
import app.tinyasr.notes.todo.Reminders
import app.tinyasr.notes.translate.Translation
import app.tinyasr.notes.translate.TranslationCatalog
import app.tinyasr.notes.translate.TranslationTarget
import app.tinyasr.notes.ui.Appearance
import app.tinyasr.notes.update.ReleaseSource
import app.tinyasr.notes.update.UpdateNews
import app.tinyasr.notes.update.Updates
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

const val TAG = "TinyNotes"

/** Only what kind of problem it is: the rest may repeat what was sent. */
fun AiException.logged(): AiException = also { Log.w(TAG, "asking: ${it.problem}, ${it.cause?.javaClass?.simpleName}") }

/** Everything that lives as long as the app does. */
class Container(app: Application) {
    val context: Context = app

    /** For work that goes on when its screen is left. */
    val scope = MainScope()
    private val catalog = Catalog.parse(app.assets.open("catalog.json").use { it.reader().readText() })
    private val preferences = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val appearance = Appearance(preferences)
    val languages =
        Languages(
            catalog = catalog,
            store = ModelStore(File(app.filesDir, "models"), ModelStore.url(catalog.commit)),
            preferences = preferences,
            scope = scope,
        )
    private val database = Room.databaseBuilder(app, NoteDatabase::class.java, "notes.db").build()
    val todos = database.todos()
    val notes = NoteRepository(database.notes(), todos, File(app.filesDir, "notes"))
    val reminders = Reminders(app, todos)
    val transcriber = Transcriber(notes, languages, scope)
    val importer = Importer(notes, languages, transcriber, preferences, scope)
    val recorder = Recorder(notes, languages, transcriber, scope, ::PhoneMic)
    val keyboardLanguage = KeyboardLanguage(preferences)
    val dictation = Dictation(scope, openMic = ::PhoneMic)
    val captionSettings = CaptionSettings(preferences)

    /** Into what notes were translated last. */
    val translationTarget = TranslationTarget(preferences, "translate-to")

    /** Only made when it is needed: it looks for some 250 files. */
    val translation by lazy {
        val packs = TranslationCatalog.parse(app.assets.open("translation.json").use { it.reader().readText() })
        val folder = File(app.filesDir, "translation")
        val store = ModelStore(folder, ModelStore.url(packs.commit, "tinytranslate"), suffix = ".ttpack")
        Translation(packs, store, scope) { (from, to), text -> Native.translate(folder.path, from.pack, to.pack, to.code, text) }
    }

    private val lazyCaptions = lazy { LiveCaptions(scope, captionSettings, languages, { translation }, ::PhoneMic, combine(dictation.state, recorder.state) { dictating, recording -> dictating != null || recording != null }) }
    val liveCaptions by lazyCaptions

    /** Whether the recognizer is in use. */
    val listening get() = recorder.state.value != null || dictation.state.value != null || (lazyCaptions.isInitialized() && liveCaptions.captions.state.value != null)

    val askSettings = AskSettings(app.getSharedPreferences("ask", Context.MODE_PRIVATE))
    val asker = Asker(notes, askSettings)

    val updateNews = UpdateNews(app)
    val updates = Updates(ReleaseSource(), updateNews.installed, File(app.cacheDir, "update"), preferences, scope, updateNews::announce)

    /** Does [work] with notes; a full phone is a message and not the end of the app. */
    suspend fun storing(work: suspend () -> Unit) =
        try {
            work()
        } catch (e: SQLiteException) {
            Log.e(TAG, "not stored", e)
            Toast.makeText(context, R.string.not_stored, Toast.LENGTH_LONG).show()
        }

    init {
        val startedAt = System.currentTimeMillis()
        scope.launch {
            storing { notes.purgeDeleted() }
            storing { rescueUnfinished(notes, transcriber, catalog, startedAt) }
        }
        scope.launch { storing { reminders.follow() } }
        updateNews.follow(updates, scope)
    }
}

class NotesApp : Application() {
    lateinit var container: Container
        private set

    override fun onCreate() {
        super.onCreate()
        container = Container(this)
    }

    /** The recognizer takes some 50 MB, and is loaded again in a moment. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level < TRIM_MEMORY_UI_HIDDEN || container.listening) return
        container.scope.launch(Dispatchers.Default) {
            Native.unload()
            Log.d(TAG, "recognizer unloaded")
        }
    }
}

val Context.container get() = (applicationContext as NotesApp).container

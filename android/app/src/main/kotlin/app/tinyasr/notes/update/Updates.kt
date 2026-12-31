package app.tinyasr.notes.update

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import app.tinyasr.notes.TAG
import app.tinyasr.notes.language.DownloadException
import app.tinyasr.notes.language.DownloadProblem
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** How far getting a new version is. */
sealed interface Step {
    data object Offered : Step

    data class Downloading(val share: Float) : Step

    /** [file] can be handed to Android, which asks before it installs it. */
    data class Ready(val file: File) : Step

    data class Failed(val problem: DownloadProblem) : Step
}

data class Update(val release: Release, val step: Step = Step.Offered)

/** Looks for new versions of the app, tells about each once ([announce]), and downloads them into [folder]. Used from the main thread. */
class Updates(
    private val source: ReleaseSource,
    val installed: String,
    private val folder: File,
    private val preferences: SharedPreferences,
    private val scope: CoroutineScope,
    private val announce: (Release) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(remembered()?.let { Update(it) })

    /** The new version, if there is one. */
    val state = _state.asStateFlow()

    /** Whether it is being shown. */
    val opened = MutableStateFlow(false)

    /** What to hand to Android as soon as somebody is looking. */
    val installing = MutableStateFlow<File?>(null)

    private val _wanted = MutableStateFlow(preferences.getBoolean(WANTED, true))
    val wanted = _wanted.asStateFlow()

    private val turn = Mutex()
    private var download: Job? = null

    init {
        scope.launch(Dispatchers.IO) { tidy() }
    }

    fun want(yes: Boolean) {
        preferences.edit { putBoolean(WANTED, yes) }
        _wanted.value = yes
        if (yes) scope.launch { check() } else forget()
    }

    /** When the app is opened: looks again if that was not done for a while. */
    fun checkNowAndThen() {
        val since = now() - preferences.getLong(CHECKED_AT, 0)
        // the clock may have been set back
        if (since !in 0 until EVERY_MS) scope.launch { check() }
    }

    suspend fun check() =
        turn.withLock {
            if (!_wanted.value) return@withLock
            val found =
                try {
                    withContext(Dispatchers.IO) { source.newest() }
                } catch (e: IOException) {
                    Log.w(TAG, "no news about versions: ${e.message}")
                    return@withLock
                }
            // turned off in the meantime
            if (!_wanted.value) return@withLock
            preferences.edit { putLong(CHECKED_AT, now()) }
            val new = found?.takeIf { it.newerThan(installed) } ?: return@withLock forget()
            if (new != _state.value?.release) {
                download?.cancel()
                preferences.edit { putString(FOUND, json.encodeToString(Release.serializer(), new)) }
                _state.value = Update(new)
            }
            if (preferences.getString(ANNOUNCED, null) != new.version && announce(new)) preferences.edit { putString(ANNOUNCED, new.version) }
        }

    /** Downloads the new version, unless it is there already, and has it installed. */
    fun download() {
        val release = _state.value?.release ?: return
        if (download?.isActive == true) return
        val file = file(release)
        _state.value = Update(release, Step.Downloading(0f))
        download =
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        if (!file.isFile) {
                            val job = coroutineContext
                            source.download(release, file) { at ->
                                job.ensureActive()
                                step(release, Step.Downloading(at.toFloat() / release.bytes))
                            }
                        }
                    }
                    step(release, Step.Ready(file))
                    installing.value = file
                } catch (e: DownloadException) {
                    // a cancelled download may fail much later, when another one is going on
                    ensureActive()
                    Log.w(TAG, "new version not downloaded", e)
                    step(release, Step.Failed(e.problem))
                }
            }
    }

    /** Nothing to show if the version was installed in the meantime. */
    fun open() {
        opened.value = _state.value != null
    }

    fun cancel() {
        download?.cancel()
        download = null
        _state.update { it?.copy(step = Step.Offered) }
    }

    /** Not after it was cancelled. */
    private fun step(release: Release, step: Step) = _state.update { if (it?.release == release && it.step is Step.Downloading) it.copy(step = step) else it }

    private fun forget() {
        download?.cancel()
        installing.value = null
        opened.value = false
        preferences.edit { remove(FOUND) }
        _state.value = null
    }

    private fun remembered(): Release? =
        try {
            preferences.getString(FOUND, null)?.let { json.decodeFromString(Release.serializer(), it) }?.takeIf { it.newerThan(installed) }
        } catch (e: SerializationException) {
            Log.w(TAG, "unknown new version", e)
            null
        }

    private fun file(release: Release) = File(folder, "TinyNotes_${release.version}_${release.sha256.take(8)}.apk")

    /** What was downloaded is of no use once it is installed. */
    private fun tidy() {
        val keep = _state.value?.let { file(it.release) }
        folder.listFiles().orEmpty().filter { it != keep }.forEach(File::delete)
    }

    private companion object {
        const val WANTED = "updates"
        const val FOUND = "update-found"
        const val ANNOUNCED = "update-announced"
        const val CHECKED_AT = "update-checked-at"
        const val EVERY_MS = 20 * 60 * 60 * 1000L
        val json = Json { ignoreUnknownKeys = true }
    }
}

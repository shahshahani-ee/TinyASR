package app.tinyasr.notes.translate

import android.util.Log
import app.tinyasr.notes.TAG
import app.tinyasr.notes.language.Catalog
import app.tinyasr.notes.language.Download
import app.tinyasr.notes.language.DownloadException
import app.tinyasr.notes.language.DownloadProblem
import app.tinyasr.notes.language.ModelStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** [installed]: the parts on this phone. */
data class TranslationState(val installed: Set<String> = emptySet(), val downloads: Map<Direction, Download> = emptyMap()) {
    fun ready(direction: Direction) = installed.containsAll(direction.parts)

    /** Whether some of what only [language] needs is there. */
    fun has(language: TranslationLanguage) = Direction.partsOf(language.pack).any { it in installed }
}

/** Translates on this phone, and keeps the files that takes. Use from the main thread. */
class Translation(
    val catalog: TranslationCatalog,
    private val store: ModelStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val engine: (Direction, String) -> String,
) {
    private val parts = catalog.parts.associateBy { it.id }
    private val fetching = Mutex()
    private val running = mutableMapOf<Direction, Job>()
    private val _state = MutableStateFlow(TranslationState(installed = catalog.parts.filter(store::installed).map { it.id }.toSet()))
    val state: StateFlow<TranslationState> = _state.asStateFlow()

    private fun missing(direction: Direction, state: TranslationState): List<Catalog.Model> =
        direction.parts.distinct().filterNot { it in state.installed }.map(parts::getValue)

    /** How much is still to be downloaded. */
    fun missingBytes(direction: Direction, state: TranslationState = _state.value): Long = missing(direction, state).sumOf { it.bytes }

    /** Downloads what [direction] still lacks, unless that is on its way. */
    fun download(direction: Direction) {
        if (running[direction]?.isActive == true || _state.value.ready(direction)) return
        report(direction, Download.Running(0f))
        running[direction] =
            scope.launch {
                // one at a time: two directions may need the same part
                val problem = fetching.withLock { fetch(direction) }
                running -= direction
                _state.update { it.copy(downloads = if (problem == null) it.downloads - direction else it.downloads + (direction to Download.Failed(problem))) }
            }
    }

    private suspend fun fetch(direction: Direction): DownloadProblem? {
        val wanted = missing(direction, _state.value)
        val all = wanted.sumOf { it.bytes }.toFloat()
        var before = 0L
        for (part in wanted) {
            try {
                val problem = fetch(part) { report(direction, Download.Running((before + it) / all)) }
                if (problem != null) return problem
                before += part.bytes
            } finally {
                // a part may still have been completed after it was cancelled
                if (store.installed(part)) _state.update { it.copy(installed = it.installed + part.id) }
            }
        }
        return null
    }

    private suspend fun fetch(part: Catalog.Model, progress: (Long) -> Unit): DownloadProblem? =
        withContext(io) {
            var shown = 0L
            try {
                store.download(part) { bytes ->
                    ensureActive()
                    if (bytes - shown >= STEP) {
                        shown = bytes
                        progress(bytes)
                    }
                }
                null
            } catch (e: DownloadException) {
                Log.w(TAG, "download of ${part.id} failed", e)
                e.problem
            }
        }

    /** Stops a download; what has arrived is kept for the next time. */
    fun cancel(direction: Direction) {
        running.remove(direction)?.cancel()
        _state.update { it.copy(downloads = it.downloads - direction) }
    }

    /** Removes the files of a language, and with the last one those that all share. */
    fun remove(language: TranslationLanguage) {
        running.keys.filter { it.from.pack == language.pack || it.to.pack == language.pack }.forEach(::cancel)
        val gone = Direction.partsOf(language.pack).toSet()
        val left = _state.value.installed - gone
        val unused = if (left == setOf(Direction.CORE) && running.isEmpty()) left else emptySet()
        (gone + unused).mapNotNull(parts::get).forEach(store::remove)
        _state.update { it.copy(installed = left - unused) }
    }

    /** @throws app.tinyasr.notes.engine.EngineException if the files can't be used */
    suspend fun translate(direction: Direction, text: String): String = withContext(Dispatchers.Default) { engine(direction, text) }

    private fun report(direction: Direction, download: Download) = _state.update { it.copy(downloads = it.downloads + (direction to download)) }

    private companion object {
        /** Progress is told in steps of this many bytes. */
        const val STEP = 250_000L
    }
}

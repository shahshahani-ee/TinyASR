package app.tinyasr.notes.language

import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import app.tinyasr.notes.TAG
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface Download {
    data class Running(val share: Float) : Download

    data class Failed(val problem: DownloadProblem) : Download
}

/** [selected]: what new notes are spoken in. [installed] and [downloads] go by model, which several languages may share. */
data class LanguagesState(
    val selected: Language?,
    val installed: Set<String> = emptySet(),
    val downloads: Map<String, Download> = emptyMap(),
) {
    fun installed(language: Language) = language.model.id in installed

    fun download(language: Language) = downloads[language.model.id]

    /** Whether notes can be taken right now. */
    val ready get() = selected != null && installed(selected)
}

/** The languages on this phone. Use from the main thread. */
class Languages(
    val catalog: Catalog,
    private val store: ModelStore,
    private val preferences: SharedPreferences,
    private val scope: CoroutineScope,
) {
    private val fetching = Mutex()
    private val running = mutableMapOf<String, Deferred<Boolean>>()
    private val _state =
        MutableStateFlow(
            LanguagesState(
                selected = catalog.language(preferences.getString(SELECTED, null)) ?: catalog.matching(Locale.getDefault()),
                installed = catalog.models.filter(store::installed).map { it.id }.toSet(),
            ),
        )
    val state: StateFlow<LanguagesState> = _state.asStateFlow()

    fun path(language: Language): String = store.file(language.model).path

    fun select(language: Language) {
        preferences.edit { putString(SELECTED, language.code) }
        _state.update { it.copy(selected = language) }
    }

    /** Downloads the model of [language] unless it is there or on its way; the result says whether it is there. */
    fun download(language: Language): Deferred<Boolean> {
        val model = language.model
        running[model.id]?.let { return it }
        val job =
            scope.async {
                if (_state.value.installed(language)) return@async true
                report(model, Download.Running(0f))
                val outcome = fetch(model)
                running -= model.id
                _state.update {
                    it.copy(
                        installed = if (outcome == null) it.installed + model.id else it.installed,
                        downloads = if (outcome == null) it.downloads - model.id else it.downloads + (model.id to Download.Failed(outcome)),
                    )
                }
                outcome == null
            }
        if (job.isActive) running[model.id] = job
        return job
    }

    // One at a time: a cancelled download may still be holding its file when the same one is started again.
    private suspend fun fetch(model: Catalog.Model): DownloadProblem? =
        fetching.withLock {
            withContext(Dispatchers.IO) {
                var shown = 0f
                try {
                    store.download(model) { bytes ->
                        ensureActive()
                        val share = bytes.toFloat() / model.bytes
                        if (share - shown >= STEP) {
                            shown = share
                            report(model, Download.Running(share))
                        }
                    }
                    null
                } catch (e: DownloadException) {
                    Log.w(TAG, "download of ${model.id} failed", e)
                    e.problem
                }
            }
        }

    /** Stops a download; what has arrived is kept for the next time. */
    fun cancel(language: Language) {
        val id = language.model.id
        running.remove(id)?.cancel(CancellationException("by the user"))
        _state.update { it.copy(downloads = it.downloads - id) }
    }

    fun remove(language: Language) {
        store.remove(language.model)
        _state.update { it.copy(installed = it.installed - language.model.id) }
    }

    private fun report(model: Catalog.Model, download: Download) = _state.update { it.copy(downloads = it.downloads + (model.id to download)) }

    private companion object {
        const val SELECTED = "language"

        /** Progress is told in steps of this share. */
        const val STEP = 0.01f
    }
}

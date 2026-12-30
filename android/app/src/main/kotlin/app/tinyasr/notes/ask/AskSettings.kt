package app.tinyasr.notes.ask

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Whom questions go to. [keyEnd]: the last characters of the key, to recognize it by; empty if it is short. */
data class AskSetup(val provider: AiProvider, val model: String, val address: String, val keyEnd: String)

/** Asking is on exactly as long as there is something here; [preferences] are left out when moving to a new phone. */
class AskSettings(private val preferences: SharedPreferences) {
    private val _setup = MutableStateFlow(read())
    val setup: StateFlow<AskSetup?> = _setup.asStateFlow()

    private fun read(): AskSetup? {
        val provider = preferences.getString(PROVIDER, null)?.let { name -> AiProvider.entries.find { it.name == name } } ?: return null
        if (!preferences.contains(KEY)) return null
        return AskSetup(provider, preferences.getString(MODEL, null).orEmpty(), preferences.getString(ADDRESS, null).orEmpty(), preferences.getString(KEY_END, null).orEmpty())
    }

    /** Throws [AiException] if the key can't be stored safely; then nothing changes. */
    suspend fun turnOn(access: AiAccess) {
        val locked = withContext(Dispatchers.IO) { KeySafe.lock(access.key) } ?: throw AiException(AiProblem.KEY_NOT_STORED)
        preferences.edit {
            putString(PROVIDER, access.provider.name)
            putString(MODEL, access.model)
            putString(ADDRESS, access.address)
            putString(KEY, locked)
            putString(KEY_END, if (access.key.length >= LONG) access.key.takeLast(SHOWN) else "")
        }
        _setup.value = read()
    }

    fun turnOff() {
        preferences.edit { clear() }
        _setup.value = null
    }

    /** With the key, only for asking. Throws [AiException] without a usable one. */
    suspend fun access(): AiAccess {
        val setup = _setup.value ?: throw AiException(AiProblem.NO_KEY)
        val key = withContext(Dispatchers.IO) { preferences.getString(KEY, null)?.let(KeySafe::unlock) } ?: throw AiException(AiProblem.NO_KEY)
        return AiAccess(setup.provider, key, setup.model, setup.address)
    }

    private companion object {
        const val PROVIDER = "provider"
        const val MODEL = "model"
        const val ADDRESS = "address"
        const val KEY = "key"
        const val KEY_END = "key-end"
        const val SHOWN = 4

        /** Of a shorter key, the end would give away too much. */
        const val LONG = 16
    }
}

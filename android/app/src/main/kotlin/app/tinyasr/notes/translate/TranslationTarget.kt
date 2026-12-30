package app.tinyasr.notes.translate

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The code of the language something is translated into, kept under [key]; null: none. */
class TranslationTarget(private val preferences: SharedPreferences, private val key: String) {
    private val _code = MutableStateFlow(preferences.getString(key, null))
    val code: StateFlow<String?> = _code.asStateFlow()

    fun choose(language: TranslationLanguage?) {
        preferences.edit { putString(key, language?.code) }
        _code.value = language?.code
    }
}

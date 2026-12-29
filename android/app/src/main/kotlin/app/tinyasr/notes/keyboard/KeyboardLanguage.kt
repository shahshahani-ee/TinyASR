package app.tinyasr.notes.keyboard

import android.content.SharedPreferences
import androidx.core.content.edit
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.language.LanguagesState
import app.tinyasr.notes.translate.TranslationTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What is spoken to the keyboard: its own choice, so that it doesn't change the language of notes. */
class KeyboardLanguage(private val preferences: SharedPreferences) {
    private val _code = MutableStateFlow(preferences.getString(KEY, null))
    val code: StateFlow<String?> = _code.asStateFlow()

    /** In which other language it is typed; none until somebody asks for it. */
    val target = TranslationTarget(preferences, "keyboard-translate-to")

    fun choose(language: Language) {
        preferences.edit { putString(KEY, language.code) }
        _code.value = language.code
    }

    private companion object {
        const val KEY = "keyboard-language"
    }
}

/** The language with [code] if it is on this phone, or else that of notes, or else any that is there. */
fun List<Language>.forKeyboard(code: String?, state: LanguagesState): Language? {
    val here = filter(state::installed)
    return here.find { it.code == code } ?: here.find { it.code == state.selected?.code } ?: here.firstOrNull()
}

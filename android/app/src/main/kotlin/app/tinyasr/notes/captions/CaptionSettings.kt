package app.tinyasr.notes.captions

import android.content.SharedPreferences
import androidx.core.content.edit
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.translate.TranslationTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Other people may speak another language than one's own notes are in, so captions have their own choice. */
class CaptionSettings(private val preferences: SharedPreferences) {
    private val _language = MutableStateFlow(preferences.getString(LANGUAGE, null))

    /** The code of the chosen language; null: that of notes. */
    val language: StateFlow<String?> = _language.asStateFlow()

    private val _size = MutableStateFlow(TextSize.of(preferences.getInt(SIZE, TextSize.LARGE.sp)))
    val size: StateFlow<TextSize> = _size.asStateFlow()

    /** Into what captions are translated; none until somebody asks for it. */
    val target = TranslationTarget(preferences, "captions-translate-to")

    fun choose(language: Language) {
        preferences.edit { putString(LANGUAGE, language.code) }
        _language.value = language.code
    }

    fun choose(size: TextSize) {
        preferences.edit { putInt(SIZE, size.sp) }
        _size.value = size
    }

    private companion object {
        const val LANGUAGE = "captions-language"
        const val SIZE = "captions-size"
    }
}

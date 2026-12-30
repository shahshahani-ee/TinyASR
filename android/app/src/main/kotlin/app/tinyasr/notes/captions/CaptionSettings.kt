package app.tinyasr.notes.captions

import android.content.SharedPreferences
import androidx.core.content.edit
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.translate.TranslationTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What captions are made of: what people say around the phone, or what the phone plays. */
enum class CaptionSource(val microphone: Boolean, val phone: Boolean) { MICROPHONE(true, false), PHONE(false, true), BOTH(true, true) }

/** In dp. */
data class WindowSize(val width: Int, val height: Int)

/** Other people may speak another language than one's own notes are in, so captions have their own choice. */
class CaptionSettings(private val preferences: SharedPreferences) {
    private val _language = MutableStateFlow(preferences.getString(LANGUAGE, null))

    /** The code of the chosen language; null: that of notes. */
    val language: StateFlow<String?> = _language.asStateFlow()

    private val _size = MutableStateFlow(TextSize.of(preferences.getInt(SIZE, TextSize.LARGE.sp)))
    val size: StateFlow<TextSize> = _size.asStateFlow()

    private val _source = MutableStateFlow(CaptionSource.entries.find { it.name == preferences.getString(SOURCE, null) } ?: CaptionSource.MICROPHONE)
    val source: StateFlow<CaptionSource> = _source.asStateFlow()

    /** Of the small window, as somebody left it. */
    var window: WindowSize
        get() = WindowSize(preferences.getInt(WIDTH, 360), preferences.getInt(HEIGHT, 220))
        set(size) = preferences.edit { putInt(WIDTH, size.width).putInt(HEIGHT, size.height) }

    /** Into what captions are translated; none until somebody asks for it. */
    val target = TranslationTarget(preferences, "captions-translate-to")

    fun choose(language: Language) {
        preferences.edit { putString(LANGUAGE, language.code) }
        _language.value = language.code
    }

    fun choose(source: CaptionSource) {
        preferences.edit { putString(SOURCE, source.name) }
        _source.value = source
    }

    fun choose(size: TextSize) {
        preferences.edit { putInt(SIZE, size.sp) }
        _size.value = size
    }

    private companion object {
        const val LANGUAGE = "captions-language"
        const val SIZE = "captions-size"
        const val SOURCE = "captions-source"
        const val WIDTH = "captions-window-width"
        const val HEIGHT = "captions-window-height"
    }
}

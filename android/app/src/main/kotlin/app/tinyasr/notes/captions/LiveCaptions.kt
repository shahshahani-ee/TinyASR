package app.tinyasr.notes.captions

import android.util.Log
import app.tinyasr.notes.TAG
import app.tinyasr.notes.audio.Mic
import app.tinyasr.notes.audio.MixedSound
import app.tinyasr.notes.audio.Tap
import app.tinyasr.notes.engine.EngineException
import app.tinyasr.notes.keyboard.Dictation
import app.tinyasr.notes.keyboard.Hear
import app.tinyasr.notes.language.Language
import app.tinyasr.notes.language.Languages
import app.tinyasr.notes.language.LanguagesState
import app.tinyasr.notes.translate.Direction
import app.tinyasr.notes.translate.Translation
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Leave to hear what the phone plays, which somebody gives for one time only. */
interface PhoneAccess {
    /** @throws IOException if it is over */
    fun open(): Tap

    fun end()
}

/** Why nothing is heard for a while, although somebody has captions open. */
enum class Hold { SCREEN_OFF, SPEAKING_ELSEWHERE }

/** Who looks at the captions. */
data class Viewers(val screen: Boolean = false, val window: Boolean = false) {
    val any get() = screen || window
}

/**
 * The captions of the app: on their screen, or in a small window over other apps. They listen only while one of the two
 * is there, and what was said is forgotten with the last. Use from the main thread.
 */
class LiveCaptions(
    private val scope: CoroutineScope,
    val settings: CaptionSettings,
    private val languages: Languages,
    private val translation: () -> Translation,
    openMicrophone: (onSilenced: (Boolean) -> Unit) -> Mic,
    /** Somebody dictates or records: that is not for captions. */
    speakingElsewhere: Flow<Boolean> = flowOf(false),
    hear: Hear = Dictation.NATIVE,
) {
    private val _access = MutableStateFlow<PhoneAccess?>(null)

    /** While the sound of the phone can be heard. */
    val access: StateFlow<PhoneAccess?> = _access.asStateFlow()

    val captions =
        Captions(scope, hear) { onSilenced ->
            val source = settings.source.value
            val phone = if (source.phone) _access.value?.open() ?: throw IOException("no access to the phone's sound") else null
            when {
                phone == null -> openMicrophone(onSilenced)
                !source.microphone -> phone
                else ->
                    try {
                        MixedSound(openMicrophone(onSilenced), phone)
                    } catch (e: IOException) {
                        phone.release()
                        throw e
                    }
            }
        }

    private val _viewers = MutableStateFlow(Viewers())
    val viewers: StateFlow<Viewers> = _viewers.asStateFlow()

    /** How many screens there are, also behind others: what was said is kept for them. */
    private var screens = 0
    private var leaving: Job? = null

    /** What people speak: that of notes until another one is chosen. */
    val language: StateFlow<Language?> =
        combine(settings.language, languages.state, ::spoken).stateIn(scope, SharingStarted.Eagerly, spoken(settings.language.value, languages.state.value))

    private fun spoken(code: String?, state: LanguagesState) = languages.catalog.language(code) ?: state.selected

    private val _direction = MutableStateFlow<Direction?>(null)

    /** From what people speak into what somebody chose; null if captions are shown as they are. */
    val direction: StateFlow<Direction?> = _direction.asStateFlow()

    private val _translated = MutableStateFlow<Map<Long, TranslatedLine>?>(null)

    /** By line; null while nothing is translated. */
    val translated: StateFlow<Map<Long, TranslatedLine>?> = _translated.asStateFlow()

    private val _failed = MutableStateFlow(false)

    /** The translation gave up. */
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    private var holds = emptySet<Hold>()
    private var translator: Pair<Direction, CaptionTranslator>? = null

    init {
        scope.launch { speakingElsewhere.collect { hold(Hold.SPEAKING_ELSEWHERE, it) } }
        scope.launch { combine(settings.target.code, language, ::directionInto).collect { _direction.value = it } }
        scope.launch {
            combine(_direction, _viewers.map { it.any }, ::Pair).distinctUntilChanged().collectLatest { (direction, seen) ->
                _failed.value = false
                if (direction == null) _translated.value = null
                if (direction != null && seen) ready(direction).collectLatest { if (it) translate(direction) else _translated.value = null }
            }
        }
    }

    /** Leaves the translator alone if nobody asked for it. */
    private fun directionInto(code: String?, spoken: Language?): Direction? {
        if (code == null || spoken == null) return null
        val catalog = translation().catalog
        val from = catalog.spoken(spoken.code) ?: return null
        return catalog.language(code)?.takeIf { it.pack != from.pack }?.let { Direction(from, it) }
    }

    private fun ready(direction: Direction): Flow<Boolean> = translation().state.map { it.ready(direction) }.distinctUntilChanged()

    private suspend fun translate(direction: Direction) {
        val translator = translator?.takeIf { it.first == direction }?.second ?: CaptionTranslator { translation().translate(direction, it) }
        this.translator = direction to translator
        coroutineScope {
            val showing = launch { translator.lines.collect { _translated.value = it } }
            try {
                translator.follow(captions.text)
            } catch (e: EngineException) {
                Log.e(TAG, "captions not translated from ${direction.from.code} to ${direction.to.code}", e)
                _failed.value = true
            } finally {
                showing.cancel()
            }
        }
    }

    /** Whether somebody has to allow it before anything can be heard. */
    val needsAccess get() = settings.source.value.phone && _access.value == null

    private fun listen(how: (String, Language) -> Unit) {
        val now = languages.state.value
        val spoken = spoken(settings.language.value, now)?.takeIf(now::installed)
        if (spoken != null && !needsAccess && _viewers.value.any && holds.isEmpty()) how(languages.path(spoken), spoken)
    }

    fun resume() {
        if (holds.isNotEmpty()) captions.paused = false
        listen(captions::resume)
    }

    /** Goes on by itself when nothing holds it any more, unless somebody paused it. */
    fun hold(why: Hold, on: Boolean) {
        holds = if (on) holds + why else holds - why
        if (on) captions.disappear() else listen(captions::appear)
    }

    fun screenOpened(paused: Boolean) {
        screens++
        // paused stays paused when Android ends the app and brings it back
        if (paused && !_viewers.value.any) captions.paused = true
    }

    fun screenClosed() {
        screens--
        if (!_viewers.value.window) end()
    }

    /** The screen is in front, instead of the window. */
    fun appear() {
        leaving?.cancel()
        _viewers.value = Viewers(screen = true)
        listen(captions::appear)
    }

    /** The screen is no longer in front. The leave to hear the phone lasts a little longer: a language may be chosen there. */
    fun disappear() {
        _viewers.update { it.copy(screen = false) }
        if (_viewers.value.window) return
        captions.disappear()
        leaving?.cancel()
        leaving =
            scope.launch {
                delay(LEAVING_MS)
                endAccess()
            }
    }

    /** They go on in the window. */
    fun float() {
        leaving?.cancel()
        _viewers.update { it.copy(window = true) }
        resume()
    }

    /** The window is closed. */
    fun close() {
        _viewers.update { it.copy(window = false) }
        if (!_viewers.value.screen) end()
    }

    /** Somebody has had enough, wherever they look at it. */
    fun stop() {
        _viewers.update { it.copy(window = false) }
        end()
    }

    fun choose(source: CaptionSource) {
        if (source == settings.source.value) return
        val paused = captions.paused
        captions.disappear()
        settings.choose(source)
        if (!source.phone) endAccess()
        if (!paused) listen(captions::appear)
    }

    /** Somebody allowed to hear the phone. */
    fun allow(access: PhoneAccess) {
        _access.value?.end()
        _access.value = access
        if (_viewers.value.any) resume() else endAccess()
    }

    /** Android or somebody took it back. */
    fun denied(access: PhoneAccess) {
        if (_access.value !== access) return
        _access.value = null
        if (settings.source.value.phone) captions.disappear()
    }

    private fun endAccess() {
        val access = _access.value ?: return
        _access.value = null
        access.end()
    }

    private fun end() {
        captions.disappear()
        endAccess()
        if (screens > 0) return
        captions.forget()
        translator = null
        _translated.value = null
    }

    private companion object {
        const val LEAVING_MS = 60_000L
    }
}

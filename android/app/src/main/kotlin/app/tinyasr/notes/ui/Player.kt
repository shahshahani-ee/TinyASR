package app.tinyasr.notes.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log
import androidx.core.content.getSystemService
import app.tinyasr.notes.TAG
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** [started]: it has been played or moved, so that its position means something. */
data class Playback(
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val speed: Float = 1f,
    val started: Boolean = false,
    val broken: Boolean = false,
)

/** Plays the sound of one note. Use from the main thread; [release] it at the end. */
class Player(context: Context, private val file: () -> File, private val scope: CoroutineScope) {
    private val attributes =
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val audio = context.getSystemService<AudioManager>()!!
    private val focus =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { if (it < 0) pause() }
            .build()
    private var player: MediaPlayer? = null
    private var following: Job? = null
    private val _state = MutableStateFlow(Playback())
    val state: StateFlow<Playback> = _state.asStateFlow()

    private fun open(): MediaPlayer? {
        player?.let { return it }
        val opened = MediaPlayer()
        try {
            opened.setAudioAttributes(attributes)
            opened.setDataSource(file().path)
            opened.prepare() // a small local file
        } catch (e: IOException) {
            Log.w(TAG, "can't play", e)
            opened.release()
            _state.update { it.copy(broken = true) }
            return null
        }
        opened.setOnCompletionListener {
            following?.cancel()
            _state.update { it.copy(playing = false, positionMs = 0, started = false) }
            audio.abandonAudioFocusRequest(focus)
        }
        player = opened
        return opened
    }

    fun toggle() = if (_state.value.playing) pause() else play()

    private fun play() {
        val player = open() ?: return
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        if (!_state.value.started) player.seekTo(0)
        player.start()
        player.playbackParams = player.playbackParams.setSpeed(_state.value.speed)
        _state.update { it.copy(playing = true, started = true) }
        following =
            scope.launch {
                while (isActive) {
                    _state.update { it.copy(positionMs = player.currentPosition.toLong()) }
                    delay(FOLLOW_MS)
                }
            }
    }

    fun pause() {
        if (!_state.value.playing) return
        following?.cancel()
        player?.pause()
        audio.abandonAudioFocusRequest(focus)
        _state.update { it.copy(playing = false) }
    }

    fun seek(positionMs: Long) {
        val player = open() ?: return
        player.seekTo(positionMs, MediaPlayer.SEEK_CLOSEST)
        _state.update { it.copy(positionMs = positionMs, started = true) }
    }

    /** 1×, 1.5×, 2×, and back. */
    fun nextSpeed() {
        val speed = SPEEDS[(SPEEDS.indexOf(_state.value.speed) + 1) % SPEEDS.size]
        _state.update { it.copy(speed = speed) }
        // setting it would start a paused player
        if (_state.value.playing) player?.let { it.playbackParams = it.playbackParams.setSpeed(speed) }
    }

    fun release() {
        pause()
        player?.release()
        player = null
    }

    private companion object {
        const val FOLLOW_MS = 50L
        val SPEEDS = listOf(1f, 1.5f, 2f)
    }
}

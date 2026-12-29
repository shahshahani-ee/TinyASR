package app.tinyasr.notes.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import java.io.IOException

/** Sound that can also be had without waiting for it. */
interface Tap : Mic {
    /** Puts what has arrived into [block], beginning at [from], and returns how much that was. */
    fun take(block: ShortArray, from: Int): Int
}

/**
 * What other apps play, however quietly: Android hands it over before the volume is applied. Calls, and apps that don't
 * want it, stay silent.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class PhoneSound(projection: MediaProjection) : Tap {
    private val record = open(projection)

    @SuppressLint("MissingPermission")
    private fun open(projection: MediaProjection): AudioRecord {
        val played =
            AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        return try {
            // two seconds, as for the microphone
            AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(SAMPLE_RATE * 2 * Short.SIZE_BYTES).setAudioPlaybackCaptureConfig(played).build()
        } catch (e: UnsupportedOperationException) {
            throw IOException("phone sound", e)
        } catch (e: SecurityException) { // the permission has just ended
            throw IOException("phone sound", e)
        }
    }

    override fun start() {
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("phone sound did not start")
    }

    override fun stop() = record.stop()

    override fun take(block: ShortArray, from: Int): Int {
        val n = record.read(block, from, block.size - from, AudioRecord.READ_NON_BLOCKING)
        if (n < 0) throw IOException("phone sound read: $n")
        return n
    }

    /** Some phones send nothing at all while nothing plays: that is silence too. */
    override fun read(block: ShortArray) {
        val start = SystemClock.elapsedRealtime()
        var at = take(block, 0)
        while (at < block.size) {
            val patience = if (at == 0) NOTHING_MS else REST_MS
            if (SystemClock.elapsedRealtime() - start > patience) return block.fill(0, at)
            Thread.sleep(STEP_MS)
            at += take(block, at)
        }
    }

    override fun release() = record.release()

    private companion object {
        /** About as long as a block lasts, so that silence takes its real time. */
        const val NOTHING_MS = 120L

        /** A block that has begun is not cut because the rest is a little late. */
        const val REST_MS = 300L
        const val STEP_MS = 10L
    }
}

/** Both at once. [main] sets the pace; what [other] doesn't have by then is silence. */
class MixedSound(private val main: Mic, private val other: Tap) : Mic {
    override fun start() {
        main.start()
        other.start()
    }

    override fun stop() {
        main.stop()
        other.stop()
    }

    override fun read(block: ShortArray) {
        main.read(block)
        val second = ShortArray(block.size)
        other.take(second, 0)
        for (i in block.indices) block[i] = (block[i] + second[i]).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    override fun release() {
        main.release()
        other.release()
    }
}

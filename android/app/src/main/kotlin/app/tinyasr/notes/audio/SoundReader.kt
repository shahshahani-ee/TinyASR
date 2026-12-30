package app.tinyasr.notes.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import app.tinyasr.notes.engine.AudioSource
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlin.math.roundToInt

internal fun ByteBuffer.asNativeShorts(): ShortBuffer = order(ByteOrder.nativeOrder()).asShortBuffer()

/**
 * The first sound in a file, as the recognizer takes it: a recording of this app, or anything else that Android can
 * play. [open] tells the extractor where it is.
 * @throws IOException, IllegalStateException or IllegalArgumentException, here and in [next], for what can't be read
 */
class SoundReader(open: (MediaExtractor) -> Unit) : AudioSource, Closeable {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var channels = 1
    private var floats = false
    private var rate = SAMPLE_RATE
    private var resampler: Resampler? = null
    private var fed = false
    private var done = false

    /** 0 if the file doesn't tell. */
    val durationMs: Long

    constructor(file: File) : this({ it.setDataSource(file.path) })

    init {
        try {
            open(extractor)
            val formats = (0 until extractor.trackCount).map(extractor::getTrackFormat)
            val track = formats.indexOfFirst { mime(it).startsWith("audio/") }
            if (track < 0) throw IOException("no sound")
            extractor.selectTrack(track)
            val format = formats[track]
            durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) / 1000 else 0
            codec = decoder(format)
        } catch (e: Exception) {
            extractor.release()
            throw e
        }
    }

    private fun decoder(format: MediaFormat): MediaCodec {
        val codec = MediaCodec.createDecoderByType(mime(format))
        try {
            codec.configure(format, null, null, 0)
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw e
        }
        return codec
    }

    private fun mime(format: MediaFormat) = format.getString(MediaFormat.KEY_MIME).orEmpty()

    override fun next(): ShortArray? {
        var waitingSince = SystemClock.uptimeMillis()
        while (!done) {
            val gave = !fed && feed()
            val index = codec.dequeueOutputBuffer(info, WAIT_US)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) follow(codec.outputFormat)
            if (gave || index >= 0) waitingSince = SystemClock.uptimeMillis()
            // a damaged file can leave a decoder without an end
            if (SystemClock.uptimeMillis() - waitingSince > STUCK_MS) throw IOException("the decoder is stuck")
            if (index < 0) continue
            done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            val block = samples(codec.getOutputBuffer(index)!!)
            codec.releaseOutputBuffer(index, false)
            val converted = resampler?.next(block) ?: block
            if (converted.isNotEmpty()) return converted
        }
        val rest = resampler?.end()
        resampler = null
        return rest?.takeIf { it.isNotEmpty() }
    }

    /** Whether the decoder took something. */
    private fun feed(): Boolean {
        val index = codec.dequeueInputBuffer(WAIT_US)
        if (index < 0) return false
        val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
        if (size < 0) {
            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            fed = true
        } else {
            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
            extractor.advance()
        }
        return true
    }

    private fun follow(format: MediaFormat) {
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val encoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
        floats = encoding == AudioFormat.ENCODING_PCM_FLOAT
        val now = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        if (now !in RATES || channels < 1 || (!floats && encoding != AudioFormat.ENCODING_PCM_16BIT)) throw IOException("unexpected sound: $format")
        if (now == rate) return
        rate = now
        resampler = if (now == SAMPLE_RATE) null else Resampler(now, SAMPLE_RATE)
    }

    /** All channels in one. Some decoders give mono as two equal ones. */
    private fun samples(buffer: ByteBuffer): ShortArray {
        buffer.position(info.offset).limit(info.offset + info.size)
        val here = buffer.slice().order(ByteOrder.nativeOrder())
        if (floats) {
            val values = here.asFloatBuffer()
            return ShortArray(values.remaining() / channels) { at ->
                var sum = 0f
                for (c in 0 until channels) sum += values[at * channels + c]
                (sum / channels * Short.MAX_VALUE).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
        val values = here.asShortBuffer()
        return ShortArray(values.remaining() / channels) { at ->
            var sum = 0
            for (c in 0 until channels) sum += values[at * channels + c]
            (sum / channels).toShort()
        }
    }

    override fun close() {
        codec.release()
        extractor.release()
    }

    private companion object {
        const val WAIT_US = 5_000L
        const val STUCK_MS = 10_000L
        val RATES = 4_000..384_000
    }
}

package app.tinyasr.notes.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import app.tinyasr.notes.engine.AudioSource
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer

internal fun ByteBuffer.asNativeShorts(): ShortBuffer = order(ByteOrder.nativeOrder()).asShortBuffer()

/** The sound of a recording made by this app. */
class RecordingReader(file: File) : AudioSource, Closeable {
    private val extractor = MediaExtractor()
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var channels = 1
    private var fed = false
    private var done = false

    init {
        try {
            extractor.setDataSource(file.path)
            if (extractor.trackCount == 0) throw IOException("no audio in ${file.name}")
            extractor.selectTrack(0)
            val format = extractor.getTrackFormat(0)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
        } catch (e: Exception) {
            extractor.release()
            throw e
        }
    }

    override fun next(): ShortArray? {
        while (!done) {
            if (!fed) feed()
            val index = codec.dequeueOutputBuffer(info, WAIT_US)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) check(codec.outputFormat)
            if (index < 0) continue
            done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            val block = samples(codec.getOutputBuffer(index)!!)
            codec.releaseOutputBuffer(index, false)
            if (block.isNotEmpty()) return block
        }
        return null
    }

    private fun feed() {
        val index = codec.dequeueInputBuffer(WAIT_US)
        if (index < 0) return
        val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
        if (size < 0) {
            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            fed = true
        } else {
            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
            extractor.advance()
        }
    }

    private fun check(format: MediaFormat) {
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        if (rate != SAMPLE_RATE) throw IOException("unexpected rate $rate")
        channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    }

    /** Some decoders give mono as two equal channels. */
    private fun samples(buffer: ByteBuffer): ShortArray {
        buffer.position(info.offset).limit(info.offset + info.size)
        val shorts = buffer.slice().asNativeShorts()
        return ShortArray(shorts.remaining() / channels) { shorts[it * channels] }
    }

    override fun close() {
        codec.release()
        extractor.release()
    }

    private companion object {
        const val WAIT_US = 5_000L
    }
}

package app.tinyasr.notes.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer

private const val BIT_RATE = 48_000
private const val WAIT_US = 10_000L

/**
 * Writes a recording as AAC with a header on every packet (ADTS), so that all of it but the last moment can be read
 * even if the app or the phone dies while recording. [toM4a] turns it into a file other apps play well.
 */
class AacWriter(file: File) : Closeable {
    private val out = FileOutputStream(file)
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val info = MediaCodec.BufferInfo()
    private var samples = 0L

    init {
        val format =
            MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    fun write(block: ShortArray) {
        var at = 0
        while (at < block.size) {
            val index = codec.dequeueInputBuffer(WAIT_US)
            if (index >= 0) {
                val buffer = codec.getInputBuffer(index)!!.asNativeShorts()
                val n = minOf(buffer.remaining(), block.size - at)
                buffer.put(block, at, n)
                codec.queueInputBuffer(index, 0, n * Short.SIZE_BYTES, time(), 0)
                at += n
                samples += n
            }
            drain(untilEnd = false)
        }
    }

    private fun time() = samples * 1_000_000 / SAMPLE_RATE

    private fun drain(untilEnd: Boolean) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (untilEnd) WAIT_US else 0)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER && !untilEnd) return
            if (index < 0) continue
            val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (info.size > 0 && !isConfig) {
                val packet = ByteArray(HEADER + info.size)
                header(packet)
                codec.getOutputBuffer(index)!!.apply { position(info.offset) }.get(packet, HEADER, info.size)
                out.write(packet)
            }
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    /** ADTS: MPEG-4, no checksum, AAC LC, 16 kHz, one channel, and the length of the packet. */
    private fun header(packet: ByteArray) {
        val size = packet.size
        packet[0] = 0xFF.toByte()
        packet[1] = 0xF1.toByte()
        packet[2] = ((1 shl 6) or (RATE_INDEX shl 2)).toByte()
        packet[3] = ((1 shl 6) or (size shr 11)).toByte()
        packet[4] = (size shr 3).toByte()
        packet[5] = (((size and 7) shl 5) or 0x1F).toByte()
        packet[6] = 0xFC.toByte()
    }

    override fun close() {
        try {
            var index: Int
            do {
                index = codec.dequeueInputBuffer(WAIT_US)
                drain(untilEnd = false)
            } while (index < 0)
            codec.queueInputBuffer(index, 0, 0, time(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(untilEnd = true)
            out.fd.sync()
        } finally {
            codec.release()
            out.close()
        }
    }

    companion object {
        private const val HEADER = 7

        /** Place of 16 kHz in the list of rates of the AAC standard. */
        private const val RATE_INDEX = 8

        /** Copies the packets of an ADTS file into an .m4a, which gets its name only once complete. */
        fun toM4a(adts: File, m4a: File) {
            val unfinished = File(m4a.path + ".tmp")
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(adts.path)
                if (extractor.trackCount == 0) throw IOException("nothing recorded")
                extractor.selectTrack(0)
                val muxer = MediaMuxer(unfinished.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    val track = muxer.addTrack(extractor.getTrackFormat(0))
                    muxer.start()
                    copy(extractor, muxer, track)
                    muxer.stop()
                } finally {
                    muxer.release()
                }
            } finally {
                extractor.release()
            }
            if (!unfinished.renameTo(m4a)) throw IOException("couldn't name $m4a")
        }

        private fun copy(extractor: MediaExtractor, muxer: MediaMuxer, track: Int) {
            val buffer = ByteBuffer.allocateDirect(64 shl 10)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) return
                info.set(0, size, extractor.sampleTime, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(track, buffer, info)
                extractor.advance()
            }
        }
    }
}

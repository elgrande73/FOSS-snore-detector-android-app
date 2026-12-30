package com.aistudio.snoredetector.afkwd.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.dsp.SpectrumAnalyzer.Companion.SAMPLE_RATE
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A recording that grows piece by piece. What was written so far can always be played, also after a
 * crash or with an empty battery. Used by one thread at a time.
 */
interface SoundFile {
    val file: File

    fun write(samples: ShortArray)

    /** Nothing can be written afterwards. */
    fun close()

    companion object {
        private const val TAG = "SoundFile"
        private const val AAC = "aac"
        private const val WAV = "wav"

        /**
         * Creates [name] in [folder]. Android requires every phone to have an encoder for AAC, which
         * takes an eighth of the space. Should there be none nevertheless, the sound is kept as it is.
         */
        fun create(folder: File, name: String): SoundFile {
            folder.mkdirs()
            return try {
                AacFile(File(folder, "$name.$AAC"))
            } catch (e: Exception) {
                Log.w(TAG, "No encoder, saving without compression", e)
                WavFile(File(folder, "$name.$WAV"))
            }
        }

        /** How long [file] plays. */
        fun millis(file: File): Long = if (file.extension == AAC) {
            Adts.countFrames(file) * Adts.SAMPLES_PER_FRAME * 1000 / SAMPLE_RATE
        } else {
            (file.length() - WavWriter.HEADER_SIZE).coerceAtLeast(0) * 1000 / (2 * SAMPLE_RATE)
        }

        /** The type of the file that [join] makes of [parts]. */
        fun typeOf(parts: List<SoundPart>): String = if (parts.any { it.file.extension == AAC }) AAC else WAV

        /** About how large that file gets. */
        fun sizeOf(parts: List<SoundPart>): Long {
            val millis = parts.sumOf { it.endMillis - it.startMillis }
            return if (typeOf(parts) == WAV) bytes(millis) else millis * SessionRecordingStore.BYTES_PER_HOUR / 3_600_000
        }

        /**
         * Writes what [parts] have between two moments as one file.
         *
         * @param keepsTimes whether silence fills what is missing between them, so that a moment in the file is
         *     still the same moment of the night. The app needs that, but nobody wants to listen to it.
         */
        fun join(
            parts: List<SoundPart>, output: OutputStream, fromMillis: Long = parts.first().startMillis, untilMillis: Long = parts.last().endMillis,
            keepsTimes: Boolean = true
        ) {
            val type = typeOf(parts)
            val pieces = parts.filter { it.startMillis < untilMillis && it.endMillis > fromMillis }
                .map { it to maxOf(fromMillis, it.startMillis)..minOf(untilMillis, it.endMillis) }
            val gaps = pieces.zipWithNext { (_, range), (_, next) -> if (keepsTimes) next.first - range.last else 0L } + 0L
            if (type == WAV) {
                val length = pieces.sumOf { (_, range) -> bytes(range.last - range.first) } + gaps.sumOf { bytes(it) }
                WavWriter.writeHeader(output, 1, SAMPLE_RATE, 16, length.toInt())
            }
            for ((piece, gap) in pieces zip gaps) {
                val (part, range) = piece
                val from = range.first - part.fileStartMillis
                val until = range.last - part.fileStartMillis
                if (type == WAV) {
                    copySamples(part.file, from, until, output::write)
                    copy(null, bytes(gap), output::write)
                } else {
                    if (part.file.extension == AAC) Adts.copy(part.file, output, from, until) else compress(part.file, output, from, until)
                    Adts.writeSilence(output, gap)
                }
            }
        }

        /** For a part of a night during which there was no encoder, so that it fits to the others. */
        private fun compress(wav: File, output: OutputStream, fromMillis: Long, untilMillis: Long) {
            val file = File.createTempFile("part", ".$AAC")
            try {
                val sound = AacFile(file)
                try {
                    copySamples(wav, fromMillis, untilMillis) { bytes ->
                        sound.write(ShortArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) })
                    }
                } finally {
                    sound.close()
                }
                FileInputStream(file).use { it.copyTo(output) }
            } finally {
                file.delete()
            }
        }

        private fun copySamples(wav: File, fromMillis: Long, untilMillis: Long, save: (ByteArray) -> Unit) = FileInputStream(wav).use { input ->
            input.skipAll(WavWriter.HEADER_SIZE + bytes(fromMillis))
            copy(input, bytes(untilMillis - fromMillis), save)
        }

        private fun bytes(millis: Long): Long = millis.coerceAtLeast(0) * SAMPLE_RATE / 1000 * 2

        /** Exactly [count] bytes. Silence stands in for what [input] does not have. */
        private fun copy(input: InputStream?, count: Long, save: (ByteArray) -> Unit) {
            var rest = count
            while (rest > 0) {
                val block = ByteArray(minOf(rest, 1L shl 16).toInt())
                input?.fill(block)
                save(block)
                rest -= block.size
            }
        }
    }
}

/**
 * The simplest container for AAC: every 64 ms of sound are a block of their own with a short header.
 * So files can be cut and joined between any two blocks, and need no index that a crash could spoil.
 */
object Adts {
    const val SAMPLES_PER_FRAME = 1024L
    private const val HEADER = 7
    private const val LOW_COMPLEXITY = 1
    private const val RATE_16_KHZ = 8

    /** A block in which every value is zero. */
    private val SILENCE = byteArrayOf(0x00, 0xC8.toByte(), 0x00, 0x80.toByte(), 0x23, 0x80.toByte())

    /** The header for a block of [size] bytes: 16 kHz, one channel. */
    fun header(size: Int): ByteArray {
        val length = size + HEADER
        return byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(),
            (LOW_COMPLEXITY shl 6 or (RATE_16_KHZ shl 2)).toByte(),
            (1 shl 6 or (length shr 11)).toByte(),
            (length shr 3).toByte(),
            (length and 7 shl 5 or 0x1F).toByte(),
            0xFC.toByte()
        )
    }

    fun writeSilence(output: OutputStream, millis: Long) {
        val block = header(SILENCE.size) + SILENCE
        for (i in 0 until millis * SAMPLE_RATE / 1000 / SAMPLES_PER_FRAME) output.write(block)
    }

    /** Without a last block that is incomplete. */
    fun countFrames(file: File): Long {
        var frames = 0L
        forEachFrame(file) { input, _, length ->
            frames++
            input.skipAll(length.toLong())
        }
        return frames
    }

    /** Copies the blocks that lie between two moments of [file]. */
    fun copy(file: File, output: OutputStream, fromMillis: Long, untilMillis: Long) {
        val frames = fromMillis * SAMPLE_RATE / 1000 / SAMPLES_PER_FRAME until (untilMillis * SAMPLE_RATE / 1000 + SAMPLES_PER_FRAME - 1) / SAMPLES_PER_FRAME
        var frame = 0L
        forEachFrame(file) { input, header, length ->
            val isWanted = frame++ in frames
            if (isWanted) {
                val content = ByteArray(length)
                input.fill(content)
                output.write(header)
                output.write(content)
            } else {
                input.skipAll(length.toLong())
            }
            frame <= frames.last
        }
    }

    /** @param action gets what follows the header and its length, which it has to read or skip. False ends it. */
    fun forEachFrame(file: File, action: (input: InputStream, header: ByteArray, length: Int) -> Boolean) {
        var rest = file.length()
        FileInputStream(file).buffered(1 shl 16).use { input ->
            val header = ByteArray(HEADER)
            while (input.fill(header) && header[0] == 0xFF.toByte()) {
                val length = (header[3].toInt() and 3 shl 11) or (header[4].toInt() and 0xFF shl 3) or (header[5].toInt() and 0xFF shr 5)
                rest -= length
                if (length < HEADER || rest < 0 || !action(input, header, length - HEADER)) return
            }
        }
    }
}

internal fun InputStream.fill(target: ByteArray): Boolean = readUpTo(target) == target.size

/** @return how many bytes there were. Only at the end, they are less than [target] can hold */
internal fun InputStream.readUpTo(target: ByteArray): Int {
    var filled = 0
    while (filled < target.size) {
        val read = read(target, filled, target.size - filled)
        if (read < 0) break
        filled += read
    }
    return filled
}

internal fun InputStream.skipAll(bytes: Long): Boolean {
    var rest = bytes
    while (rest > 0) rest -= skip(rest).also { if (it <= 0) return false }
    return true
}

/** Throws an [IllegalStateException] if the phone has no encoder that works. */
private class AacFile(override val file: File) : SoundFile {
    private var encoder = newEncoder()
    private val output = FileOutputStream(file).buffered()

    override fun write(samples: ShortArray) {
        val done = try {
            encoder.write(samples, 0)
            samples.size
        } catch (e: IllegalStateException) {
            // Android can take an encoder away or restart it. The next one goes on in the same file
            Log.w("AacFile", "The encoder failed, trying a new one", e)
            encoder.written
        }
        if (done < samples.size) {
            encoder.release()
            encoder = newEncoder()
            encoder.write(samples, done)
        }
        output.flush()
    }

    override fun close() {
        try {
            encoder.finish()
        } catch (e: IllegalStateException) {
            Log.w("AacFile", "The end of the recording may be missing", e)
        } finally {
            encoder.release()
            output.close()
        }
    }

    /** Android can also take one away while it is being made, or need a moment to restart them all. */
    private fun newEncoder(): Encoder {
        var reason: Exception? = null
        for (pause in PAUSES_MILLIS) {
            Thread.sleep(pause)
            try {
                return Encoder()
            } catch (e: Exception) {
                reason = e
            }
        }
        throw IllegalStateException("No encoder", reason)
    }

    private inner class Encoder {
        private val info = MediaCodec.BufferInfo()
        private var samplesBefore = 0L
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)

        /** How many of the samples given last have arrived in the encoder. */
        var written = 0
            private set

        init {
            try {
                val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, BITS_PER_SECOND)
                }
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
            } catch (e: Exception) {
                codec.release()
                throw e
            }
        }

        fun write(samples: ShortArray, from: Int) {
            written = from
            while (written < samples.size) {
                val index = nextInput()
                val buffer = checkNotNull(codec.getInputBuffer(index)).apply { clear() }.order(ByteOrder.nativeOrder()).asShortBuffer()
                val size = minOf(buffer.remaining(), samples.size - written)
                buffer.put(samples, written, size)
                codec.queueInputBuffer(index, 0, size * 2, micros(), 0)
                written += size
                samplesBefore += size
            }
            save(untilEnd = false)
        }

        fun finish() {
            codec.queueInputBuffer(nextInput(), 0, 0, micros(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            save(untilEnd = true)
        }

        fun release() = codec.release()

        private fun micros() = samplesBefore * 1_000_000 / SAMPLE_RATE

        /** Makes room by saving what is ready. */
        private fun nextInput(): Int {
            val deadline = System.nanoTime() + PATIENCE_NANOS
            while (true) {
                val index = codec.dequeueInputBuffer(WAIT_MICROS)
                if (index >= 0) return index
                check(System.nanoTime() < deadline) { "The encoder is stuck" }
                save(untilEnd = false)
            }
        }

        private fun save(untilEnd: Boolean) {
            val deadline = System.nanoTime() + PATIENCE_NANOS
            while (true) {
                val index = codec.dequeueOutputBuffer(info, if (untilEnd) WAIT_MICROS else 0)
                if (index >= 0) {
                    // The configuration is in every header
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val buffer = checkNotNull(codec.getOutputBuffer(index))
                        buffer.position(info.offset)
                        output.write(Adts.header(info.size))
                        output.write(ByteArray(info.size).also(buffer::get))
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                } else if (index == MediaCodec.INFO_TRY_AGAIN_LATER && (!untilEnd || System.nanoTime() > deadline)) {
                    return
                }
            }
        }
    }

    private companion object {
        const val BITS_PER_SECOND = 32_000
        const val WAIT_MICROS = 10_000L
        const val PATIENCE_NANOS = 3_000_000_000L
        val PAUSES_MILLIS = listOf(0L, 250L, 500L, 1_000L)
    }
}

private class WavFile(override val file: File) : SoundFile {
    private val output = FileOutputStream(file).also { WavWriter.writeHeader(it, 1, SAMPLE_RATE, 16, 0) }

    override fun write(samples: ShortArray) {
        val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(samples)
        output.write(bytes.array())
        WavWriter.updateHeaderSizes(output.channel)
    }

    override fun close() = output.close()
}

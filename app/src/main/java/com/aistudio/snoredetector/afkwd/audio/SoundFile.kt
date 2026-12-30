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
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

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

        /** How long [file] plays. Nothing if it is gone by now: it gets another name when it is complete, and it can be deleted. */
        fun millis(file: File): Long = if (file.extension == AAC) {
            try {
                Adts.countFrames(file) * Adts.SAMPLES_PER_FRAME * 1000 / SAMPLE_RATE
            } catch (_: IOException) {
                0
            }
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
         * @param isForPeople whether somebody listens to it outside of the app. Then it is raised, see [Volume], and what is
         *     missing between the parts is left out. Otherwise silence fills that, so that a moment in the file is still the
         *     same moment of the night.
         */
        fun join(
            parts: List<SoundPart>, output: OutputStream, fromMillis: Long = parts.first().startMillis, untilMillis: Long = parts.last().endMillis,
            isForPeople: Boolean = false
        ) {
            val type = typeOf(parts)
            val pieces = parts.filter { it.startMillis < untilMillis && it.endMillis > fromMillis }
                .map { it to maxOf(fromMillis, it.startMillis)..minOf(untilMillis, it.endMillis) }
            val gaps = pieces.zipWithNext { (_, range), (_, next) -> if (isForPeople) 0L else next.first - range.last } + 0L
            if (type == WAV) {
                val length = pieces.sumOf { (_, range) -> bytes(range.last - range.first) } + gaps.sumOf { bytes(it) }
                WavWriter.writeHeader(output, 1, SAMPLE_RATE, 16, length.toInt())
            }
            val plans = HashMap<File, IntArray>()
            for ((piece, gap) in pieces zip gaps) {
                val (part, range) = piece
                val from = range.first - part.fileStartMillis
                val until = range.last - part.fileStartMillis
                val gains = if (isForPeople) plans.getOrPut(part.file) { Volume.plan(levels(part.file)) } else null
                if (type == WAV) {
                    copySamples(part.file, from, until, gains, output::write)
                    copy(null, bytes(gap), output::write)
                } else {
                    if (part.file.extension == AAC) Adts.copy(part.file, output, from, until, gains) else compress(part.file, output, from, until, gains)
                    Adts.writeSilence(output, gap)
                }
            }
        }

        /** A copy of all of [file] that is loud enough, and in which every moment is where it was. */
        fun raise(file: File, copy: File) =
            if (file.extension == AAC) copy.writeBytes(Adts.raised(file.readBytes()))
            else copy.outputStream().buffered().use { join(listOf(SoundPart(file, 0, millis(file))), it, isForPeople = true) }

        /** How loud every block of [file] is, for [Volume.plan]. */
        private fun levels(file: File): FloatArray {
            if (file.extension == AAC) return Adts.levels(file)
            val levels = ArrayList<Float>()
            FileInputStream(file).buffered().use { input ->
                input.skipAll(WavWriter.HEADER_SIZE.toLong())
                val block = ByteArray(Volume.BLOCK * 2)
                while (input.fill(block)) levels += level(samples(block))
            }
            return levels.toFloatArray()
        }

        private fun level(samples: ShortArray): Float = Volume.level(samples.sumOf { it.toDouble() * it }, samples.size)

        private fun samples(bytes: ByteArray): ShortArray = ShortArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }

        /** For a part of a night during which there was no encoder, so that it fits to the others. */
        private fun compress(wav: File, output: OutputStream, fromMillis: Long, untilMillis: Long, gains: IntArray?) {
            val file = File.createTempFile("part", ".$AAC")
            try {
                val sound = AacFile(file)
                try {
                    copySamples(wav, fromMillis, untilMillis, gains) { sound.write(samples(it)) }
                } finally {
                    sound.close()
                }
                FileInputStream(file).use { it.copyTo(output) }
            } finally {
                file.delete()
            }
        }

        private fun copySamples(wav: File, fromMillis: Long, untilMillis: Long, gains: IntArray?, save: (ByteArray) -> Unit) = FileInputStream(wav).use { input ->
            input.skipAll(WavWriter.HEADER_SIZE + bytes(fromMillis))
            var position = bytes(fromMillis) / 2
            copy(input, bytes(untilMillis - fromMillis)) { bytes ->
                if (gains != null) raise(bytes, position, gains)
                position += bytes.size / 2
                save(bytes)
            }
        }

        /** @param position of the first of these samples in the recording */
        private fun raise(bytes: ByteArray, position: Long, gains: IntArray) {
            val samples = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            fun factor(block: Long) = Volume.factor(gains.getOrElse(block.toInt()) { gains.lastOrNull() ?: 0 })
            for (i in 0 until samples.limit()) {
                val block = (position + i) / Volume.BLOCK
                // Without steps between the blocks, which would click
                val passed = (position + i) % Volume.BLOCK / Volume.BLOCK.toFloat()
                val factor = factor(block) * (1 - passed) + factor(block + 1) * passed
                samples.put(i, (samples[i] * factor).coerceIn(-32_768f, 32_767f).toInt().toShort())
            }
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

    /** Of a block that is as loud as it can be, in dB. */
    private const val GAIN_AT_FULL_SCALE = 268f

    /** Instead of how full the buffer of a decoder is, which nobody needs for a file. This means that nobody knows it. */
    private const val NOT_KNOWN = 0x7FF

    /** How exactly the level of a block is stored there. */
    private const val STEPS_PER_DB = 8

    /**
     * The header for a block of [size] bytes: 16 kHz, one channel.
     *
     * @param level how loud the sound of the block is, in dB below the loudest one there can be. Only for the app itself, see [Volume]
     */
    fun header(size: Int, level: Float? = null): ByteArray {
        val length = size + HEADER
        val fullness = level?.let { (-it * STEPS_PER_DB).roundToInt().coerceIn(0, NOT_KNOWN / 2) } ?: NOT_KNOWN
        return byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(),
            (LOW_COMPLEXITY shl 6 or (RATE_16_KHZ shl 2)).toByte(),
            (1 shl 6 or (length shr 11)).toByte(),
            (length shr 3).toByte(),
            (length and 7 shl 5 or (fullness shr 6)).toByte(),
            (fullness and 0x3F shl 2).toByte()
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

    /** How loud every block of [file] is, in dB below the loudest sound there can be. */
    fun levels(file: File): FloatArray {
        val levels = ArrayList<Float>()
        val start = ByteArray(2)
        forEachFrame(file) { input, header, length ->
            levels += if (length >= start.size && input.fill(start)) level(header, 0, start, 0) else Volume.SILENT
            length < start.size || input.skipAll(length - start.size.toLong())
        }
        return levels.toFloatArray()
    }

    /**
     * What was measured while recording. Before beta 28 that was not stored, so it is estimated from the gain which the block was
     * compressed with. In recordings of real nights that was right by 5 dB, but of a recording without any noise it can be 14 dB too high.
     */
    private fun level(header: ByteArray, headerAt: Int, bytes: ByteArray, at: Int): Float {
        val gain = gainOf(bytes, at) ?: return Volume.SILENT
        val fullness = (header[headerAt + 5].toInt() and 0x1F shl 6) or (header[headerAt + 6].toInt() and 0xFF shr 2)
        return if (fullness == NOT_KNOWN) gain * Volume.STEP_DB - GAIN_AT_FULL_SCALE else -fullness / STEPS_PER_DB.toFloat()
    }

    /**
     * The eight bits after the kind of the block and its number. Null if it begins with something else than one channel, or is silent.
     * @param at where the block begins in [bytes]
     */
    private fun gainOf(bytes: ByteArray, at: Int): Int? =
        if (bytes[at].toInt() and 0xE0 != 0 || bytes[at] == SILENCE[0] && bytes[at + 1] == SILENCE[1]) null
        else (bytes[at].toInt() and 1 shl 7) or (bytes[at + 1].toInt() and 0xFF shr 1)

    private fun raise(bytes: ByteArray, at: Int, steps: Int) {
        val gain = (gainOf(bytes, at) ?: return) + steps
        if (gain > 0xFF) return
        bytes[at] = (bytes[at].toInt() and 0xFE or (gain shr 7)).toByte()
        bytes[at + 1] = (gain and 0x7F shl 1 or (bytes[at + 1].toInt() and 1)).toByte()
    }

    /** All blocks of a file in the memory, where they change. That takes a fifth of the time, because somebody waits until they can listen. */
    fun raised(recording: ByteArray): ByteArray {
        val starts = ArrayList<Int>()
        var at = 0
        while (at + HEADER <= recording.size && recording[at] == 0xFF.toByte()) {
            val length = lengthOf(recording, at)
            if (length < HEADER || at + length > recording.size) break
            if (length >= HEADER + 2) starts += at + HEADER
            at += length
        }
        val gains = Volume.plan(FloatArray(starts.size) { level(recording, starts[it] - HEADER, recording, starts[it]) })
        for (i in starts.indices) raise(recording, starts[i], gains[i])
        return recording
    }

    /** With the header, which says so. */
    private fun lengthOf(bytes: ByteArray, at: Int): Int =
        (bytes[at + 3].toInt() and 3 shl 11) or (bytes[at + 4].toInt() and 0xFF shl 3) or (bytes[at + 5].toInt() and 0xFF shr 5)

    /** Copies the blocks that lie between two moments of [file]. @param gains by how many steps they are raised, from the first one of the file on */
    fun copy(file: File, output: OutputStream, fromMillis: Long, untilMillis: Long, gains: IntArray? = null) {
        val frames = fromMillis * SAMPLE_RATE / 1000 / SAMPLES_PER_FRAME until (untilMillis * SAMPLE_RATE / 1000 + SAMPLES_PER_FRAME - 1) / SAMPLES_PER_FRAME
        var frame = 0L
        forEachFrame(file) { input, header, length ->
            val isWanted = frame++ in frames
            if (isWanted) {
                val content = ByteArray(length)
                input.fill(content)
                if (gains != null && length >= 2) raise(content, 0, gains.getOrElse((frame - 1).toInt()) { 0 })
                // What only the app understands stays in the app
                output.write(if (gains == null) header else header(length))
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
                val length = lengthOf(header, 0)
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

        /** How loud the sound is that has not come back yet, block by block. An encoder gives back a few blocks more than it got. */
        private val levels = ArrayDeque<Float>()
        private var lastLevel: Float? = null
        private var power = 0.0
        private var measured = 0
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
                measure(samples, written, size)
                codec.queueInputBuffer(index, 0, size * 2, micros(), 0)
                written += size
                samplesBefore += size
            }
            save(untilEnd = false)
        }

        private fun measure(samples: ShortArray, from: Int, count: Int) {
            for (i in from until from + count) {
                power += samples[i].toDouble() * samples[i]
                if (++measured < Volume.BLOCK) continue
                levels += Volume.level(power, measured)
                power = 0.0
                measured = 0
            }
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
                        lastLevel = levels.removeFirstOrNull() ?: lastLevel
                        output.write(Adts.header(info.size, lastLevel))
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

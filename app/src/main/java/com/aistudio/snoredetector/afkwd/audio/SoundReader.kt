package com.aistudio.snoredetector.afkwd.audio

import android.media.MediaCodec
import android.media.MediaFormat
import com.aistudio.snoredetector.afkwd.dsp.SpectrumAnalyzer.Companion.SAMPLE_RATE
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Gives back the sound of a recording, piece by piece. */
object SoundReader {
    private const val WAV_HEADER = 44
    private const val PIECE = 4096
    private const val WAIT_MICROS = 10_000L

    /** How often somebody waits in vain until it is certain that the decoder hangs. That makes ten seconds. */
    private const val PATIENCE = 1_000

    /** Low complexity, 16 kHz, one channel. */
    private val AAC_FORMAT = byteArrayOf(0x14, 0x08)

    /** Every block needs the one before it, and decoders start with some that are not quite right. */
    private const val BLOCKS_BEFORE = 4

    fun interface Listener {
        /**
         * @param samples only valid until this returns
         * @param position of the first of them in the recording
         * @return false if nobody wants more
         */
        fun onSamples(samples: ShortArray, count: Int, position: Long): Boolean
    }

    /**
     * @param fromMillis where to begin. It can begin a moment sooner
     * @throws IllegalStateException if the decoder of the phone doesn't work, or if another app has taken it away
     */
    fun read(file: File, fromMillis: Long = 0, listener: Listener) {
        val from = maxOf(0, fromMillis) * SAMPLE_RATE / 1000
        if (file.extension == "aac") readAac(file, from, listener) else readWav(file, from, listener)
    }

    private fun readWav(file: File, from: Long, listener: Listener) {
        val bytes = ByteArray(PIECE * 2)
        val samples = ShortArray(PIECE)
        var position = from
        FileInputStream(file).buffered().use { input ->
            if (!input.skipAll(WAV_HEADER + from * 2)) return
            do {
                val count = input.readUpTo(bytes) / 2
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples, 0, count)
                val goesOn = count > 0 && listener.onSamples(samples, count, position)
                position += count
            } while (goesOn && count == PIECE)
        }
    }

    private fun readAac(file: File, from: Long, listener: Listener) {
        val first = maxOf(0, from / Adts.SAMPLES_PER_FRAME - BLOCKS_BEFORE)
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(AAC_FORMAT))
            codec.configure(format, null, null, 0)
            codec.start()
            val output = Output(codec, first * Adts.SAMPLES_PER_FRAME, listener)
            var frame = 0L
            Adts.forEachFrame(file) { input, _, length ->
                if (frame++ < first) return@forEachFrame input.skipAll(length.toLong())
                val block = ByteArray(length)
                if (!input.fill(block)) throw EOFException()
                val index = output.freeInput() ?: return@forEachFrame false
                codec.getInputBuffer(index)!!.apply { clear() }.put(block)
                codec.queueInputBuffer(index, 0, length, micros(frame - 1), 0)
                output.take(0)
                !output.isOver
            }
            val index = output.freeInput() ?: return
            codec.queueInputBuffer(index, 0, 0, micros(frame), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            while (!output.isOver) output.take(WAIT_MICROS)
        } finally {
            codec.release()
        }
    }

    private fun micros(frame: Long) = frame * Adts.SAMPLES_PER_FRAME * 1_000_000 / SAMPLE_RATE

    /** What comes out of the decoder. */
    private class Output(private val codec: MediaCodec, private var position: Long, private val listener: Listener) {
        private val info = MediaCodec.BufferInfo()
        private var samples = ShortArray(PIECE)
        private var channels = 1

        /** Only counts the time in which somebody waited. Whoever gets the samples can take as long as they need. */
        private var waitedInVain = 0

        /** The end has come, or nobody wants more. */
        var isOver = false
            private set

        /** The number of an empty input buffer, or null if it is over before there is one. */
        fun freeInput(): Int? {
            while (!isOver) {
                val index = codec.dequeueInputBuffer(WAIT_MICROS)
                if (index >= 0) return index.also { waitedInVain = 0 }
                take(WAIT_MICROS)
            }
            return null
        }

        /** Hands over everything that is there. */
        fun take(waitMicros: Long) {
            while (!isOver) {
                val index = codec.dequeueOutputBuffer(info, waitMicros)
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (waitMicros > 0) check(++waitedInVain < PATIENCE) { "The decoder hangs" }
                    return
                }
                waitedInVain = 0
                // Some phones always give two channels
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (index < 0) continue
                val count = info.size / 2 / channels
                if (count > samples.size) samples = ShortArray(count)
                val sound = codec.getOutputBuffer(index)!!.apply { position(info.offset) }.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                for (i in 0 until count) samples[i] = sound.get(i * channels)
                codec.releaseOutputBuffer(index, false)
                isOver = count > 0 && !listener.onSamples(samples, count, position) || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                position += count
            }
        }
    }
}

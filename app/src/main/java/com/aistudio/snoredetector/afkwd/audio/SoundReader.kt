package com.aistudio.snoredetector.afkwd.audio

import android.media.MediaCodec
import android.media.MediaFormat
import com.aistudio.snoredetector.afkwd.dsp.SpectrumAnalyzer.Companion.SAMPLE_RATE
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Gives back the sound of a recording, from its start and piece by piece. */
object SoundReader {
    private const val WAV_HEADER = 44
    private const val PIECE = 4096
    private const val WAIT_MICROS = 10_000L

    /** Low complexity, 16 kHz, one channel. */
    private val AAC_FORMAT = byteArrayOf(0x14, 0x08)

    /** After this time without anything new, the decoder hangs. */
    private const val PATIENCE_NANOS = 5_000_000_000L

    /**
     * @param onSamples the array is only valid until it returns. False ends it
     * @throws IllegalStateException if the decoder of the phone doesn't work
     */
    fun read(file: File, onSamples: (samples: ShortArray, count: Int) -> Boolean) =
        if (file.extension == "aac") readAac(file, onSamples) else readWav(file, onSamples)

    private fun readWav(file: File, onSamples: (ShortArray, Int) -> Boolean) {
        val bytes = ByteArray(PIECE * 2)
        val samples = ShortArray(PIECE)
        FileInputStream(file).buffered().use { input ->
            if (input.read(ByteArray(WAV_HEADER)) < WAV_HEADER) return
            while (true) {
                var filled = 0
                while (filled < bytes.size) filled += input.read(bytes, filled, bytes.size - filled).also { if (it < 0) return@use onSamples.last(bytes, filled, samples) }
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
                if (!onSamples(samples, PIECE)) return
            }
        }
    }

    private fun ((ShortArray, Int) -> Boolean).last(bytes: ByteArray, filled: Int, samples: ShortArray) {
        val count = filled / 2
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples, 0, count)
        if (count > 0) this(samples, count)
    }

    private fun readAac(file: File, onSamples: (ShortArray, Int) -> Boolean) {
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1)
            format.setByteBuffer("csd-0", ByteBuffer.wrap(AAC_FORMAT))
            codec.configure(format, null, null, 0)
            codec.start()
            val output = Output(codec, onSamples)
            var frames = 0L
            Adts.forEachFrame(file) { input, _, length ->
                val block = ByteArray(length)
                if (!input.fill(block)) throw EOFException()
                val index = output.freeInput() ?: return@forEachFrame false
                codec.getInputBuffer(index)!!.apply { clear() }.put(block)
                codec.queueInputBuffer(index, 0, length, frames++ * Adts.SAMPLES_PER_FRAME * 1_000_000 / SAMPLE_RATE, 0)
                output.take(0)
                !output.isOver
            }
            val index = output.freeInput() ?: return
            codec.queueInputBuffer(index, 0, 0, frames * Adts.SAMPLES_PER_FRAME * 1_000_000 / SAMPLE_RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            while (!output.isOver) output.take(WAIT_MICROS)
        } finally {
            codec.release()
        }
    }

    /** What comes out of the decoder. */
    private class Output(private val codec: MediaCodec, private val onSamples: (ShortArray, Int) -> Boolean) {
        private val info = MediaCodec.BufferInfo()
        private var samples = ShortArray(PIECE)
        private var channels = 1
        private var lastNews = System.nanoTime()

        /** The end has come, or nobody wants more. */
        var isOver = false
            private set

        /** The number of an empty input buffer, or null if it is over before there is one. */
        fun freeInput(): Int? {
            while (!isOver) {
                val index = codec.dequeueInputBuffer(WAIT_MICROS)
                if (index >= 0) return index
                take(WAIT_MICROS)
            }
            return null
        }

        /** Hands over everything that is there. */
        fun take(waitMicros: Long) {
            while (!isOver) {
                val index = codec.dequeueOutputBuffer(info, waitMicros)
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    check(System.nanoTime() - lastNews < PATIENCE_NANOS) { "The decoder hangs" }
                    return
                }
                lastNews = System.nanoTime()
                // Some phones always give two channels
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                if (index < 0) continue
                val count = info.size / 2 / channels
                if (count > samples.size) samples = ShortArray(count)
                val sound = codec.getOutputBuffer(index)!!.apply { position(info.offset) }.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                for (i in 0 until count) samples[i] = sound.get(i * channels)
                codec.releaseOutputBuffer(index, false)
                isOver = count > 0 && !onSamples(samples, count) || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            }
        }
    }
}

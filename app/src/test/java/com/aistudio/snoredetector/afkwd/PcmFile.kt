package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Keeps sound exactly as it is, so that tests can compare it. */
class PcmFile(folder: File, name: String) : SoundFile {
    override val file = File(folder.apply { mkdirs() }, "$name.wav").also { WavWriter.saveWavFile(it, 16000, emptyList()) }

    /** Only adds to the file. Tests write thousands of small pieces, and a slow computer would need too long to write all of it each time. */
    override fun write(samples: ShortArray) {
        // As with an open stream, what was deleted doesn't come back
        if (!file.exists()) return
        val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(samples) }
        RandomAccessFile(file, "rw").use {
            it.seek(it.length())
            it.write(bytes.array())
            WavWriter.updateHeaderSizes(it.channel)
        }
    }

    override fun close() = Unit
}

/** The samples of a WAV file. */
fun File.samples(): ShortArray {
    val bytes = readBytes()
    return ShortArray((bytes.size - WavWriter.HEADER_SIZE) / 2).also {
        ByteBuffer.wrap(bytes, WavWriter.HEADER_SIZE, it.size * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
    }
}

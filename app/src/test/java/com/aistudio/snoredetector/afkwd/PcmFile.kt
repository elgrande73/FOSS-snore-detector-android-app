package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Keeps sound exactly as it is, so that tests can compare it. */
class PcmFile(folder: File, name: String) : SoundFile {
    override val file = File(folder.apply { mkdirs() }, "$name.wav")
    private val samples = ArrayList<ShortArray>()

    init {
        save()
    }

    override fun write(samples: ShortArray) {
        this.samples += samples
        save()
    }

    override fun close() = Unit

    private fun save() = WavWriter.saveWavFile(file, 16000, samples)
}

/** The samples of a WAV file. */
fun File.samples(): ShortArray {
    val bytes = readBytes()
    return ShortArray((bytes.size - WavWriter.HEADER_SIZE) / 2).also {
        ByteBuffer.wrap(bytes, WavWriter.HEADER_SIZE, it.size * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
    }
}

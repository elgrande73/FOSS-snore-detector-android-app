package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.dsp.SnoreDetector
import com.aistudio.snoredetector.afkwd.dsp.Sound
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Runs the detector over your own recordings and lists every sound it finds, to see how a change
 * affects real audio. Skipped unless the environment variable RECORDINGS names a folder with WAV
 * files (16 kHz, mono, 16 bit). Writes one .csv next to each of them.
 */
class RecordingsCheck {
    @Test
    fun listSounds() {
        val folder = System.getenv("RECORDINGS")
        assumeTrue("RECORDINGS is not set", folder != null)
        val files = File(folder!!).listFiles { file -> file.extension == "wav" }.orEmpty().sorted()
        val started = System.nanoTime()
        var seconds = 0.0
        for (file in files) {
            val bytes = file.readBytes()
            val samples = ShortArray((bytes.size - WAV_HEADER) / 2)
            ByteBuffer.wrap(bytes, WAV_HEADER, samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
            seconds += samples.size / 16000.0
            File(file.path.removeSuffix("wav") + "csv").writeText(
                "start,seconds,loudness,averageLevel,levelChange,toneChange,pitch,deep,likeness,repeats,snore\n" +
                    detect(samples).joinToString("\n") { s ->
                        String.format(
                            Locale.US, "%.3f,%.3f,%.3f,%.3f,%.4f,%.4f,%.4f,%.4f,%.2f,%d,%d",
                            s.startMillis / 1000.0, s.seconds, s.loudness, s.averageLevel, s.measures.levelChange,
                            s.measures.toneChange, s.measures.pitchClarity, s.measures.deepShare, s.likeness, s.repeats,
                            if (s.isSnore) 1 else 0
                        )
                    }
            )
        }
        val took = (System.nanoTime() - started) / 1e9
        println(String.format(Locale.US, "%d recordings, %.0f s of sound in %.1f s", files.size, seconds, took))
    }

    private fun detect(samples: ShortArray): List<Sound> {
        val detector = SnoreDetector()
        val sounds = ArrayList<Sound>()
        val buffer = ShortArray(1024)
        for (from in 0..samples.size - buffer.size step buffer.size) {
            samples.copyInto(buffer, 0, from, from + buffer.size)
            detector.process(buffer, buffer.size, (from + buffer.size) * 1000L / 16000)
            sounds += detector.takeSettled()
        }
        detector.finish()
        return sounds + detector.takeSettled()
    }

    private companion object {
        const val WAV_HEADER = 44
    }
}

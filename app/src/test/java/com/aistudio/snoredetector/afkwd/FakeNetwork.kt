package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.net.Uri
import androidx.core.net.toUri
import com.aistudio.snoredetector.afkwd.audio.LiteNetwork
import com.aistudio.snoredetector.afkwd.audio.Network
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.dsp.Yamnet
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.log10
import org.robolectric.Shadows.shadowOf

/** Takes the place of the network, which needs a phone. */
class FakeNetwork(private val answer: (FloatArray) -> Map<Int, Float> = ::snoringIfLoud) : Network {
    private val output = FloatArray(Yamnet.CLASSES)
    var windows = 0
        private set
    var isClosed = false
        private set

    override fun scores(window: FloatArray): FloatArray {
        check(!isClosed)
        windows++
        output.fill(0f)
        for ((kind, score) in answer(window)) output[kind] = score
        return output
    }

    override fun close() {
        isClosed = true
    }

    companion object {
        const val TALKING = 0
        const val SNORING = 38

        /** The louder a window is, the more it is like a snore. The room, which is always at -60 dB, is not. */
        fun snoringIfLoud(window: FloatArray): Map<Int, Float> {
            val level = 10 * log10(window.sumOf { it * it.toDouble() } / window.size + 1e-12)
            return mapOf(SNORING to ((level + 60) / 25).toFloat().coerceIn(0.0001f, 1f))
        }

        private val FILE = ByteArray(5_000) { (it * 7).toByte() }
        val CHOSEN: Uri = "content://downloads/yamnet.tflite".toUri()

        /** Lets the app take a small file for the right one. [forget] has to follow. */
        fun prepare(network: () -> Network = { FakeNetwork() }) {
            EarModel.sha256 = MessageDigest.getInstance("SHA-256").digest(FILE).joinToString("") { "%02x".format(it) }
            EarModel.openNetwork = { network() }
            EarModel.isSupported = { true }
        }

        /** What the user finds in "Downloads" after the browser has loaded it. */
        fun offer(app: Application, file: InputStream = FILE.inputStream()) = shadowOf(app.contentResolver).registerInputStream(CHOSEN, file)

        /** Puts the network on the phone, as if the user had done it. */
        fun install(app: Application, network: () -> Network = { FakeNetwork() }) {
            prepare(network)
            offer(app)
            check(EarModel(app).install(CHOSEN) == null)
        }

        /** Everything is as it was before. */
        fun forget(app: Application) {
            EarModel(app).remove()
            EarModel.sha256 = ORIGINAL
            EarModel.openNetwork = ::LiteNetwork
            EarModel.isSupported = SUPPORTED
        }

        private val ORIGINAL = EarModel.sha256
        private val SUPPORTED = EarModel.isSupported
        fun files(app: Application): List<String> = File(app.noBackupFilesDir, "model").list().orEmpty().toList()
    }
}

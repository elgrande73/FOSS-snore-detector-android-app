package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.LiteNetwork
import com.aistudio.snoredetector.afkwd.audio.Network
import com.aistudio.snoredetector.afkwd.audio.TrainedEar
import com.aistudio.snoredetector.afkwd.audio.lowPriorityThread
import com.aistudio.snoredetector.afkwd.dsp.EarWindows
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import kotlin.math.ceil
import kotlin.random.Random

/** Whether the network can listen on this phone. */
sealed interface EarState {
    /** There is no library for its processor. */
    data object Unsupported : EarState
    data object Missing : EarState

    /** The chosen file is being checked and tried out. */
    data object Checking : EarState

    /** @property windowMillis what this phone needs for a window, see [EarWindows] */
    data class Ready(val windowMillis: Float) : EarState {
        /** Of computing, rounded up. */
        fun minutes(windows: Int): Int = ceil(windows * windowMillis / 60_000).toInt()

        /** The same for a night with many sounds. */
        val minutesPerNight: Int get() = minutes(WINDOWS_PER_NIGHT)

        /** Of a usual battery, which holds 15 Wh, if the processor needs one watt for this. Not measured. */
        val batteryPercentPerNight: Float get() = minutesPerNight / 9f
    }

    private companion object {
        /** Of eight hours with a thousand sounds in each of them, see ARCHITECTURE.md. */
        const val WINDOWS_PER_NIGHT = 17_500
    }
}

/** Why a chosen file can't be used. */
enum class EarProblem { NOT_READ, WRONG_FILE, NOT_WORKING, TOO_SLOW }

/**
 * The file with the neural network. The app has no internet access, so the browser loads it, and the user chooses it.
 * It is always the same one, because other networks need the sound prepared in other ways. See "Who listens" in CONCEPT.md.
 */
class EarModel(private val context: Context) {
    private val file = File(context.noBackupFilesDir, "model/$FILE_NAME")
    private val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun state(): EarState = when {
        file.isFile -> EarState.Ready(prefs.getFloat(WINDOW_MILLIS, 0f))
        isSupported(context) -> EarState.Missing
        else -> EarState.Unsupported
    }

    /** For sounds that are heard now. Null without the file. @param onFailure when it can't listen any more */
    fun open(onFailure: () -> Unit = {}): TrainedEar? = if (!file.isFile) null else TrainedEar({ openNetwork(file) }) { e ->
        onFailure()
        ErrorLogger.log(context, "NETWORK_FAILED", context.getString(R.string.model_failed), e, component = "TrainedEar")
    }

    /** For somebody who has time and a thread. Null without the file. */
    fun openNetwork(): Network? = if (file.isFile) openNetwork(file) else null

    /** Checks the file that the user has chosen, tries it out and keeps it. Takes some seconds. */
    fun install(chosen: Uri): EarProblem? = try {
        val input = context.contentResolver.openInputStream(chosen)
        if (input == null) EarProblem.NOT_READ else input.use(::install)
    } catch (_: IOException) {
        EarProblem.NOT_READ
    } catch (_: SecurityException) {
        EarProblem.NOT_READ
    }

    private fun install(input: InputStream): EarProblem? {
        val part = File(file.path + ".part")
        try {
            part.parentFile!!.mkdirs()
            if (!copy(input, part)) return EarProblem.WRONG_FILE
            val millis = try {
                measure(part)
            } catch (_: ExecutionException) {
                return EarProblem.NOT_WORKING
            }
            if (millis > MAX_WINDOW_MILLIS) return EarProblem.TOO_SLOW
            if (!part.renameTo(file)) throw IOException("The model could not be moved")
            prefs.edit().putFloat(WINDOW_MILLIS, millis).apply()
            return null
        } finally {
            part.delete()
        }
    }

    /** @return false if it is another file */
    private fun copy(input: InputStream, output: File): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        output.outputStream().use {
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                size += count
                if (size > BYTES) return false
                digest.update(buffer, 0, count)
                it.write(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == sha256
    }

    /**
     * What a window takes, in milliseconds, on a thread like the one of the night.
     * @throws ExecutionException if the network doesn't work here
     */
    private fun measure(file: File): Float {
        val trial = FutureTask {
            openNetwork(file).use { network ->
                val random = Random(1)
                val noise = FloatArray(EarWindows.SIZE) { random.nextFloat() * 0.2f - 0.1f }
                val times = ArrayList<Float>()
                // On a slow phone, few of them say enough
                while (times.size < TRIALS && times.sum() < ENOUGH_MILLIS) {
                    val start = System.nanoTime()
                    network.scores(noise)
                    times += (System.nanoTime() - start) / 1_000_000f
                }
                times.sorted()[times.size / 2]
            }
        }
        lowPriorityThread("EarModel", trial).start()
        return trial.get()
    }

    /** What the network has said about the nights stays. */
    fun remove() {
        file.delete()
        prefs.edit().clear().apply()
    }

    /** Sessions that the network could not listen to afterwards, so that nobody tries it again and again. */
    var inaudible: Set<String>
        get() = prefs.getStringSet(INAUDIBLE, null).orEmpty()
        set(value) = prefs.edit().putStringSet(INAUDIBLE, value).apply()

    /**
     * Whether the user wants the network to listen to older nights. It is only stored here: Android forgets the job when
     * the user ends the app with "Force stop".
     */
    var wantsOldNights: Boolean
        get() = prefs.getBoolean(WANTS_OLD_NIGHTS, false)
        set(value) = prefs.edit { if (value) putBoolean(WANTS_OLD_NIGHTS, true) else remove(WANTS_OLD_NIGHTS).remove(OLD_NIGHTS_WORK) }

    /** What there was to do at the start, see [OldNight.work]. More, if there are more nights by now. */
    fun allWork(left: Int): Int = maxOf(prefs.getInt(OLD_NIGHTS_WORK, 0), left).also { prefs.edit { putInt(OLD_NIGHTS_WORK, it) } }

    /** How much of [OldNight.work] this phone does in a minute, measured while it did that. Null until then. */
    var workPerMinute: Float?
        get() = prefs.getFloat(WORK_PER_MINUTE, 0f).takeIf { it > 0 }
        set(value) = prefs.edit { if (value == null) remove(WORK_PER_MINUTE) else putFloat(WORK_PER_MINUTE, value) }

    companion object {
        /** From the project that made it. */
        const val URL = "https://storage.googleapis.com/mediapipe-models/audio_classifier/yamnet/float32/1/yamnet.tflite"
        const val FILE_NAME = "yamnet.tflite"
        const val BYTES = 4_126_810L

        /** Not in the backup, because these values belong to this phone. */
        private const val PREFERENCES = "ear_model"
        private const val WINDOW_MILLIS = "windowMillis"
        private const val INAUDIBLE = "inaudible"
        private const val WANTS_OLD_NIGHTS = "wantsOldNights"
        private const val OLD_NIGHTS_WORK = "oldNightsWork"
        private const val WORK_PER_MINUTE = "workPerMinute"
        private const val TRIALS = 15
        private const val ENOUGH_MILLIS = 3_000f

        /** With more, the phone would compute for four hours in a night with many sounds. */
        private const val MAX_WINDOW_MILLIS = 800f

        // Tests have another file, and no network
        var sha256 = "4d8b4a53282dc83ef04e3e7dbc4fbc98082e34e44ed798e16c3a0cdd4c584faf"
        var openNetwork: (File) -> Network = ::LiteNetwork
        var isSupported: (Context) -> Boolean = { File(it.applicationInfo.nativeLibraryDir, LiteNetwork.LIBRARY).isFile }
    }
}

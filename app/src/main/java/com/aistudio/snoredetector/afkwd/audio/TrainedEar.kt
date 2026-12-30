package com.aistudio.snoredetector.afkwd.audio

import android.os.Process
import com.aistudio.snoredetector.afkwd.dsp.Ear
import com.aistudio.snoredetector.afkwd.dsp.EarWindows
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.Yamnet
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicInteger
import org.tensorflow.lite.Interpreter

/** Lets everything else go first. Many phones have slower processor cores for that, which need less power. */
fun lowPriorityThread(name: String, work: Runnable) = Thread({
    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
    work.run()
}, name)

/** Gives a score to each of the [Yamnet.CLASSES] kinds of sounds. Not for several threads. */
interface Network : Closeable {
    /** @return only valid until the next call */
    fun scores(window: FloatArray): FloatArray
}

/**
 * Listens with a neural network, on a thread of its own that lets everything else go first: the sound of the night must
 * not wait for it. If the network fails, there are no answers any more, and Classic goes on alone.
 *
 * @param open is called on that thread, because it takes a while
 * @param startsWithinMillis a sound that has waited for longer is left out. Otherwise a phone that can't keep up would finish
 * every answer when nobody waits for it any more
 * @param onFailure for the first failure
 */
class TrainedEar(private val open: () -> Network, private val startsWithinMillis: Long = 10_000, private val onFailure: (Throwable) -> Unit) : Ear, Closeable {
    private val executor = Executors.newSingleThreadExecutor { lowPriorityThread("TrainedEar", it) }
    private val unanswered = AtomicInteger()
    private var network: Network? = null
    private var hasFailed = false

    override fun listen(windows: List<FloatArray>): Future<Hearing?> {
        if (windows.isEmpty() || executor.isShutdown || unanswered.get() >= MAX_UNANSWERED) return NO_ANSWER
        unanswered.incrementAndGet()
        live.incrementAndGet()
        val asked = System.nanoTime()
        return Question { if (System.nanoTime() - asked > startsWithinMillis * 1_000_000) null else hear(windows) }.also(executor::execute)
    }

    private inner class Question(answer: () -> Hearing?) : FutureTask<Hearing?>(answer) {
        /** Also comes when nobody waits for the answer any more, and the network is not even asked. */
        override fun done() {
            unanswered.decrementAndGet()
            live.decrementAndGet()
        }
    }

    private fun hear(windows: List<FloatArray>): Hearing? {
        if (hasFailed) return null
        return try {
            val network = network ?: open().also { network = it }
            Yamnet.hearing(highest(network, windows))
        } catch (e: Exception) {
            fail(e)
        } catch (e: LinkageError) {
            // Not for this processor
            fail(e)
        }
    }

    private fun fail(e: Throwable): Hearing? {
        hasFailed = true
        onFailure(e)
        return null
    }

    /** Lets it finish what it is doing. */
    override fun close() {
        if (executor.isShutdown) return
        executor.execute {
            network?.close()
            network = null
            hasFailed = true
        }
        executor.shutdown()
    }

    companion object {
        /** More than that means that the phone can't keep up. */
        private const val MAX_UNANSWERED = 20
        private val NO_ANSWER: Future<Hearing?> = FutureTask<Hearing?> { null }.also { it.run() }

        /** Sounds of this moment that a network still has to listen to, or is listening to. */
        private val live = AtomicInteger()

        /** For whoever listens to something that can wait. The night that is going on can't. */
        fun letLiveSoundsGoFirst() {
            while (live.get() > 0) Thread.sleep(20)
        }

        /** The highest score of every kind of sound in all [windows]. */
        fun highest(network: Network, windows: List<FloatArray>): FloatArray {
            val highest = FloatArray(Yamnet.CLASSES)
            for (window in windows) network.scores(window).forEachIndexed { kind, score -> if (score > highest[kind]) highest[kind] = score }
            return highest
        }
    }
}

/** The network in a file, run by LiteRT. */
class LiteNetwork(file: File) : Network {
    private val interpreter = Interpreter(
        FileInputStream(file).channel.use { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }, Interpreter.Options().setNumThreads(1)
    )
    private val input = ByteBuffer.allocateDirect(EarWindows.SIZE * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
    private val output = arrayOf(FloatArray(Yamnet.CLASSES))

    override fun scores(window: FloatArray): FloatArray {
        input.asFloatBuffer().put(window)
        interpreter.run(input, output)
        return output[0]
    }

    override fun close() = interpreter.close()

    companion object {
        /** The library that runs it. Android only unpacks the one for the processor of this phone. */
        const val LIBRARY = "libtensorflowlite_jni.so"
    }
}

package com.aistudio.snoredetector.afkwd.audio

import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.dsp.SpectrumAnalyzer
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Streams every captured audio frame of a session to files on its own thread, one for every
 * [SessionRecordingStore.PART_MINUTES] minutes.
 *
 * [write] is called from the detection loop and never blocks: if storage cannot keep up, frames are
 * dropped from the recording. After that, or when the microphone was gone for a while, a new part
 * begins, so that the time of every part stays right. Any failure ends the recording only; detection
 * carries on. What was written so far stays playable if the process is killed overnight.
 *
 * A plain thread rather than a service coroutine, so the last frames are still written after the
 * service scope is cancelled.
 */
class SessionRecorder(
    private val directory: File,
    queueCapacity: Int = QUEUE_CAPACITY_FRAMES,
    private val partMillis: Long = SessionRecordingStore.PART_MINUTES * 60_000L,
    private val minFreeBytes: Long = SessionRecordingStore.MIN_FREE_BYTES,
    private val freeBytes: () -> Long = { directory.usableSpace },
    private val createFile: (folder: File, name: String) -> SoundFile = SoundFile::create,
    /** With the size of the storage reserve, if the text has a place for it. */
    private val onFailure: (message: Int, cause: Throwable?) -> Unit
) {
    private class Frame(val samples: ShortArray, val startMillis: Long)

    private class Part(val sound: SoundFile, var startMillis: Long) {
        var samples = 0L
        val millis get() = millis(samples)
    }

    private val queue = ArrayBlockingQueue<Frame>(queueCapacity)
    private val accepting = AtomicBoolean(true)
    private var thread: Thread? = null
    private var folder: File? = null
    private var part: Part? = null

    fun start() {
        thread = Thread(::record, "SessionRecorder").also { it.start() }
    }

    /** The last of [samples] was heard at [endMillis]. The recorder keeps them, so they must not change afterwards. */
    fun write(samples: ShortArray, endMillis: Long) {
        if (accepting.get()) queue.offer(Frame(samples, endMillis - millis(samples.size.toLong())))
    }

    /** Stops accepting frames. Queued frames are still written; returns without waiting for that. */
    fun close() {
        accepting.set(false)
    }

    fun awaitFinished(timeoutMillis: Long) {
        thread?.join(timeoutMillis)
    }

    private fun record() {
        try {
            directory.mkdirs()
            SessionRecordingStore.prune(directory, SessionRecordingStore.MAX_KEPT_RECORDINGS - 1)
            if (freeBytes() < minFreeBytes) {
                onFailure(R.string.night_recording_skipped, null)
                return
            }
            writeFrames()
            finishPart()
        } catch (e: Exception) {
            onFailure(R.string.night_recording_failed, e)
        } finally {
            accepting.set(false)
            queue.clear()
            runCatching { part?.sound?.close() }
        }
    }

    private fun writeFrames() {
        var framesSinceCheck = 0
        while (true) {
            val frame = queue.poll(POLL_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
            if (frame == null) {
                if (accepting.get()) continue else return
            }
            save(frame)
            if (++framesSinceCheck >= CHECK_INTERVAL_FRAMES) {
                framesSinceCheck = 0
                if (freeBytes() < minFreeBytes) {
                    onFailure(R.string.night_recording_stopped, null)
                    return
                }
            }
        }
    }

    private fun save(frame: Frame) {
        val current = part?.takeIf { it.millis < partMillis && abs(frame.startMillis - it.startMillis - it.millis) < MAX_SHIFT_MILLIS }
        val part = current ?: startPart(frame.startMillis)
        // Sound can reach the app late, as right after the start, but never early
        part.startMillis = minOf(part.startMillis, frame.startMillis - part.millis)
        part.sound.write(frame.samples)
        part.samples += frame.samples.size
    }

    private fun startPart(startMillis: Long): Part {
        finishPart()
        val folder = folder ?: SessionRecordingStore.newRecording(directory, startMillis).also { folder = it }
        return Part(createFile(folder, "$startMillis"), startMillis).also { part = it }
    }

    private fun finishPart() {
        val finished = part ?: return
        part = null
        finished.sound.close()
        SessionRecordingStore.finishPart(finished.sound.file, finished.startMillis, finished.millis)
    }

    companion object {
        private const val QUEUE_CAPACITY_FRAMES = 512 // ~33 s of audio, 1 MB of memory
        private const val CHECK_INTERVAL_FRAMES = 156 // ~10 s
        private const val POLL_TIMEOUT_MILLIS = 100L

        /** More than the microphone's buffer can hold back. */
        private const val MAX_SHIFT_MILLIS = 3_000L

        private fun millis(samples: Long) = samples * 1000 / SpectrumAnalyzer.SAMPLE_RATE
    }
}

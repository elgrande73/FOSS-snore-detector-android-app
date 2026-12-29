package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import androidx.annotation.StringRes
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.dsp.EpisodeUpdate
import com.aistudio.snoredetector.afkwd.dsp.SoundPiece
import com.aistudio.snoredetector.afkwd.dsp.SpectrumAnalyzer
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Stores the episodes of a session that is going on and lets their recordings grow, one after the other and on its
 * own thread, so that a slow disk never makes the microphone lose sound.
 *
 * @param scope must outlive the recording, because the last episode is stored after it has ended.
 * @param sessionStart when the session began, for the folder of its recordings
 */
class EpisodeWriter(
    private val context: Context,
    private val repository: SnoreRepository,
    scope: CoroutineScope,
    sessionStart: Long,
    private val createFile: (folder: File, name: String) -> SoundFile = SoundFile::create,
    private val freeBytes: () -> Long = { context.filesDir.usableSpace },
    private val sessionId: () -> Long?
) {
    private val folder = SessionRecordingStore.newRecording(SessionRecordingStore.directory(context), sessionStart, isWhole = false)

    /** What is known about an episode that is still going on. */
    private class Entry {
        var id = 0

        /** Its recording, from the first piece of sound on. */
        var sound: SoundFile? = null
        var startMillis = 0L
        var samples = 0L

        /** By the user, while the episode was going on. */
        var isDeleted = false

        /** After an error. A recording with a hole in it would mislead, so it ends there. */
        var hasLostSound = false

        fun deleteRecording() {
            sound?.close()
            sound?.file?.delete()
            sound = null
        }

        fun finishRecording() {
            val sound = sound ?: return
            sound.close()
            SessionRecordingStore.finishPart(sound.file, startMillis, samples * 1000 / SpectrumAnalyzer.SAMPLE_RATE)
        }
    }

    private val tasks = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val worker = scope.launch(Dispatchers.IO) { for (task in tasks) task() }

    /** By the number of the episode. */
    private val entries = HashMap<Int, Entry>()
    private var hasReportedStorage = false

    fun save(update: EpisodeUpdate) {
        tasks.trySend {
            val entry = entries.getOrPut(update.number) { Entry() }
            // A full disk must not end the night
            attempt("HISTORY_SAVE_ERROR", R.string.episode_not_saved) {
                for (number in update.absorbed) entries.remove(number)?.let { delete(it) }
                if (!entry.isDeleted) store(update, entry)
            }
            if (update.isFinished) {
                entries.remove(update.number)
                attempt("AUDIO_CLIP_SAVE_ERROR", R.string.recording_not_saved) { entry.finishRecording() }
            }
        }
    }

    private suspend fun store(update: EpisodeUpdate, entry: Entry) {
        // The entry is worth keeping if this fails
        if (update.audio != null && !entry.hasLostSound) {
            entry.hasLostSound = (entry.sound == null && isStorageLow()) ||
                !attempt("AUDIO_CLIP_SAVE_ERROR", R.string.recording_not_saved) { record(update.audio, entry) }
        }
        val episode = update.episode
        val event = SnoreEvent(
            id = entry.id,
            timestamp = episode.startMillis,
            durationSeconds = episode.seconds,
            maxDb = episode.averageDb,
            sessionId = sessionId(),
            peakDb = episode.loudestDb,
            aboveRoomDb = episode.loudness,
            likeness = episode.likeness,
            snoreCount = episode.snores.size
        )
        if (entry.id == 0) {
            entry.id = repository.addEvent(event)
        } else if (!repository.updateEvent(event)) {
            // It must not come back
            entry.isDeleted = true
            entry.deleteRecording()
        }
    }

    /** Recordings must not fill the phone. Says so once. */
    private fun isStorageLow(): Boolean {
        val isLow = freeBytes() < SessionRecordingStore.MIN_FREE_BYTES
        if (isLow && !hasReportedStorage) {
            hasReportedStorage = true
            log("STORAGE_LOW", R.string.recordings_need_storage, null)
        }
        return isLow
    }

    private fun record(piece: SoundPiece, entry: Entry) {
        val sound = entry.sound ?: createFile(folder, "${piece.startMillis}").also {
            entry.sound = it
            entry.startMillis = piece.startMillis
        }
        sound.write(piece.samples)
        entry.samples += piece.samples.size
    }

    private suspend fun delete(entry: Entry) {
        entry.deleteRecording()
        if (entry.id != 0) repository.deleteEventById(entry.id, sessionId())
    }

    /** @return whether it worked. If not, the user finds the reason under Problems. */
    private suspend fun attempt(errorType: String, @StringRes message: Int, action: suspend () -> Unit): Boolean = try {
        action()
        true
    } catch (e: Exception) {
        log(errorType, message, e)
        false
    }

    private fun log(errorType: String, @StringRes message: Int, error: Exception?) = ErrorLogger.log(
        context = context,
        errorType = errorType,
        message = context.getString(message, SessionRecordingStore.formatSize(SessionRecordingStore.MIN_FREE_BYTES)),
        throwable = error,
        component = "EpisodeWriter"
    )

    /** Stores what is waiting. Nothing can be saved afterwards. */
    suspend fun finish() {
        tasks.close()
        worker.join()
    }
}

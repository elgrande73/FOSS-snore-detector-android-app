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
 * Stores episodes and lets their recordings grow, one after the other and on its own thread, so that
 * a slow disk never makes the microphone lose sound.
 *
 * @param scope must outlive the recording, because the last episode is stored after it has ended.
 */
class EpisodeWriter(
    private val context: Context,
    private val repository: SnoreRepository,
    scope: CoroutineScope,
    private val createFile: (folder: File, name: String) -> SoundFile = SoundFile::create,
    private val freeBytes: () -> Long = { context.filesDir.usableSpace },
    private val sessionId: () -> Long?
) {
    private val folder = File(context.filesDir, "snore_clips")

    /** What is known about an episode that is still going on. */
    private class Entry {
        var id = 0
        var file: File? = null

        /** While the recording can still grow. */
        var sound: SoundFile? = null
        var startMillis: Long? = null
        var samples = 0L

        /** By the user, while the episode was going on. */
        var isDeleted = false

        /** After an error. A recording with a hole in it would mislead, so it ends there. */
        var hasLostSound = false

        fun deleteFile() {
            sound?.close()
            sound = null
            file?.delete()
            file = null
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
                attempt("AUDIO_CLIP_SAVE_ERROR", R.string.recording_not_saved) { entry.sound?.close() }
            }
        }
    }

    private suspend fun store(update: EpisodeUpdate, entry: Entry) {
        // The entry is worth keeping if this fails
        val replaced = entry.file.takeIf { update.replacesAudio && update.audio != null }
        if (update.audio != null && !entry.hasLostSound) {
            entry.hasLostSound = (entry.file == null && isStorageLow()) ||
                !attempt("AUDIO_CLIP_SAVE_ERROR", R.string.recording_not_saved) { if (update.replacesAudio) replace(update.audio, entry) else record(update.audio, entry) }
        }
        val episode = update.episode
        val event = SnoreEvent(
            id = entry.id,
            timestamp = episode.startMillis,
            durationSeconds = episode.seconds,
            maxDb = episode.averageDb,
            audioFilePath = entry.file?.absolutePath?.takeIf { entry.samples > 0 },
            sessionId = sessionId(),
            peakDb = episode.loudestDb,
            aboveRoomDb = episode.loudness,
            likeness = episode.likeness,
            snoreCount = episode.snores.size,
            snoringSeconds = episode.snoringSeconds,
            recordingStart = entry.startMillis,
            recordingSeconds = (entry.samples.toDouble() / SpectrumAnalyzer.SAMPLE_RATE).takeIf { it > 0 }
        )
        if (entry.id == 0) {
            entry.id = repository.addEvent(event)
        } else if (!repository.updateEvent(event)) {
            // It must not come back
            entry.isDeleted = true
            entry.deleteFile()
        }
        // Only now, because until here the entry had this one
        if (replaced != null && replaced != entry.file) replaced.delete()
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
        val sound = entry.sound ?: createFile(folder, "snore_${piece.startMillis}").also {
            entry.sound = it
            entry.file = it.file
            entry.startMillis = piece.startMillis
        }
        sound.write(piece.samples)
        entry.samples += piece.samples.size
    }

    /** Puts [piece] into a new file. If that fails, the entry keeps the one it has. */
    private fun replace(piece: SoundPiece, entry: Entry) {
        val sound = createFile(folder, "snore_${piece.startMillis}_${piece.samples.size}")
        try {
            sound.write(piece.samples)
            sound.close()
        } catch (e: Exception) {
            sound.file.delete()
            throw e
        }
        entry.sound?.close()
        entry.sound = null
        entry.file = sound.file
        entry.startMillis = piece.startMillis
        entry.samples = piece.samples.size.toLong()
    }

    private suspend fun delete(entry: Entry) {
        entry.deleteFile()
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

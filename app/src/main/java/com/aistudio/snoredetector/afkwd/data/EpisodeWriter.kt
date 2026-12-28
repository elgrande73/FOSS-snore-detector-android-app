package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.EpisodeUpdate
import com.aistudio.snoredetector.afkwd.dsp.NearMissSound
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SpectrumAnalyzer
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import com.aistudio.snoredetector.afkwd.dsp.rejection
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Stores episodes and near misses with their recordings, one after the other and on its own thread,
 * so that a slow disk never makes the microphone lose sound.
 *
 * @param scope must outlive the recording, because the last episode is stored after it has ended.
 */
class EpisodeWriter(
    private val context: Context,
    private val repository: SnoreRepository,
    scope: CoroutineScope,
    private val sessionId: () -> Long?
) {
    private class Row(val id: Int, val audioFilePath: String?)

    private val tasks = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val worker = scope.launch(Dispatchers.IO) { for (task in tasks) task() }

    /** Entries of episodes that are still going on, by a snore that belongs to them. */
    private val rows = HashMap<Sound, Row>()

    fun save(update: EpisodeUpdate) {
        tasks.trySend {
            guarded("a snoring episode") {
                val episode = update.episode
                val known = episode.snores.mapNotNull { rows.remove(it) }
                // Two episodes became one, because a snore between them was confirmed later
                known.drop(1).forEach { row ->
                    row.audioFilePath?.let { File(it).delete() }
                    repository.deleteEventById(row.id)
                }
                val row = known.firstOrNull()
                val path = update.audio?.let { saveClip("snore_${episode.startMillis}.wav", it) } ?: row?.audioFilePath
                if (path != null && row?.audioFilePath != null && path != row.audioFilePath) File(row.audioFilePath).delete()
                val id = repository.saveEvent(
                    SnoreEvent(
                        id = row?.id ?: 0,
                        timestamp = episode.startMillis,
                        durationSeconds = episode.seconds,
                        maxDb = episode.averageDb,
                        audioFilePath = path,
                        sessionId = sessionId(),
                        peakDb = episode.loudestDb,
                        aboveRoomDb = episode.loudness,
                        likeness = episode.likeness,
                        snoreCount = episode.snores.size,
                        snoringSeconds = episode.snoringSeconds
                    )
                )
                if (!update.isFinished) rows[episode.snores.first()] = Row(id.toInt(), path)
            }
        }
    }

    fun save(nearMiss: NearMissSound, config: DetectionConfig) {
        tasks.trySend {
            guarded("a near miss") {
                val sound = nearMiss.sound
                repository.insertNearMiss(
                    NearMiss(
                        timestamp = sound.startMillis,
                        durationSeconds = sound.seconds.toDouble(),
                        meanDb = nearMiss.averageDb,
                        audioFilePath = saveClip("near_miss_${sound.startMillis}.wav", nearMiss.audio),
                        aboveRoomDb = sound.loudness,
                        likeness = sound.likeness,
                        repeats = sound.repeats,
                        reason = sound.rejection(config)?.name
                    )
                )
            }
        }
    }

    /** Stores what is waiting. Nothing can be saved afterwards. */
    suspend fun finish() {
        tasks.close()
        worker.join()
    }

    private fun saveClip(name: String, audio: ShortArray): String? {
        if (audio.isEmpty()) return null
        return try {
            val folder = File(context.filesDir, "snore_clips").apply { mkdirs() }
            // Replaced as a whole, because somebody may be listening to the previous version
            val draft = File(folder, "$name.tmp")
            WavWriter.saveWavFile(draft, SpectrumAnalyzer.SAMPLE_RATE, listOf(audio))
            File(folder, name).also { check(draft.renameTo(it)) { "Could not rename ${draft.name}" } }.absolutePath
        } catch (e: Exception) {
            // The entry is worth keeping without its recording
            log("AUDIO_CLIP_SAVE_ERROR", "a recording", e)
            null
        }
    }

    /** A full disk must not end the night. */
    private suspend fun guarded(what: String, save: suspend () -> Unit) = try {
        save()
    } catch (e: Exception) {
        log("HISTORY_SAVE_ERROR", what, e)
    }

    private fun log(type: String, what: String, error: Exception) = ErrorLogger.log(
        context = context,
        errorType = type,
        message = "Could not save $what: ${error.message}",
        throwable = error,
        component = "EpisodeWriter"
    )
}

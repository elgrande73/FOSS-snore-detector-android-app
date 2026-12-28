package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.LevelScale
import com.aistudio.snoredetector.afkwd.dsp.NearMissSound
import com.aistudio.snoredetector.afkwd.dsp.SnoreEpisode
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SpectrumAnalyzer
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import com.aistudio.snoredetector.afkwd.dsp.rejection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File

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
    private val sessionId: () -> Long?,
    private val onNewEpisode: () -> Unit
) {
    private val tasks = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val worker = scope.launch(Dispatchers.IO) { for (task in tasks) task() }

    /** Entries of episodes that are still going on, by a snore that belongs to them. */
    private val rows = HashMap<Sound, Int>()

    /** @param isFinished false to store what there is so far; the entry is replaced later. */
    fun save(episode: SnoreEpisode, isFinished: Boolean) {
        tasks.trySend {
            guarded("a snoring episode") {
                val known = episode.snores.firstNotNullOfOrNull { rows[it] }
                val id = repository.saveEvent(
                    SnoreEvent(
                        id = known ?: 0,
                        timestamp = episode.startMillis,
                        durationSeconds = episode.seconds,
                        maxDb = LevelScale.toDecibels(episode.averageLevel),
                        audioFilePath = saveClip("snore_${episode.startMillis}.wav", episode.audio),
                        sessionId = sessionId(),
                        peakDb = LevelScale.toDecibels(episode.loudest.loudestLevel),
                        aboveRoomDb = episode.loudness,
                        likeness = episode.likeness,
                        snoreCount = episode.snores.size
                    )
                )
                if (known == null) onNewEpisode()
                if (isFinished) rows.keys.removeAll(episode.snores.toSet()) else rows[episode.snores.first()] = id.toInt()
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
                        meanDb = LevelScale.toDecibels(sound.averageLevel),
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
            File(folder, name).also { WavWriter.saveWavFile(it, SpectrumAnalyzer.SAMPLE_RATE, listOf(audio)) }.absolutePath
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

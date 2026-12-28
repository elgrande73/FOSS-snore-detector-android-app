package com.aistudio.snoredetector.afkwd.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlin.math.log10

/**
 * One snoring episode: snores that followed each other without a pause of half a minute.
 *
 * The values from version 2.0 on are null for entries of older versions. Those measured single
 * frames with other criteria, on a scale that also counted inaudible rumble.
 */
@Immutable
@Entity(tableName = "snore_events", indices = [Index("sessionId")])
data class SnoreEvent(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val timestamp: Long,                       // Start (Epoch Millis)
    val durationSeconds: Double,               // From the first snore to the end of the last one
    val maxDb: Float,                          // Average level in dB, despite its name
    val maxRms: Float = 0f,                    // Up to 1.1.1: loudest frame (0..1)
    val meanZcr: Float = 0f,                   // Up to 1.1.1: zero-crossing rate
    val meanBandEnergy: Float = 0f,            // Up to 1.1.1: energy between 100 and 1000 Hz
    val meanLowFreqRatio: Float = 0f,          // Up to 1.1.1: share below 500 Hz
    val audioFilePath: String? = null,         // Recording of the episode
    val sessionId: Long? = null,               // MonitoringSession this event belongs to
    // From 2.0 on
    val peakDb: Float? = null,                 // Loudest moment in dB
    val aboveRoomDb: Float? = null,            // How far the snores rose above the room, on average
    val likeness: Float? = null,               // How much they sounded like snoring, 0..100
    val snoreCount: Int? = null,               // Number of snores
    val snoringSeconds: Double? = null,        // durationSeconds without pauses of ten seconds or more
    val recordingStart: Long? = null,          // The recording begins a little before the first snore, ...
    val recordingSeconds: Double? = null       // ... and ends a little after the last one
) {
    val endMillis: Long get() = timestamp + (durationSeconds * 1000).toLong()

    /** Time spent snoring, without the longer pauses in the episode. */
    val snoringTime: Double get() = snoringSeconds ?: durationSeconds

    /** Level of the loudest moment. */
    val loudestDb: Float
        get() = peakDb ?: if (maxRms > 0f) 20f * log10(maxRms) + 120f else maxDb
}

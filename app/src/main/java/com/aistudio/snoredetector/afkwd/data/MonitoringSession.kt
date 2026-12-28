package com.aistudio.snoredetector.afkwd.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig

/**
 * One monitoring run, from pressing start until the service stops.
 *
 * The row is inserted when capture starts and refreshed once a minute, so a run that ends without
 * a clean stop (process killed, phone off) keeps everything up to its last refresh.
 *
 * Rows with [isBackfilled] were rebuilt from pre-v3 events. Monitored time was never recorded for
 * those nights, so [monitoredMinutes] is 0 and they cannot have a score.
 */
@Immutable
@Entity(tableName = "monitoring_sessions")
data class MonitoringSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startTime: Long,                       // Epoch millis
    val endTime: Long,                         // Epoch millis
    val monitoredMinutes: Double,              // Audio analyzed, excluding media standby and dead input
    val snoreEventCount: Int = 0,
    val totalSnoreMinutes: Double = 0.0,
    val longestEpisodeSeconds: Double = 0.0,
    val avgPeakDb: Float? = null,              // Mean of the events' dB levels, null without events
    val maxPeakDb: Float? = null,              // Highest event dB level, null without events
    val backgroundDb: Float? = null,           // Median level of the non-snoring audio
    val appVersion: String? = null,
    val detectionSettings: String? = null,     // See DetectionConfig.toSnapshot()
    val isBackfilled: Boolean = false,
    val tags: String? = null,                  // One per line, see NightTags
    val aboveRoomDb: Float? = null,            // How far the snores rose above the room on average, from 2.0 on
    val mediaGapMinutes: Double? = null,       // Not listening, because media was playing
    val microphoneGapMinutes: Double? = null   // Not listening, because the microphone delivered nothing
)

/** Values the service knows about a running session; event summaries come from the database. */
data class SessionProgress(
    val endTime: Long,
    val monitoredMinutes: Double,
    val backgroundDb: Float?,
    val detectionSettings: String,
    val mediaGapMinutes: Double = 0.0,
    val microphoneGapMinutes: Double = 0.0
)

/** The summary columns of a session, worked out from its events. */
data class EventSummary(
    val count: Int,
    val totalSnoreMinutes: Double,
    val longestEpisodeSeconds: Double,
    val avgPeakDb: Float?,
    val maxPeakDb: Float?,
    val aboveRoomDb: Float?
) {
    companion object {
        fun from(events: List<SnoreEvent>) = EventSummary(
            count = events.size,
            totalSnoreMinutes = events.sumOf { it.snoringTime } / 60.0,
            longestEpisodeSeconds = events.maxOfOrNull { it.durationSeconds } ?: 0.0,
            avgPeakDb = if (events.isEmpty()) null else events.map { it.maxDb }.average().toFloat(),
            maxPeakDb = events.maxOfOrNull { it.loudestDb },
            aboveRoomDb = averageAboveRoom(events)
        )

        /** Longer episodes count more. */
        private fun averageAboveRoom(events: List<SnoreEvent>): Float? {
            val measured = events.filter { it.aboveRoomDb != null }
            val time = measured.sumOf { it.snoringTime }
            return if (time <= 0) null else (measured.sumOf { it.aboveRoomDb!! * it.snoringTime } / time).toFloat()
        }
    }
}

fun MonitoringSession.withSummary(summary: EventSummary) = copy(
    snoreEventCount = summary.count,
    totalSnoreMinutes = summary.totalSnoreMinutes,
    longestEpisodeSeconds = summary.longestEpisodeSeconds,
    avgPeakDb = summary.avgPeakDb,
    maxPeakDb = summary.maxPeakDb,
    aboveRoomDb = summary.aboveRoomDb
)

/** Canonical text form of the detection settings; two sessions differ only if this differs. */
fun DetectionConfig.toSnapshot(): String = listOf(
    "minLoudness=$minLoudness",
    "minLikeness=$minLikeness",
    "minSeries=$minSeries",
    "ignoreMedia=$ignoreDuringMediaPlayback"
).joinToString(";")

/** Reads [toSnapshot] back. Null for the settings of versions before 2.0, which had other criteria. */
fun parseDetectionSnapshot(text: String?): DetectionConfig? {
    val values = text?.split(';')?.associate { it.substringBefore('=') to it.substringAfter('=') } ?: return null
    return DetectionConfig(
        minLoudness = values["minLoudness"]?.toFloatOrNull() ?: return null,
        minLikeness = values["minLikeness"]?.toFloatOrNull() ?: return null,
        // Betas 5 to 8 didn't count the sound itself
        minSeries = values["minSeries"]?.toIntOrNull() ?: values["minRepeats"]?.toIntOrNull()?.plus(1) ?: return null,
        ignoreDuringMediaPlayback = values["ignoreMedia"].toBoolean()
    )
}

/** Whether the session was recorded with the detector of 2.0, which also measures dB differently. */
val MonitoringSession.usesHearingScale: Boolean get() = detectionSettings?.startsWith("minLoudness=") == true

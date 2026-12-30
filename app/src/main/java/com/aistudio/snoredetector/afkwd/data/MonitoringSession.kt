package com.aistudio.snoredetector.afkwd.data

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener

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
    val monitoredMinutes: Double,              // From start to end without the gaps, see NightEntry
    val snoreEventCount: Int = 0,
    val totalSnoreMinutes: Double = 0.0,       // Length of all episodes
    val longestEpisodeSeconds: Double = 0.0,
    val avgPeakDb: Float? = null,              // Mean of the events' dB levels, null without events
    val maxPeakDb: Float? = null,              // Highest event dB level, null without events
    val backgroundDb: Float? = null,           // Median level of the non-snoring audio
    val appVersion: String? = null,
    val detectionSettings: String? = null,     // See DetectionConfig.toSnapshot()
    val isBackfilled: Boolean = false,
    val tags: String? = null,                  // One per line, see NightTags
    val aboveRoomDb: Float? = null,            // How far the snores rose above the room on average, from 2.0 on
    val mediaGapMinutes: Double? = null,       // Paused for media. The app itself only reads gaps
    val microphoneGapMinutes: Double? = null,  // No sound from the microphone. The app itself only reads gaps
    val gaps: String? = null,                  // When the app was not listening and why, see SessionGap
    @ColumnInfo(defaultValue = "0") val isHeardByNetwork: Boolean = false, // Otherwise Classic judges it, see "Who listens" in CONCEPT.md
    val soundCount: Int? = null,               // Whatever stood out from the room, snoring or not. Null if nobody noted the sounds
    val heard: String? = null                  // What was heard while nobody snored, see QuietTime. Null until the session is counted
)

/** Values the service knows about a running session; event summaries come from the database. */
data class SessionProgress(
    val endTime: Long,
    val gaps: List<SessionGap>,
    val backgroundDb: Float?,
    val detectionSettings: String
)

/** The columns that follow from the times of a session and from its [events]. */
fun MonitoringSession.withSummary(events: List<SnoreEvent>): MonitoringSession {
    val entries = NightEntry.of(this, events)
    return copy(
        monitoredMinutes = if (isBackfilled) 0.0 else entries.monitoredSeconds / 60,
        snoreEventCount = events.size,
        totalSnoreMinutes = if (isBackfilled) events.sumOf { it.durationSeconds } / 60 else entries.snoringSeconds / 60,
        longestEpisodeSeconds = events.maxOfOrNull { it.durationSeconds } ?: 0.0,
        avgPeakDb = if (events.isEmpty()) null else events.map { it.maxDb }.average().toFloat(),
        maxPeakDb = events.maxOfOrNull { it.loudestDb },
        aboveRoomDb = averageAboveRoom(events),
        mediaGapMinutes = entries.gapSeconds(Gap.MEDIA) / 60,
        microphoneGapMinutes = entries.gapSeconds(Gap.MICROPHONE) / 60
    )
}

/** What was heard while nobody snored. @param sounds judged as in these [events] */
fun MonitoringSession.withHeard(events: List<SnoreEvent>, sounds: List<TracePoint>): MonitoringSession =
    copy(heard = QuietTime.encode(NightEntry.of(this, events).filterIsInstance<NightEntry.Quiet>().map { QuietTime.of(it, sounds) }))

/** Longer episodes count more. */
private fun averageAboveRoom(events: List<SnoreEvent>): Float? {
    val measured = events.filter { it.aboveRoomDb != null }
    val time = measured.sumOf { it.durationSeconds }
    return if (time <= 0) null else (measured.sumOf { it.aboveRoomDb!! * it.durationSeconds } / time).toFloat()
}

/** Text form of the settings with which a session is counted. See [NightCounter] for what it adds. */
fun DetectionConfig.toSnapshot(): String = "minLoudness=$minLoudness;minLikeness=$minLikeness;minSeries=$minSeries;maxBreak=$maxBreak" +
    // Classic is not mentioned, so that nights from before the choice don't have to be counted again
    if (listener == Listener.CLASSIC) "" else ";listener=$listener"

/** Reads [toSnapshot] back. Null for the settings of versions before 2.0, which had other criteria. */
fun parseDetectionSnapshot(text: String?): DetectionConfig? {
    val values = text?.split(';')?.associate { it.substringBefore('=') to it.substringAfter('=') } ?: return null
    return DetectionConfig(
        minLoudness = values["minLoudness"]?.toFloatOrNull() ?: return null,
        minLikeness = values["minLikeness"]?.toFloatOrNull() ?: return null,
        // Betas 5 to 8 didn't count the sound itself
        minSeries = values["minSeries"]?.toIntOrNull() ?: values["minRepeats"]?.toIntOrNull()?.plus(1) ?: return null,
        // Up to beta 19 it was always the same
        maxBreak = values["maxBreak"]?.toIntOrNull() ?: 30,
        listener = Listener.entries.firstOrNull { it.name == values["listener"] } ?: Listener.CLASSIC
    )
}

/** Whether the session was recorded with the detector of 2.0, which also measures dB differently. */
val MonitoringSession.usesHearingScale: Boolean get() = detectionSettings?.startsWith("minLoudness=") == true

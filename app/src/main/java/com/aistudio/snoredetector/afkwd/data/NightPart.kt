package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.Listener

/** What was recorded of a night or of one of its sessions, as far as it is still there. */
enum class Recorded { EVERYTHING, EPISODES, PARTLY, NOTHING }

/**
 * A session of a night: who judged it, and what was recorded of it. See "Who listens" in CONCEPT.md.
 *
 * @property judge null for those of versions before 2.0, which had other rules
 * @property lacksNetwork whether Classic had to judge it, because the network has not heard it
 * @property hasSounds without a single sound, there was nothing to judge
 */
data class NightPart(
    val sessionId: Long, val startMillis: Long, val endMillis: Long, val judge: Listener?, val lacksNetwork: Boolean, val hasSounds: Boolean, val recording: Recorded
)

/** Who judged this session. Null for those of versions before 2.0, which had other rules. */
val MonitoringSession.judge: Listener?
    get() = parseDetectionSnapshot(detectionSettings)?.let { if (isHeardByNetwork) it.listener else Listener.CLASSIC }

/** Whether Classic had to judge this session, because the network has not heard it. */
val MonitoringSession.lacksNetwork: Boolean
    get() = !isHeardByNetwork && parseDetectionSnapshot(detectionSettings)?.listener?.usesNetwork == true

/** Without a single sound, there was nothing to judge. That can happen in a short test, or if the app had to pause all the time. */
val MonitoringSession.hasSounds: Boolean get() = soundCount != 0 && (monitoredMinutes > 0 || !usesHearingScale)

/** What [sound], the recording of a night, has of the session [session]. */
internal fun recordingOf(session: SnoreSession, sound: NightSound?): Recorded {
    fun millisOf(part: SoundPart) = minOf(part.endMillis, session.endMillis) - maxOf(part.startMillis, session.startMillis)
    // The recording of an episode goes on for a moment after it, maybe into the next session
    val parts = sound?.parts.orEmpty().filter { millisOf(it) > MOMENT_MILLIS }.ifEmpty { return Recorded.NOTHING }
    val whole = parts.filter { it.isOfWholeNight }.ifEmpty { return Recorded.EPISODES }
    val monitored = (session.recorded?.monitoredMinutes ?: 0.0) * 60_000
    return if (monitored - whole.sumOf(::millisOf) <= maxOf(START_MILLIS, monitored / 10)) Recorded.EVERYTHING else Recorded.PARTLY
}

private const val MOMENT_MILLIS = 1_000L

/** It takes a moment until the microphone and the recording are ready. In a short session, that is more than a tenth of it. */
private const val START_MILLIS = 5_000.0

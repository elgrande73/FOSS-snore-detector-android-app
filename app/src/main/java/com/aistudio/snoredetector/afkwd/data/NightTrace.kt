package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.groupIntoEpisodes

/**
 * What was heard in one or more sessions of a night, as if they were one. The time between them looks
 * like any other time in which the app did not listen.
 */
class NightTrace private constructor(
    /** Every sound, oldest first. */
    val points: List<TracePoint>,
    /** From the start of the first session to the end of the last one. */
    val limits: LongRange,
    /** When the app did not listen. */
    val gaps: List<LongRange>,
    /** The settings that were in use, and when. Unknown for sessions of version 1. */
    val settings: List<Pair<LongRange, DetectionConfig>>
) {
    fun settingsAt(millis: Long): DetectionConfig? =
        (settings.lastOrNull { millis >= it.first.first } ?: settings.firstOrNull())?.second

    /** The episodes of snores that [isSnore] accepts, in the same way as the monitor forms them. */
    fun episodes(isSnore: (TracePoint) -> Boolean): List<List<TracePoint>> =
        points.filter(isSnore).groupIntoEpisodes({ it.timeMillis }, { it.endMillis })

    companion object {
        /** @param sessions with what was heard in them, if that is known. */
        fun of(sessions: List<Pair<MonitoringSession, Trace?>>): NightTrace {
            val sorted = sessions.sortedBy { it.first.startTime }
            val ranges = sorted.map { (session, trace) ->
                minOf(session.startTime, trace?.startMillis ?: Long.MAX_VALUE)..maxOf(session.endTime, trace?.points?.lastOrNull()?.endMillis ?: 0)
            }
            val between = ranges.zipWithNext { before, after -> before.last..after.first }.filter { it.last > it.first }
            return NightTrace(
                points = sorted.flatMap { it.second?.points.orEmpty() }.sortedBy { it.timeMillis },
                limits = ranges.first().first..ranges.maxOf { it.last },
                gaps = (sorted.flatMap { (session, _) -> SessionGap.decode(session.gaps).map { it.startMillis..it.endMillis } } + between).sortedBy { it.first },
                settings = sorted.zip(ranges).mapNotNull { (session, range) -> parseDetectionSnapshot(session.first.detectionSettings)?.let { range to it } }
            )
        }
    }
}

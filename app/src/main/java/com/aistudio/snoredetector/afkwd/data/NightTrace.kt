package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.findEpisodes
import java.util.Collections
import java.util.IdentityHashMap

/**
 * What was heard in one or more sessions of a night, as if they were one. The time between them looks
 * like any other time in which the app did not listen.
 */
class NightTrace private constructor(
    /** The sounds of each stretch in which the app listened without a gap. No episode goes on after one. */
    private val stretches: List<List<TracePoint>>,
    /** Every episode from its first to its last snore. */
    val episodes: List<LongRange>,
    /** From the start of the first session to the end of the last one. */
    val limits: LongRange,
    /** When the app did not listen. */
    val gaps: List<LongRange>,
    /** The settings that were in use, and when. Unknown for sessions of version 1. */
    val settings: List<Pair<LongRange, DetectionConfig>>
) {
    /** Every sound, oldest first. */
    val points: List<TracePoint> = stretches.flatten().sortedBy { it.startMillis }
    val snoreCount: Int = points.count { it.isSnore }

    fun settingsAt(millis: Long): DetectionConfig? =
        (settings.lastOrNull { millis >= it.first.first } ?: settings.firstOrNull())?.second

    /** The same night as if [config] had been in use. What was deleted stays that way. */
    fun with(config: DetectionConfig): NightTrace {
        val found = stretches.flatMap { sounds ->
            sounds.findEpisodes(isLikeSnore = { it.rejection != Rejection.DELETED && it.isLikeSnore(config) }, isRepeated = { it.series >= config.minSeries })
        }
        val snores = found.flatten().asSet()
        return NightTrace(
            stretches.map { sounds -> sounds.map { if (it in snores) it.copy(rejection = null) else if (it.isSnore) it.copy(rejection = Rejection.NOT_REPEATED) else it } },
            found.map { it.first().startMillis..it.last().endMillis }, limits, gaps, listOf(limits to config)
        )
    }

    companion object {
        /** @param traces what was heard, by the ID of the session. Those that are not known are missing. */
        fun of(sessions: List<SnoreSession>, traces: Map<Long, Trace>): NightTrace {
            val sorted = sessions.filter { it.recorded != null }.sortedBy { it.recorded!!.startTime }
            val recorded = sorted.map { it.recorded!! }
            val heard = recorded.map { traces[it.id] }
            val ranges = recorded.zip(heard) { session, trace ->
                minOf(session.startTime, trace?.startMillis ?: Long.MAX_VALUE)..maxOf(session.endTime, trace?.points?.lastOrNull()?.endMillis ?: 0)
            }
            val gaps = recorded.map { SessionGap.decode(it.gaps) }
            val between = ranges.zipWithNext { before, after -> before.last..after.first }.filter { it.last > it.first }
            return NightTrace(
                stretches = sorted.indices.flatMap { index -> heard[index]?.points.orEmpty().splitAt(gaps[index]).map { it.withoutDeleted(sorted[index].events) } },
                episodes = sorted.flatMap { it.events }.map { it.timestamp..it.endMillis }.sortedBy { it.first },
                limits = ranges.first().first..ranges.maxOf { it.last },
                gaps = (gaps.flatten().map { it.startMillis..it.endMillis } + between).sortedBy { it.first },
                settings = recorded.zip(ranges).mapNotNull { (session, range) -> parseDetectionSnapshot(session.detectionSettings)?.let { range to it } }
            )
        }

        private fun List<TracePoint>.splitAt(gaps: List<SessionGap>): List<List<TracePoint>> =
            (listOf(Long.MIN_VALUE) + gaps.map { it.startMillis } + Long.MAX_VALUE).zipWithNext { from, until -> filter { it.startMillis in from until until } }

        /** Whoever deletes an episode says that it was no snoring. */
        private fun List<TracePoint>.withoutDeleted(events: List<SnoreEvent>): List<TracePoint> {
            val deleted = findEpisodes(isLikeSnore = { it.isSnore }, isRepeated = { true })
                .filter { snores -> events.none { it.timestamp <= snores.last().endMillis && it.endMillis >= snores.first().startMillis } }
                .flatten().asSet()
            return if (deleted.isEmpty()) this else map { if (it in deleted) it.copy(rejection = Rejection.DELETED) else it }
        }

        /** Tells the sounds themselves apart, not their values, which would take longer. */
        private fun List<TracePoint>.asSet(): Set<TracePoint> = Collections.newSetFromMap(IdentityHashMap<TracePoint, Boolean>()).also { it += this }
    }
}

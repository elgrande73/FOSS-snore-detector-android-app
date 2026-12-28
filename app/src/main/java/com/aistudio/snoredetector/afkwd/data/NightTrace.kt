package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.breaks
import com.aistudio.snoredetector.afkwd.dsp.findEpisodes
import java.util.Collections
import java.util.IdentityHashMap

/** An episode from its first to its last snore, and the snores in it as far as they are known. */
class HeardEpisode(val range: LongRange, val snores: List<TracePoint>) {
    val breaks: List<LongRange> by lazy { snores.breaks() }
}

/**
 * What was heard in one or more sessions of a night, as if they were one. The time between them looks
 * like any other time in which the app did not listen.
 */
class NightTrace private constructor(
    /** The sounds of each stretch in which the app listened without a gap. No episode goes on after one. */
    private val stretches: List<List<TracePoint>>,
    /** Oldest first. */
    val episodes: List<HeardEpisode>,
    /** From the start of the first session to the end of the last one. */
    val limits: LongRange,
    /** When the app did not listen. */
    val gaps: List<LongRange>,
    /** The settings that were in use, and when. Unknown for sessions of version 1. */
    val settings: List<Pair<LongRange, DetectionConfig>>,
    val room: RoomCurve
) {
    /** Every sound, oldest first. */
    val points: List<TracePoint> = stretches.flatten().sortedBy { it.startMillis }
    val snoreCount: Int = points.count { it.isSnore }

    fun settingsAt(millis: Long): DetectionConfig? =
        (settings.lastOrNull { millis >= it.first.first } ?: settings.firstOrNull())?.second

    /** How loud [sound] was, in dB. */
    fun level(sound: TracePoint): Float = room.at(sound.startMillis) + sound.loudness

    /** The loudest moment of the night, in dB. */
    val loudest: Float by lazy { points.maxOfOrNull(::level) ?: 0f }

    /** @param millis for example the start of a sound */
    fun episodeAt(millis: Long): HeardEpisode? = episodes.firstOrNull { millis in it.range.first - STORED_STEP..it.range.last }

    /** Whether [episode] could have gone on, but the app stopped listening before its limit of [maxBreak] seconds had passed. */
    fun isCut(episode: HeardEpisode, maxBreak: Int): Boolean {
        val open = episode.range.last until episode.range.last + maxBreak * 1000L
        return limits.last in open || gaps.any { it.first in open }
    }

    /** The same night as if [config] had been in use. What was deleted stays that way. */
    fun with(config: DetectionConfig): NightTrace {
        val found = stretches.flatMap { sounds ->
            sounds.findEpisodes(config.maxBreak, isLikeSnore = { it.rejection != Rejection.DELETED && it.isLikeSnore(config) }, isRepeated = { it.series >= config.minSeries })
        }
        val snores = found.flatten().asSet()
        return NightTrace(
            stretches.map { sounds -> sounds.map { if (it in snores) it.copy(rejection = null) else if (it.isSnore) it.copy(rejection = Rejection.NOT_REPEATED) else it } },
            found.map { HeardEpisode(it.first().startMillis..it.last().endMillis, it) }, limits, gaps, listOf(limits to config), room
        )
    }

    companion object {
        /** The stored times of sounds are too early by less than this. The ones of episodes are exact. */
        private const val STORED_STEP = 100L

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
            val settings = recorded.map { parseDetectionSnapshot(it.detectionSettings) }
            val stretches = sorted.indices.flatMap { index ->
                heard[index]?.points.orEmpty().splitAt(gaps[index]).map { it.withoutDeleted(sorted[index].events, settings[index] ?: DetectionConfig()) }
            }
            val snores = stretches.flatten().filter { it.isSnore }.sortedBy { it.startMillis }
            fun first(millis: Long) = snores.binarySearchBy(millis - STORED_STEP) { it.startMillis }.let { if (it < 0) -it - 1 else it }
            return NightTrace(
                stretches = stretches,
                episodes = sorted.flatMap { it.events }.map { it.timestamp..it.endMillis }.sortedBy { it.first }
                    .map { range -> HeardEpisode(range, snores.subList(first(range.first), maxOf(first(range.first), first(range.last)))) },
                limits = ranges.first().first..ranges.maxOf { it.last },
                gaps = (gaps.flatten().map { it.startMillis..it.endMillis } + between).sortedBy { it.first },
                settings = settings.zip(ranges).mapNotNull { (config, range) -> config?.let { range to it } },
                room = RoomCurve(heard.filterNotNull())
            )
        }

        private fun List<TracePoint>.splitAt(gaps: List<SessionGap>): List<List<TracePoint>> =
            (listOf(Long.MIN_VALUE) + gaps.map { it.startMillis } + Long.MAX_VALUE).zipWithNext { from, until -> filter { it.startMillis in from until until } }

        /** Whoever deletes an episode says that it was no snoring. */
        private fun List<TracePoint>.withoutDeleted(events: List<SnoreEvent>, config: DetectionConfig): List<TracePoint> {
            val deleted = findEpisodes(config.maxBreak, isLikeSnore = { it.isSnore }, isRepeated = { true })
                .filter { snores -> events.none { it.timestamp <= snores.last().endMillis && it.endMillis >= snores.first().startMillis } }
                .flatten().asSet()
            return if (deleted.isEmpty()) this else map { if (it in deleted) it.copy(rejection = Rejection.DELETED) else it }
        }

        /** Tells the sounds themselves apart, not their values, which would take longer. */
        private fun List<TracePoint>.asSet(): Set<TracePoint> = Collections.newSetFromMap(IdentityHashMap<TracePoint, Boolean>()).also { it += this }
    }
}

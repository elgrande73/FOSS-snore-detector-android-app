package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.breaks
import com.aistudio.snoredetector.afkwd.dsp.findEpisodes
import com.aistudio.snoredetector.afkwd.dsp.missing
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Whether the network has listened to at least nine of ten sounds of a session. Otherwise Classic judges all of them, so
 * that a part of the night is not measured in another way than the rest.
 */
fun List<TracePoint>.isHeardByNetwork(): Boolean = count { it.hearing != null } * 10 >= size * 9

/** An episode from its first to its last snore, and the snores in it as far as they are known. */
class HeardEpisode(val range: LongRange, val snores: List<TracePoint>) {
    val breaks: List<LongRange> by lazy { snores.breaks() }
}

/**
 * What was heard in one or more sessions of a night, as if they were one. The time between them looks
 * like any other time in which the app did not listen.
 */
class NightTrace private constructor(
    private val stretches: List<Stretch>,
    /** Oldest first. */
    val episodes: List<HeardEpisode>,
    /** From the start of the first session to the end of the last one. */
    val limits: LongRange,
    /** When the app did not listen. */
    val gaps: List<LongRange>,
    val room: RoomCurve
) {
    /**
     * The sounds of a time in which the app listened without a gap. No episode goes on after one.
     *
     * @property isHeard whether the network has heard the session that this is a part of
     */
    private class Stretch(val sounds: List<TracePoint>, val isHeard: Boolean)

    /** Every sound, oldest first. */
    val points: List<TracePoint> = stretches.flatMap { it.sounds }.sortedBy { it.startMillis }
    val snoreCount: Int = points.count { it.isSnore }

    /** Whether the network has heard all sessions of this night. */
    val isHeardByNetwork: Boolean = stretches.all { it.isHeard }

    /** Whether it has heard at least one of them, so that there is something to compare. */
    val isPartlyHeard: Boolean = stretches.any { it.isHeard && it.sounds.isNotEmpty() }

    /** Whether there is a sound that somebody has to judge. */
    val hasSounds: Boolean get() = points.isNotEmpty()

    /** Whether the opinion of the network counts for [sound]. */
    fun isHeard(sound: TracePoint): Boolean =
        sound.hearing != null && stretches.any { stretch -> stretch.isHeard && stretch.sounds.any { it.startMillis == sound.startMillis } }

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

    /** The same night counted with [config]. What was deleted stays that way, and so do episodes whose sounds nobody knows. */
    fun with(config: DetectionConfig): NightTrace {
        val judged = stretches.map { Stretch(it.sounds.judgedBy(config.listenerFor(it.isHeard)), it.isHeard) }
        val found = judged.flatMap { stretch ->
            stretch.sounds.findEpisodes(config.maxBreak, isLikeSnore = { it.rejection != Rejection.DELETED && it.isLikeSnore(config) }, isRepeated = { it.series >= config.minSeries })
        }
        val snores = found.flatten().asSet()
        fun rejection(sound: TracePoint, isHeard: Boolean) = when {
            sound in snores -> null
            sound.rejection == Rejection.DELETED -> Rejection.DELETED
            else -> sound.missing(config, config.listenerFor(isHeard)) ?: Rejection.NOT_REPEATED
        }
        val heard = found.map { HeardEpisode(it.first().startMillis..it.last().endMillis, it) }
        val unknown = episodes.filter { episode -> episode.snores.isEmpty() && heard.none { it.range.first <= episode.range.last && it.range.last >= episode.range.first } }
        return NightTrace(
            judged.map { stretch ->
                Stretch(stretch.sounds.map { sound -> rejection(sound, stretch.isHeard).let { if (it == sound.rejection) sound else sound.copy(rejection = it) } }, stretch.isHeard)
            },
            (heard + unknown).sortedBy { it.range.first }, limits, gaps, room
        )
    }

    companion object {
        /** The stored times of sounds are too early by less than this. The ones of episodes are exact. */
        private const val STORED_STEP = 100L

        private fun DetectionConfig.listenerFor(isHeard: Boolean) = if (isHeard) listener else Listener.CLASSIC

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
            val stretches = sorted.indices.flatMap { index ->
                val config = parseDetectionSnapshot(recorded[index].detectionSettings) ?: DetectionConfig()
                val points = heard[index]?.points.orEmpty()
                val isHeard = points.isHeardByNetwork()
                points.splitAt(gaps[index]).map { Stretch(it.judgedBy(config.listenerFor(isHeard)).withoutDeleted(sorted[index].events, config.maxBreak), isHeard) }
            }
            val snores = stretches.flatMap { it.sounds }.filter { it.isSnore }.sortedBy { it.startMillis }
            fun first(millis: Long) = snores.binarySearchBy(millis - STORED_STEP) { it.startMillis }.let { if (it < 0) -it - 1 else it }
            return NightTrace(
                stretches = stretches,
                episodes = sorted.flatMap { it.events }.map { it.timestamp..it.endMillis }.sortedBy { it.first }
                    .map { range -> HeardEpisode(range, snores.subList(first(range.first), maxOf(first(range.first), first(range.last)))) },
                limits = ranges.first().first..ranges.maxOf { it.last },
                gaps = (gaps.flatten().map { it.startMillis..it.endMillis } + between).sortedBy { it.first },
                room = RoomCurve(heard.filterNotNull())
            )
        }

        private fun List<TracePoint>.splitAt(gaps: List<SessionGap>): List<List<TracePoint>> =
            (listOf(Long.MIN_VALUE) + gaps.map { it.startMillis }.sorted() + Long.MAX_VALUE).zipWithNext { from, until -> filter { it.startMillis in from until until } }

        /**
         * Whoever deletes an episode says that it was no snoring. So nothing counts in its time, whatever the settings are.
         *
         * @receiver the sounds as they were counted, so that a snore outside of all [events] tells of one that was deleted
         */
        private fun List<TracePoint>.withoutDeleted(events: List<SnoreEvent>, maxBreak: Int): List<TracePoint> {
            val deleted = findEpisodes(maxBreak, isLikeSnore = { it.isSnore }, isRepeated = { true }).map { it.first().startMillis..it.last().endMillis }
                .filter { time -> events.none { it.timestamp <= time.last && it.endMillis >= time.first } }
            return if (deleted.isEmpty()) this else map { sound -> if (deleted.any { sound.startMillis in it }) sound.copy(rejection = Rejection.DELETED) else sound }
        }

        /** Tells the sounds themselves apart, not their values, which would take longer. */
        private fun List<TracePoint>.asSet(): Set<TracePoint> = Collections.newSetFromMap(IdentityHashMap<TracePoint, Boolean>()).also { it += this }
    }
}

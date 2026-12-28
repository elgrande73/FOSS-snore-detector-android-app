package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import java.io.File
import kotlin.math.abs

/** A stretch of the night that can be heard, the file it is in, and the episode if it is the recording of one. */
data class SoundPart(
    val file: File,
    val startMillis: Long,
    val endMillis: Long,
    val eventId: Int? = null,
    /** The file itself can begin earlier. */
    val fileStartMillis: Long = startMillis,
    /** Whether the file goes on after [endMillis]. */
    val hasMore: Boolean = false
) {
    /** Only what lies between two moments. */
    fun between(from: Long, until: Long) =
        copy(startMillis = maxOf(from, startMillis), endMillis = minOf(until, endMillis), hasMore = hasMore || until < endMillis)
}

/** What can be heard of an entry. */
data class EntrySound(val parts: List<SoundPart>) {
    val startMillis: Long get() = parts.first().startMillis
    val endMillis: Long get() = parts.last().endMillis
    val file: File get() = parts.first().file
}

/** The recording of an episode, or its piece of the whole night if there is one in [nights]. */
fun SnoreEvent.soundIn(nights: List<SessionRecording>): EntrySound? =
    sound()?.let { EntrySound(listOf(it)) } ?: nights.soundBetween(timestamp - MARGIN_MILLIS, endMillis + MARGIN_MILLIS)

/** The file with the recording of this episode alone, if there is one. */
val SnoreEvent.ownFile: File? get() = audioFilePath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.isFile && it.length() > 0 }

/** What the recordings of whole [nights] have of an episode that has none of its own. */
fun SnoreEvent.pieceOf(nights: List<SessionRecording>): EntrySound? =
    if (ownFile != null) null else nights.soundBetween(timestamp - MARGIN_MILLIS, endMillis + MARGIN_MILLIS)

/** What was recorded between two moments in one of these nights, or null if nothing was. */
fun List<SessionRecording>.soundBetween(from: Long, until: Long): EntrySound? =
    filter { it.startTimeMillis < until && it.endTimeMillis > from }.flatMap { it.parts }
        .filter { it.startMillis < until && it.endMillis > from }.sortedBy { it.startMillis }.map { it.between(from, until) }
        .takeIf { it.isNotEmpty() }?.let(::EntrySound)

/** The own recording of an episode. */
fun SnoreEvent.sound(): SoundPart? {
    val file = audioFilePath?.takeIf { it.isNotEmpty() }?.let(::File) ?: return null
    val start = recordingStart ?: timestamp
    val part = SoundPart(file, start, start + (recordingSeconds?.let { (it * 1000).toLong() } ?: SoundFile.millis(file)), id)
    // Version 1 did not note when a recording begins. The betas of 2.0 recorded more than the episode
    return if (recordingStart == null) part else part.between(timestamp - MARGIN_MILLIS, endMillis + MARGIN_MILLIS)
}

private const val MARGIN_MILLIS = SnoreMonitor.MARGIN_MILLIS

/**
 * What can be heard of a night: all of it if the whole night was recorded, otherwise its episodes.
 * The play line can stand anywhere, and playing goes on with what was recorded next.
 */
class NightSound private constructor(
    /** Oldest first. */
    val parts: List<SoundPart>,
    /** Those of [parts] that hold everything, not only an episode. */
    val nightParts: List<SoundPart>,
    /** Where the play line stands until the user puts it somewhere else: at the first snoring. */
    val start: Long
) {
    /** The time that can be heard. Parts that follow each other are one range. */
    val ranges: List<LongRange> = parts.fold(ArrayList()) { ranges, part ->
        val last = ranges.lastOrNull()
        if (last != null && part.startMillis - last.last < SAME_RANGE_MILLIS) ranges[ranges.lastIndex] = last.first..maxOf(last.last, part.endMillis)
        else ranges += part.startMillis..part.endMillis
        ranges
    }

    val isWholeNight: Boolean get() = nightParts.isNotEmpty()

    /** Whether something can be heard from [millis] on. The line stands a bit before a sound, also before the first one of a recording. */
    fun covers(millis: Long): Boolean = ranges.any { millis in it.first - JUST_BEFORE_MILLIS..it.last }

    /** From [line] on, or from the beginning if there is nothing left to hear. */
    fun playFrom(line: Long): Long = if (line < parts.last().endMillis - ALMOST_OVER_MILLIS) line else start

    /** [millis] if that can be heard, or the start of a recording that is not further than [reachMillis] away. */
    fun snap(millis: Long, reachMillis: Long): Long {
        fun distance(range: LongRange) = abs(millis.coerceIn(range) - millis)
        val closest = ranges.minBy(::distance)
        return if (distance(closest) in 1..reachMillis) closest.first else millis
    }

    companion object {
        private const val ALMOST_OVER_MILLIS = 300L
        private const val JUST_BEFORE_MILLIS = 400L
        private const val SAME_RANGE_MILLIS = 1_000L

        /**
         * @param night the recording of the whole night, if there is one
         * @param ownSound the recording of an episode itself, if that still exists
         * @return null if nothing was recorded
         */
        fun of(night: List<SoundPart>, episodes: List<SnoreEvent>, ownSound: (SnoreEvent) -> SoundPart? = { event -> event.sound()?.takeIf { it.file.length() > 0 } }): NightSound? {
            val own = episodes.mapNotNull(ownSound)
            // Whole nights can be switched on and off while monitoring
            fun isInNight(millis: Long) = night.any { millis in it.startMillis..it.endMillis }
            val parts = (night + own.filter { !isInNight(it.startMillis) || !isInNight(it.endMillis) }).sortedBy { it.startMillis }
            if (parts.isEmpty()) return null
            val snoring = episodes.map { event -> own.firstOrNull { it.eventId == event.id }?.startMillis ?: (event.timestamp - MARGIN_MILLIS) }
                .filter { start -> parts.any { start in it.startMillis..it.endMillis } }.minOrNull()
            return NightSound(parts, night.sortedBy { it.startMillis }, start = snoring ?: parts.first().startMillis)
        }
    }
}

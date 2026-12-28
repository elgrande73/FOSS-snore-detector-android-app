package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.audio.SoundFile
import java.io.File
import kotlin.math.abs

/** A file with sound, the time it covers, and the episode it belongs to if it is the recording of one. */
data class SoundPart(val file: File, val startMillis: Long, val endMillis: Long, val eventId: Int? = null)

/** What can be heard of an entry: [parts] from [startMillis] to [endMillis]. */
data class EntrySound(val parts: List<SoundPart>, val startMillis: Long, val endMillis: Long) {
    val file: File get() = parts.first().file

    /** Whether it is a recording of its own, or a piece of a whole night. */
    val isOwn: Boolean get() = parts.first().eventId != null
}

/** The recording of an episode, or its piece of the whole night if there is one in [nights]. */
fun SnoreEvent.soundIn(nights: List<SessionRecording>): EntrySound? {
    sound()?.let { return EntrySound(listOf(it), it.startMillis, it.endMillis) }
    return nights.soundBetween(timestamp - AROUND_EPISODE_MILLIS, endMillis + AROUND_EPISODE_MILLIS)
}

/** What was recorded between two moments in one of these nights, or null if nothing was. */
fun List<SessionRecording>.soundBetween(from: Long, until: Long): EntrySound? {
    val parts = filter { it.startTimeMillis < until && it.endTimeMillis > from }.flatMap { it.parts }.filter { it.startMillis < until && it.endMillis > from }.sortedBy { it.startMillis }
    if (parts.isEmpty()) return null
    return EntrySound(parts, maxOf(from, parts.first().startMillis), minOf(until, parts.last().endMillis))
}

private const val AROUND_EPISODE_MILLIS = 1_000L

/** The own recording of an episode. Those of version 1 begin with the snoring, and only the file knows their length. */
fun SnoreEvent.sound(): SoundPart? {
    val file = audioFilePath?.takeIf { it.isNotEmpty() }?.let(::File) ?: return null
    val start = recordingStart ?: timestamp
    return SoundPart(file, start, start + (recordingSeconds?.let { (it * 1000).toLong() } ?: SoundFile.millis(file)), id)
}

/**
 * What can be heard of a night: all of it if the whole night was recorded, otherwise its episodes.
 * The play line can stand anywhere, and playing goes on with what was recorded next.
 */
class NightSound private constructor(
    /** Oldest first. */
    val parts: List<SoundPart>,
    /** Those of [parts] that hold everything, not only an episode. */
    val nightParts: List<SoundPart>,
    /** Where the episodes begin, for jumping from one to the next. */
    private val episodeStarts: List<Long>
) {
    /** The time that can be heard. Parts that follow each other are one range. */
    val ranges: List<LongRange> = parts.fold(ArrayList()) { ranges, part ->
        val last = ranges.lastOrNull()
        if (last != null && part.startMillis - last.last < SAME_RANGE_MILLIS) ranges[ranges.lastIndex] = last.first..maxOf(last.last, part.endMillis)
        else ranges += part.startMillis..part.endMillis
        ranges
    }

    val isWholeNight: Boolean get() = nightParts.isNotEmpty()
    val hasEpisodes: Boolean get() = episodeStarts.isNotEmpty()

    /** Where the play line stands until the user puts it somewhere else: at the first snoring. */
    val start: Long = episodeStarts.firstOrNull() ?: parts.first().startMillis

    fun covers(millis: Long): Boolean = ranges.any { millis in it }

    /** From [line] on, or from the beginning if there is nothing left to hear. */
    fun playFrom(line: Long): Long = if (line < parts.last().endMillis - ALMOST_OVER_MILLIS) line else start

    /** Like in a music player: back leads to the start of the episode that is being played, then to the one before it. */
    fun neighbour(line: Long, step: Int): Long? =
        if (step > 0) episodeStarts.firstOrNull { it > line } else episodeStarts.lastOrNull { it < line - BACK_TO_START_MILLIS } ?: start

    /** [millis], or the closest moment that was recorded if that is not further than [reachMillis] away. */
    fun snap(millis: Long, reachMillis: Long): Long =
        ranges.map { millis.coerceIn(it) }.minBy { abs(it - millis) }.takeIf { abs(it - millis) <= reachMillis } ?: millis

    companion object {
        private const val ALMOST_OVER_MILLIS = 300L
        private const val SAME_RANGE_MILLIS = 1_000L
        private const val BACK_TO_START_MILLIS = 2_000L

        /** @return null if nothing was recorded */
        fun of(night: List<SoundPart>, episodes: List<SnoreEvent>): NightSound? {
            val own = episodes.mapNotNull { event -> event.sound()?.takeIf { it.file.length() > 0 } }
            // Whole nights can be switched on and off while monitoring
            fun isInNight(millis: Long) = night.any { millis in it.startMillis..it.endMillis }
            val parts = (night + own.filter { !isInNight(it.startMillis) || !isInNight(it.endMillis) }).sortedBy { it.startMillis }
            if (parts.isEmpty()) return null
            val starts = episodes.map { it.recordingStart ?: (it.timestamp - AROUND_EPISODE_MILLIS) }.filter { start -> parts.any { start in it.startMillis..it.endMillis } }
            return NightSound(parts, night.sortedBy { it.startMillis }, starts.sorted())
        }
    }
}

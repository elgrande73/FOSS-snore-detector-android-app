package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import java.io.File
import kotlin.math.abs

/** A stretch of the night that can be heard, and the file it is in. */
data class SoundPart(
    val file: File,
    val startMillis: Long,
    val endMillis: Long,
    /** The file itself can begin earlier. */
    val fileStartMillis: Long = startMillis,
    /** Whether the file goes on after [endMillis]. */
    val hasMore: Boolean = false,
    /** Then it stays when an episode is deleted. */
    val isOfWholeNight: Boolean = false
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

/** What can be heard of an episode: whatever was recorded in its time. Only in version 1 it had a recording of its own. */
fun SnoreEvent.soundIn(recordings: List<SessionRecording>): EntrySound? =
    ownSound()?.let { EntrySound(listOf(it)) } ?: recordings.soundBetween(timestamp - MARGIN_MILLIS, endMillis + MARGIN_MILLIS)
        // If its recording was deleted, there is still what was before and after it
        ?.takeIf { sound -> sound.parts.any { it.startMillis < endMillis && it.endMillis > timestamp } }

/** The same sound of [entry], or of a part that was marked, wherever its files are by now: the recording of a night that is going on changes. */
fun EntrySound.upToDate(entry: NightEntry?, recordings: () -> List<SessionRecording>): EntrySound? = when {
    parts.all { it.file.exists() } -> this
    entry is NightEntry.Snoring -> entry.event.soundIn(recordings())
    entry is NightEntry.Quiet -> recordings().quietBetween(entry.startMillis, entry.endMillis)
    else -> recordings().soundBetween(startMillis, endMillis)
}

/** What was recorded between two moments, or null if nothing was. */
fun List<SessionRecording>.soundBetween(from: Long, until: Long): EntrySound? = partsBetween(from, until).toSound()

/** The same for time without snoring. A recording of an episode next to it goes on for a moment, which doesn't count. */
fun List<SessionRecording>.quietBetween(from: Long, until: Long): EntrySound? {
    val (nights, episodes) = partition { it.isWhole }
    return (nights.partsBetween(from, until) + episodes.partsBetween(from + EDGE_MILLIS, until - EDGE_MILLIS)).toSound()
}

private fun List<SessionRecording>.partsBetween(from: Long, until: Long): List<SoundPart> =
    if (until <= from) emptyList()
    else filter { it.startTimeMillis < until && it.endTimeMillis > from }.flatMap { it.parts }.filter { it.startMillis < until && it.endMillis > from }.map { it.between(from, until) }

private fun List<SoundPart>.toSound(): EntrySound? = eachMomentOnce().takeIf { it.isNotEmpty() }?.let(::EntrySound)

/** Whole nights can be switched on and off while monitoring, and then both are recorded for a while. */
private fun List<SoundPart>.eachMomentOnce(): List<SoundPart> {
    val parts = ArrayList<SoundPart>()
    for (part in sortedBy { !it.isOfWholeNight }) {
        var from = part.startMillis
        for (known in parts.filter { it.startMillis < part.endMillis && it.endMillis > part.startMillis }.sortedBy { it.startMillis }) {
            if (known.startMillis > from) parts += part.between(from, known.startMillis)
            from = maxOf(from, known.endMillis)
        }
        if (part.endMillis > from) parts += part.between(from, part.endMillis)
    }
    return parts.sortedBy { it.startMillis }
}

/** The file that has only this episode, if there is one: in version 1, and in betas of 2.0 until [NightCounter] moves it to the others. */
val SnoreEvent.ownFile: File? get() = audioFilePath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.isFile && it.length() > 0 }

/** Version 1 did not note when a recording begins, and how long it is. */
fun SnoreEvent.ownSound(): SoundPart? = ownFile?.let { file ->
    val start = recordingStart ?: timestamp
    SoundPart(file, start, start + (recordingSeconds?.let { (it * 1000).toLong() } ?: SoundFile.millis(file)))
}

private const val MARGIN_MILLIS = SnoreMonitor.MARGIN_MILLIS

/** The margin of an episode, and a second because the times of entries are rounded. */
private const val EDGE_MILLIS = MARGIN_MILLIS + 1_000

/**
 * What can be heard of a night: all of it if the whole night was recorded, otherwise what was an episode
 * with the settings of that night. The play line can stand anywhere, and playing goes on with what was recorded next.
 */
class NightSound private constructor(
    /** Oldest first. */
    val parts: List<SoundPart>,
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

    /** What can be heard between two moments, or null if there is nothing. A recording next to them goes on for a moment, which doesn't count. */
    fun between(times: LongRange): EntrySound? {
        val heard = ranges.map { maxOf(it.first, times.first)..minOf(it.last, times.last) }.filter { it.last - it.first > EDGE_MILLIS || it.last > it.first && it == times }
        return parts.filter { part -> heard.any { it.overlaps(part.startMillis..part.endMillis) } }.map { it.between(times.first, times.last) }.takeIf { it.isNotEmpty() }?.let(::EntrySound)
    }

    /** Whether some of it holds everything, not only the episodes. */
    val isWholeNight: Boolean = parts.any { it.isOfWholeNight }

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
         * @param recordings of this night
         * @param sounds what can be heard of its [episodes], by their IDs
         * @return null if nothing was recorded
         */
        fun of(recordings: List<SessionRecording>, episodes: List<SnoreEvent>, sounds: Map<Int, EntrySound>): NightSound? {
            val own = episodes.filter { it.audioFilePath != null }.flatMap { sounds[it.id]?.parts.orEmpty() }
            val parts = (recordings.flatMap { it.parts } + own).eachMomentOnce()
            if (parts.isEmpty()) return null
            return NightSound(parts, start = sounds.values.minOfOrNull { it.startMillis } ?: parts.first().startMillis)
        }
    }
}

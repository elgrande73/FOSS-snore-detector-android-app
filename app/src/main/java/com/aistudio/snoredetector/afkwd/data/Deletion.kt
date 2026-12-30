package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.audio.SoundFile

/** What to do with something that the user no longer wants, see "Deleting" in CONCEPT.md. */
enum class Deletion {
    /** Nobody can hear it any more, but the entry stays. */
    RECORDING,

    /** Nothing is known about this time any more. */
    ENTRY,

    /** Deletes nothing. The episode was no snoring, so its time counts as time without snoring. */
    FALSE_ALARM
}

/** What the buttons below a chart and in the list are about: an [entry] of a night, or a part of it that was marked. */
data class NightPiece(val night: HistoryNight, val times: LongRange, val entry: NightEntry? = null) {
    constructor(night: HistoryNight, entry: NightEntry) : this(night, entry.startMillis..entry.endMillis, entry)

    /** What can be heard of it. */
    val sound: EntrySound? = when (entry) {
        is NightEntry.Snoring -> night.sounds[entry.event.id]
        is NightEntry.Quiet -> entry.sound
        is NightEntry.NotMonitored -> null
        null -> night.sound?.between(times)
    }
}

/**
 * What the user no longer wants: entries, a part that was marked, or whole sessions.
 *
 * @property times to the millisecond, while entries begin and end at whole seconds
 * @property entries how many of them there are. None if a part was marked
 * @property episodes if there is nothing else, because only they can be a false alarm
 * @property bytes about what the recordings of all that take
 */
data class ToDelete(
    val times: List<LongRange>, val sessions: Set<Long> = emptySet(), val entries: Int = 0, val episodes: List<SnoreEvent> = emptyList(), val bytes: Long = 0
) {
    val choices: List<Deletion>
        get() = listOfNotNull(Deletion.RECORDING.takeIf { bytes > 0 }, Deletion.ENTRY, Deletion.FALSE_ALARM.takeIf { episodes.isNotEmpty() })

    companion object {
        fun of(piece: NightPiece): ToDelete = if (piece.entry == null) ToDelete(listOf(piece.times), bytes = piece.sound.bytes) else of(listOf(piece), emptyMap())

        /** What is ticked in History. */
        fun of(history: History, selection: Selection): ToDelete {
            val sessions = history.nights.flatMap { night -> night.sessions.filter(selection::isWhole).map { night to it } }
            return of(
                history.nights.flatMap { night -> night.entries.filter { selection.contains(it) && !selection.isWhole(night.sessionAt(it.startMillis)) }.map { NightPiece(night, it) } },
                sessions.associate { (night, session) -> session.recorded!!.id to night.sound?.between(session.startMillis..session.endMillis).bytes }
            )
        }

        /** @param sessions with the size of their recordings */
        private fun of(entries: List<NightPiece>, sessions: Map<Long, Long>) = ToDelete(
            times = entries.map { it.night.exactTimes(it.entry!!) }, sessions.keys, entries.size,
            episodes = entries.mapNotNull { (it.entry as? NightEntry.Snoring)?.event }.takeIf { it.size == entries.size && sessions.isEmpty() }.orEmpty(),
            bytes = entries.sumOf { it.sound.bytes } + sessions.values.sum()
        )

        private val EntrySound?.bytes: Long get() = if (this == null) 0 else SoundFile.sizeOf(parts)
    }
}

/** The same times without overlaps, oldest first. What is less than [closeMillis] apart becomes one. */
fun List<LongRange>.merged(closeMillis: Long = 0): List<LongRange> = sortedBy { it.first }.fold(ArrayList()) { all, time ->
    val last = all.lastOrNull()
    if (last != null && time.first - last.last <= closeMillis) all[all.lastIndex] = last.first..maxOf(last.last, time.last) else all += time
    all
}

/** What is left of this time without [others]. */
fun LongRange.without(others: List<LongRange>): List<LongRange> {
    val cuts = others.filter { it.overlaps(this) }.merged()
    return (listOf(first) + cuts.map { it.last }).zip(cuts.map { it.first } + last).filter { (from, until) -> until > from }.map { (from, until) -> from..until }
}

/** Whether they have more than a border in common. */
fun LongRange.overlaps(other: LongRange): Boolean = first < other.last && last > other.first

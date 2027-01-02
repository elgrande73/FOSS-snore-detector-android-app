package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import kotlin.math.abs

/**
 * Longest silence that still counts as the same session. Long enough that a quiet stretch
 * does not split a night in two, and shorter than the time awake between two nights.
 */
const val SESSION_GAP_MILLIS = 4L * 60L * 60L * 1000L

/**
 * The snore events of one night. [recorded] is the stored monitoring session they belong to. Events
 * without one are grouped by the gaps between them, so their span is that of the events themselves.
 * A night without snoring has no [events], but always [recorded].
 */
data class SnoreSession(val events: List<SnoreEvent>, val recorded: MonitoringSession? = null) {
    private val measured = recorded?.takeUnless { it.isBackfilled }

    val startMillis: Long = listOfNotNull(events.minOfOrNull { it.timestamp }, measured?.startTime).min()
    val endMillis: Long = listOfNotNull(events.maxOfOrNull { it.endMillis }, measured?.endTime).max()

    /** Different for every session in a list. */
    val key: String = recorded?.let { "session_${it.id}" } ?: "events_from_${events.first().id}"

    /** @param id of the session that is going on, or null if there is none */
    fun isRunning(id: Long?): Boolean = id != null && recorded?.id == id
}

/**
 * Splits [events], sorted by timestamp in either direction, into sessions: by the stored session
 * where there is one, and wherever two neighbouring events without one are more than [gapMillis]
 * apart. The order of [events] is preserved.
 */
fun groupEventsIntoSessions(
    events: List<SnoreEvent>,
    recorded: List<MonitoringSession> = emptyList(),
    gapMillis: Long = SESSION_GAP_MILLIS
): List<SnoreSession> {
    val recordedById = recorded.associateBy { it.id }
    val groups = mutableListOf<MutableList<SnoreEvent>>()
    // By ID, not by neighbour: a changed phone clock can interleave the events of two sessions
    val groupById = mutableMapOf<Long, MutableList<SnoreEvent>>()
    var ungrouped: MutableList<SnoreEvent>? = null
    for (event in events) {
        val id = event.sessionId
        if (id != null) {
            groupById.getOrPut(id) { mutableListOf<SnoreEvent>().also(groups::add) }.add(event)
            ungrouped = null
        } else {
            val current = ungrouped?.takeIf { abs(event.timestamp - it.last().timestamp) <= gapMillis }
                ?: mutableListOf<SnoreEvent>().also(groups::add)
            current.add(event)
            ungrouped = current
        }
    }
    return groups.map { SnoreSession(it, recordedById[it.first().sessionId]) }
}

/**
 * A night with everything that happened in it. Its sessions belong together in the same way as in the
 * statistics, and the dashboard shows the same object, so that they all agree.
 */
class HistoryNight(
    /** Oldest first. */
    val sessions: List<SnoreSession>,
    /** From the start of the night to its end, see [NightEntry]. */
    val entries: List<NightEntry>,
    /** What can be heard of the episodes, by their IDs. */
    val sounds: Map<Int, EntrySound> = emptyMap(),
    /** What can be heard of the night. Null if nothing was recorded. */
    val sound: NightSound? = null,
    /** By the start of the entry that they are shown at. */
    private val notes: Map<Long, List<Note>> = emptyMap()
) {
    val key: String = sessions.first().key
    val range: LongRange get() = entries.first().startMillis..entries.maxOf { it.endMillis }

    /** Null for entries that belong to no session. */
    val summary: NightSummary? = sessions.mapNotNull { it.recorded }.takeIf { it.isNotEmpty() }?.let { NightStats.summarizeNight(it) }

    /** Version 1 only noted snoring, so nobody knows how long there was none. */
    val isComplete: Boolean = sessions.any { it.recorded?.isBackfilled == false }
    val snoringSeconds: Double = entries.snoringSeconds
    val monitoredSeconds: Double = entries.monitoredSeconds

    /** The app listened, and there was no episode. Whoever got no sound from the microphone can't know. See "What the app can't tell" in CONCEPT.md. */
    val isWithoutSnoring: Boolean = monitoredSeconds > 0 && entries.none { it is NightEntry.Snoring }

    /** The sessions of which every sound is known. Older versions did not note them. */
    val tracedSessions: List<Long> get() = sessions.mapNotNull { it.recorded }.filter { it.usesHearingScale }.map { it.id }

    val events: List<SnoreEvent> get() = entries.mapNotNull { (it as? NightEntry.Snoring)?.event }

    /** Its sessions, with who judged them and what was recorded of them. Those without a sound only if there are no others. */
    val parts: List<NightPart> by lazy {
        val all = sessions.mapNotNull { session ->
            session.recorded?.let { NightPart(it.id, session.startMillis, session.endMillis, it.judge, it.lacksNetwork, it.hasSounds, recordingOf(session, sound)) }
        }
        all.filter { it.hasSounds }.ifEmpty { all }
    }

    /** What was recorded of all of it. */
    val recording: Recorded
        get() {
            // Entries that belong to no session
            if (parts.isEmpty()) return if (sound == null) Recorded.NOTHING else Recorded.EPISODES
            return parts.map { it.recording }.distinct().singleOrNull() ?: Recorded.PARTLY
        }

    /**
     * What the night was at [millis]. The recording of an episode begins a second before it and ends a
     * second after it, and the times of entries are rounded, so what is that close belongs to the episode.
     */
    fun entryAt(millis: Long): NightEntry =
        entries.firstOrNull { it is NightEntry.Snoring && millis in it.startMillis - CLOSE_MILLIS..it.endMillis + CLOSE_MILLIS }
            ?: entries.lastOrNull { it.startMillis <= millis } ?: entries.first()

    /** What the user has written about [entry]. Those of several entries that are one now are all there. */
    fun notesOf(entry: NightEntry): List<Note> = notes[entry.startMillis].orEmpty()
    fun noteOf(entry: NightEntry): String? = notesOf(entry).takeIf { it.isNotEmpty() }?.joinToString(", ") { it.text }

    /** Whether [entry] can be deleted, and ticked for that. The night that is going on has to stay until it is over. @param running see [SnoreSession.isRunning] */
    fun canDelete(entry: NightEntry, running: Long?): Boolean = entry.canBeSelected && !sessionAt(entry.startMillis).isRunning(running)

    /** When [entry] began and ended, not rounded to whole seconds: what belongs to the episodes next to it is not a part of it. */
    fun exactTimes(entry: NightEntry): LongRange {
        if (entry is NightEntry.Snoring) return entry.event.timestamp..entry.event.endMillis
        val index = entries.indexOf(entry)
        val from = (entries.getOrNull(index - 1) as? NightEntry.Snoring)?.event?.endMillis ?: entry.startMillis
        return from..((entries.getOrNull(index + 1) as? NightEntry.Snoring)?.event?.timestamp ?: entry.endMillis)
    }

    /** The exact times of the entry at [millis], for whoever wants to mark a part of it. */
    fun partAt(millis: Long): LongRange = exactTimes(entryAt(millis.coerceIn(range)))

    /** The session that was going on at [millis], or the one before it. Entries begin at whole seconds, sessions don't. */
    fun sessionAt(millis: Long): SnoreSession = sessions.lastOrNull { it.startMillis - 500 <= millis } ?: sessions.first()

    /** The episode that is closest to [millis], if that is not further than [reachMillis] away. */
    fun episodeNear(millis: Long, reachMillis: Long): NightEntry.Snoring? {
        fun distance(entry: NightEntry) = maxOf(entry.startMillis - millis, millis - entry.endMillis, 0)
        return entries.filterIsInstance<NightEntry.Snoring>().minByOrNull(::distance)?.takeIf { distance(it) <= reachMillis }
    }

    /**
     * The same night with the episodes of [trace] instead of its own, for example those that other settings find. Only
     * their times are known. Whatever is not from a session with known sounds, such as an episode of version 1, stays.
     */
    fun with(trace: NightTrace): HistoryNight = of(
        sessions.map { session ->
            if (session.recorded?.usesHearingScale != true) session
            else session.copy(events = trace.episodes.map { it.range }.filter { it.first in session.startMillis..session.endMillis }.map { SnoreEvent(timestamp = it.first, durationSeconds = (it.last - it.first) / 1000.0, maxDb = 0f) })
        },
        recordings = emptyList()
    )

    companion object {
        private const val CLOSE_MILLIS = SnoreMonitor.MARGIN_MILLIS + 500

        /** @param recordings and @param notes of this and maybe of other nights */
        fun of(sessions: List<SnoreSession>, recordings: List<SessionRecording>, notes: List<Note> = emptyList()): HistoryNight {
            val entries = ArrayList<NightEntry>()
            for (session in sessions) {
                val heard = QuietTime.decode(session.recorded?.heard)
                val own = NightEntry.of(session.recorded, session.events).map { if (it is NightEntry.Quiet && heard.isNotEmpty()) it.copy(heard = heard.heardIn(it)) else it }
                val end = entries.lastOrNull()?.endMillis
                val start = own.firstOrNull()?.startMillis
                // A break. Nothing is known about the time between two entries of version 1
                if (end != null && start != null && start > end && session.recorded?.isBackfilled == false) entries += NightEntry.NotMonitored(end, start, null)
                entries += own
            }
            if (entries.isEmpty()) return HistoryNight(sessions, entries)
            val times = entries.first().startMillis - CLOSE_MILLIS..entries.maxOf { it.endMillis } + CLOSE_MILLIS
            val own = recordings.filter { it.startTimeMillis < times.last && it.endTimeMillis > times.first }
            val events = sessions.flatMap { it.events }
            val sounds = HashMap<Int, EntrySound>()
            for (event in events) event.soundIn(own)?.let { sounds[event.id] = it }
            return HistoryNight(
                sessions, entries.map { if (it is NightEntry.Quiet) it.copy(sound = own.quietBetween(it.startMillis, it.endMillis)) else it },
                sounds, NightSound.of(own, events, sounds), notes.mapNotNull { note -> entries.entryOf(note)?.let { it.startMillis to note } }.groupBy({ it.first }, { it.second })
            )
        }
    }
}

/** What History shows: all nights, newest first, and by the ID of an episode how intense it was. */
class History(
    val nights: List<HistoryNight> = emptyList(),
    val intensities: Map<Int, SnoreIntensity> = emptyMap()
) {
    /** What can be heard of the episodes, by their IDs. */
    val sounds: Map<Int, EntrySound> = HashMap<Int, EntrySound>().apply { for (night in nights) putAll(night.sounds) }

    /** What the user has written most often, to look for it. */
    val labels: List<String> by lazy { nights.flatMap { night -> night.entries.flatMap(night::notesOf) }.commonLabels() }

    /** Everything that the network has recognized while nobody snored. */
    val words: Set<Heard> by lazy { nights.flatMap { it.entries }.flatMap { (it as? NightEntry.Quiet)?.heard.orEmpty() }.filter { it.word != null }.toSortedSet() }

    /** Newest first. */
    val sessions: List<SnoreSession> = nights.flatMap { it.sessions.asReversed() }

    /** All episodes as they follow each other in the list: newest first. */
    val events: List<SnoreEvent> = nights.flatMap { it.events.asReversed() }

    /**
     * What an export has: the ticked entries and the nights of everything that is ticked. If nothing is being selected,
     * it is every episode and every night. Newest first, as in the list.
     */
    fun toExport(selection: Selection?): HistoryExport {
        val entries = nights.flatMap { night ->
            night.entries.filter { selection?.contains(it) ?: (it is NightEntry.Snoring) }.asReversed().map { entry ->
                val event = (entry as? NightEntry.Snoring)?.event
                // The clock of the phone can be corrected in a night. An episode knows its session nevertheless
                val session = night.sessions.firstOrNull { event?.sessionId != null && it.recorded?.id == event.sessionId } ?: night.sessionAt(entry.startMillis)
                ExportedEntry(entry, session.startMillis, intensities[event?.id]?.grade, if (event != null) sounds[event.id] else (entry as? NightEntry.Quiet)?.sound, night.noteOf(entry))
            }
        }
        val chosen = if (selection == null) nights else nights.filter { night -> night.entries.any(selection::contains) || night.sessions.any(selection::isWhole) }
        return HistoryExport(entries, chosen.mapNotNull { it.summary })
    }

    /**
     * Whether the entries of [night] are shown. At first only those of the newest one are, or all that were found by searching.
     *
     * @param chosen the nights that somebody has opened or closed, by their [keyOf]
     */
    fun isOpen(night: HistoryNight, chosen: Map<String, Boolean>, isSearching: Boolean = false): Boolean =
        chosen[keyOf(night, isSearching)] ?: (isSearching || night.key == nights.firstOrNull()?.key)

    /** Whoever closes what was found doesn't mean the night itself. */
    fun keyOf(night: HistoryNight, isSearching: Boolean): String = if (isSearching) FOUND + night.key else night.key

    companion object {
        const val FOUND = "found_"

        fun of(events: List<SnoreEvent>, recorded: List<MonitoringSession>, recordings: List<SessionRecording> = emptyList(), notes: List<Note> = emptyList()): History {
            val sessions = allSessions(events, recorded)
            val nights = NightStats.groupIntoNights(sessions, { it.recorded?.startTime ?: it.startMillis }, { it.recorded?.endTime ?: it.endMillis })
                .map { HistoryNight.of(it, recordings, notes) }
                // Who stops within a second leaves nothing to show
                .filter { it.entries.isNotEmpty() }.asReversed()
            return History(nights, IntensityGrader.grade(sessions))
        }
    }
}

/**
 * Whether anything was measured. All of that counts in the statistics, with snoring or without, and is
 * in History. Only who stops at once leaves nothing behind. A night in which the microphone gave no
 * sound counts nowhere, but nobody should have to wonder where it is.
 */
val MonitoringSession.hasResult: Boolean get() = snoreEventCount > 0 || monitoredMinutes > 0 || endTime - startTime >= SessionGap.SHORTEST_MILLIS

/**
 * All sessions, newest first, including those in which no snoring was found: that is a result too, and
 * the analysis shows why.
 */
fun allSessions(events: List<SnoreEvent>, recorded: List<MonitoringSession>): List<SnoreSession> {
    val withSnoring = groupEventsIntoSessions(events, recorded)
    val known = withSnoring.mapNotNull { it.recorded?.id }.toSet()
    // One of version 1 is nothing without its episodes. It is deleted with the last of them, but a moment later
    val without = recorded.filter { it.id !in known && it.hasResult && !it.isBackfilled }.map { SnoreSession(emptyList(), it) }
    return if (without.isEmpty()) withSnoring else (withSnoring + without).sortedByDescending { it.startMillis }
}

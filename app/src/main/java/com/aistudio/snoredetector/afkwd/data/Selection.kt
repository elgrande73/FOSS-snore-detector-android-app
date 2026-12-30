package com.aistudio.snoredetector.afkwd.data

/**
 * Entries that are ticked in History, see "Selecting and exporting" in CONCEPT.md. Whoever sees all of a session ticks it
 * with everything that belongs to it. Whoever sees only a part of it, ticks only that.
 */
data class Selection(
    /** Episodes, by their IDs. */
    val events: Set<Int> = emptySet(),
    /** Those that disappear completely when they are deleted. */
    val sessions: Set<Long> = emptySet(),
    /** Time without snoring, by its start. */
    val quiet: Set<Long> = emptySet()
) {
    val canExport: Boolean get() = events.isNotEmpty() || quiet.isNotEmpty()
    val canDelete: Boolean get() = canExport || sessions.isNotEmpty()

    fun contains(entry: NightEntry): Boolean = when (entry) {
        is NightEntry.Snoring -> entry.event.id in events
        is NightEntry.Quiet -> entry.startMillis in quiet
        is NightEntry.NotMonitored -> false
    }

    /** Whether all of [session] is ticked. */
    fun isWhole(session: SnoreSession): Boolean = session.recorded?.let { it.id in sessions } == true

    /** Whether everything that [filter] shows of [session] is ticked. */
    fun contains(night: HistoryNight, session: SnoreSession, filter: HistoryFilter = HistoryFilter.ALL): Boolean =
        if (canBeWhole(session, filter)) isWhole(session) else night.shown(session, filter).let { it.isNotEmpty() && it.all(::contains) }

    /** @param running the session that is going on, which has to stay */
    fun contains(night: HistoryNight, running: Long?, filter: HistoryFilter = HistoryFilter.ALL): Boolean =
        night.sessions.filterNot { it.isRunning(running) }.let { it.isNotEmpty() && it.all { session -> contains(night, session, filter) } }

    /** How many entries are ticked. A session counts as one if none of its entries is, for example if there was nothing but a pause. */
    fun count(nights: List<HistoryNight>): Int = nights.sumOf { night ->
        val ticked = night.entries.filter(::contains)
        ticked.size + night.sessions.count { session -> isWhole(session) && ticked.none { night.sessionAt(it.startMillis) === session } }
    }

    fun toggle(night: HistoryNight, entry: NightEntry): Selection =
        if (contains(entry)) minus(listOf(entry), night.sessionAt(entry.startMillis)) else plus(listOf(entry))

    fun toggle(night: HistoryNight, session: SnoreSession, filter: HistoryFilter = HistoryFilter.ALL): Selection {
        val entries = night.shown(session, filter)
        return if (contains(night, session, filter)) minus(entries, session) else plus(entries, session.takeIf { canBeWhole(it, filter) })
    }

    fun toggle(night: HistoryNight, running: Long?, filter: HistoryFilter = HistoryFilter.ALL): Selection {
        val isTicked = contains(night, running, filter)
        return night.sessions.filter { !it.isRunning(running) && contains(night, it, filter) == isTicked }.fold(this) { all, session -> all.toggle(night, session, filter) }
    }

    private fun plus(entries: List<NightEntry>, session: SnoreSession? = null) =
        Selection(events + entries.events(), sessions + setOfNotNull(session?.recorded?.id), quiet + entries.quiet())

    private fun minus(entries: List<NightEntry>, session: SnoreSession) =
        Selection(events - entries.events(), sessions - setOfNotNull(session.recorded?.id), quiet - entries.quiet())

    companion object {
        /** Whatever [filter] shows and can be ticked. */
        fun all(nights: List<HistoryNight>, running: Long?, filter: HistoryFilter = HistoryFilter.ALL): Selection =
            nights.flatMap { night -> night.sessions.filterNot { it.isRunning(running) }.map { night to it } }
                .fold(Selection()) { all, (night, session) -> all.plus(night.shown(session, filter), session.takeIf { canBeWhole(it, filter) }) }

        fun of(entry: NightEntry?): Selection = Selection().plus(listOfNotNull(entry))

        /** Nobody wants to delete what they don't see. */
        private fun canBeWhole(session: SnoreSession, filter: HistoryFilter) = filter == HistoryFilter.ALL && session.recorded != null
        private fun HistoryNight.shown(session: SnoreSession, filter: HistoryFilter) =
            entries.filter { it.canBeSelected && filter.shows(it) && sessionAt(it.startMillis) === session }

        private fun List<NightEntry>.events(): Set<Int> = mapNotNullTo(HashSet()) { (it as? NightEntry.Snoring)?.event?.id }
        private fun List<NightEntry>.quiet(): Set<Long> = mapNotNullTo(HashSet()) { (it as? NightEntry.Quiet)?.startMillis }
    }
}

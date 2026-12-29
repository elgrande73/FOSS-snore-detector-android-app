package com.aistudio.snoredetector.afkwd.data

/**
 * Entries that are ticked in History, see "Selecting and exporting" in CONCEPT.md. A session is ticked with all its
 * entries that are shown. The other way round, a session whose entries are all ticked stays when they are deleted: a
 * night without snoring is a result too.
 */
data class Selection(
    /** Episodes, by their IDs. */
    val events: Set<Int> = emptySet(),
    val sessions: Set<Long> = emptySet(),
    /** Time without snoring that can be heard, by its start. */
    val quiet: Set<Long> = emptySet()
) {
    val canExport: Boolean get() = events.isNotEmpty() || quiet.isNotEmpty()

    /** Time without snoring can't be deleted, because a night has every moment from its start to its end. */
    val canDelete: Boolean get() = events.isNotEmpty() || sessions.isNotEmpty()

    fun contains(entry: NightEntry): Boolean = when (entry) {
        is NightEntry.Snoring -> entry.event.id in events
        is NightEntry.Quiet -> entry.canBeSelected && entry.startMillis in quiet
        is NightEntry.NotMonitored -> false
    }

    fun contains(session: SnoreSession): Boolean {
        val id = session.recorded?.id
        return if (id != null) id in sessions else session.events.all { it.id in events }
    }

    fun contains(night: HistoryNight, running: Long?): Boolean = night.sessions.filterNot { it.isRunning(running) }.let { it.isNotEmpty() && it.all(::contains) }

    /** How many entries are ticked. A session counts as one if none of its entries is, for example a night without snoring that was not recorded. */
    fun count(nights: List<HistoryNight>): Int = nights.sumOf { night ->
        val ticked = night.entries.filter(::contains)
        ticked.size + night.sessions.count { session -> contains(session) && ticked.none { night.sessionAt(it.startMillis) === session } }
    }

    fun toggle(night: HistoryNight, entry: NightEntry): Selection =
        if (contains(entry)) minus(listOf(entry), night.sessionAt(entry.startMillis)) else plus(listOf(entry))

    /** @param filter what is shown. Whatever else a session has is deleted with it, but not exported */
    fun toggle(night: HistoryNight, session: SnoreSession, filter: HistoryFilter = HistoryFilter.ALL): Selection {
        // Without a stored session, its episodes are all there is of it
        val entries = night.entries.filter { it.canBeSelected && (filter.shows(it) || session.recorded == null) && night.sessionAt(it.startMillis) === session }
        return if (contains(session)) minus(entries, session) else plus(entries, session)
    }

    /** @param running the session that is going on, which has to stay */
    fun toggle(night: HistoryNight, running: Long?, filter: HistoryFilter = HistoryFilter.ALL): Selection {
        val isTicked = contains(night, running)
        return night.sessions.filter { !it.isRunning(running) && contains(it) == isTicked }.fold(this) { all, session -> all.toggle(night, session, filter) }
    }

    private fun plus(entries: List<NightEntry>, session: SnoreSession? = null) =
        Selection(events + entries.events(), sessions + setOfNotNull(session?.recorded?.id), quiet + entries.quiet())

    private fun minus(entries: List<NightEntry>, session: SnoreSession) =
        Selection(events - entries.events(), sessions - setOfNotNull(session.recorded?.id), quiet - entries.quiet())

    companion object {
        /** Whatever [filter] shows and can be ticked. */
        fun all(nights: List<HistoryNight>, running: Long?, filter: HistoryFilter = HistoryFilter.ALL): Selection {
            val entries = nights.flatMap { it.entries }.filter { filter.shows(it) && it.canBeSelected }
            // Whoever sees only a part of the nights doesn't want to delete the rest of them
            val sessions = nights.flatMap { it.sessions }.filter { filter == HistoryFilter.ALL || filter == HistoryFilter.QUIET && it.events.isEmpty() }
            return Selection(entries.events(), sessions.mapNotNull { it.recorded?.id }.filter { it != running }.toSet(), entries.quiet())
        }

        fun of(entry: NightEntry?): Selection = Selection().plus(listOfNotNull(entry))

        private fun List<NightEntry>.events(): Set<Int> = mapNotNullTo(HashSet()) { (it as? NightEntry.Snoring)?.event?.id }
        private fun List<NightEntry>.quiet(): Set<Long> = mapNotNullTo(HashSet()) { (it as? NightEntry.Quiet)?.startMillis }
    }
}

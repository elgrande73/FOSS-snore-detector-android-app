package com.aistudio.snoredetector.afkwd.data

/**
 * Entries that are ticked in History. A session is ticked with all its episodes. The other way round,
 * a session whose episodes are all ticked stays: a night without snoring is a result too.
 */
data class Selection(val events: Set<Int> = emptySet(), val sessions: Set<Long> = emptySet()) {
    val isEmpty: Boolean get() = events.isEmpty() && sessions.isEmpty()

    fun contains(session: SnoreSession): Boolean {
        val id = session.recorded?.id
        return if (id != null) id in sessions else session.events.all { it.id in events }
    }

    fun contains(night: HistoryNight, running: Long?): Boolean = night.sessions.filter { it.recorded?.id != running }.let { it.isNotEmpty() && it.all(::contains) }

    fun toggle(event: SnoreEvent): Selection =
        if (event.id in events) Selection(events - event.id, sessions - setOfNotNull(event.sessionId)) else copy(events = events + event.id)

    fun toggle(session: SnoreSession): Selection {
        val ids = session.events.map { it.id }.toSet()
        val id = setOfNotNull(session.recorded?.id)
        return if (contains(session)) Selection(events - ids, sessions - id) else Selection(events + ids, sessions + id)
    }

    /** @param running the session that is going on, which has to stay */
    fun toggle(night: HistoryNight, running: Long?): Selection {
        val isTicked = contains(night, running)
        return night.sessions.filter { it.recorded?.id != running && contains(it) == isTicked }.fold(this) { all, session -> all.toggle(session) }
    }

    companion object {
        /** Whatever [filter] shows and can be deleted. */
        fun all(sessions: List<SnoreSession>, running: Long?, filter: HistoryFilter = HistoryFilter.ALL): Selection {
            val events = sessions.flatMap { it.events }.map { it.id }.toSet()
            val ids = sessions.filter { filter == HistoryFilter.ALL || it.events.isEmpty() }.mapNotNull { it.recorded?.id }.filter { it != running }.toSet()
            return when (filter) {
                HistoryFilter.ALL -> Selection(events, ids)
                HistoryFilter.SNORING -> Selection(events)
                HistoryFilter.QUIET -> Selection(sessions = ids)
            }
        }
    }
}

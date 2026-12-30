package com.aistudio.snoredetector.afkwd.ui

import com.aistudio.snoredetector.afkwd.data.EntryFilter
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreSession

/** What the list in History shows, from top to bottom. */
sealed interface HistoryRow {
    /** Different for every row of the list. */
    val key: String

    /** The episode in this row, if it is one. */
    val event: SnoreEvent? get() = null

    data class Night(val night: HistoryNight, val isOpen: Boolean) : HistoryRow {
        override val key get() = "night_${night.key}"
    }

    /** Only while entries are being selected: after a break in the night, every session can be ticked by itself. */
    data class Session(val night: HistoryNight, val session: SnoreSession) : HistoryRow {
        override val key get() = "whole_${session.key}"
    }

    data class Entry(val night: HistoryNight, val entry: NightEntry, override val key: String) : HistoryRow {
        override val event get() = (entry as? NightEntry.Snoring)?.event
    }
}

/** The newest comes first, also within a night. See "The newest first" in CONCEPT.md. */
fun historyRows(history: History, filter: EntryFilter, chosen: Map<String, Boolean>, isSelecting: Boolean = false): List<HistoryRow> = buildList {
    for (night in history.nights) {
        val shown = night.entries.withIndex().filter { (_, entry) -> filter.shows(night, entry) }.asReversed()
        if (shown.isEmpty()) continue
        val isOpen = history.isOpen(night, chosen, filter.isSearching)
        add(HistoryRow.Night(night, isOpen))
        if (!isOpen) continue
        var last: SnoreSession? = null
        for ((index, entry) in shown) {
            val session = night.sessionAt(entry.startMillis)
            if (isSelecting && night.sessions.size > 1 && session !== last) add(HistoryRow.Session(night, session))
            last = session
            add(HistoryRow.Entry(night, entry, if (entry is NightEntry.Snoring) "event_${entry.event.id}" else "${night.key}_$index"))
        }
    }
}

/** Where [night] is in the list, or its start if it is not shown. */
fun List<HistoryRow>.indexOfNight(night: HistoryNight?): Int = indexOfFirst { it is HistoryRow.Night && it.night === night }.coerceAtLeast(0)

/** The night of the row at [index]. */
fun List<HistoryRow>.nightAt(index: Int): HistoryNight? = take(index + 1).filterIsInstance<HistoryRow.Night>().lastOrNull()?.night

/** Where the episode is in the list, or null if it is not shown. */
fun List<HistoryRow>.indexOfEvent(id: Int): Int? = indexOfFirst { it.event?.id == id }.takeIf { it >= 0 }

/** The first episode at or below [index], also in a night whose entries are hidden. */
fun List<HistoryRow>.eventFrom(index: Int): SnoreEvent? = drop(index).firstNotNullOfOrNull { row ->
    if (row is HistoryRow.Night) row.night.events.lastOrNull().takeUnless { row.isOpen } else row.event
}

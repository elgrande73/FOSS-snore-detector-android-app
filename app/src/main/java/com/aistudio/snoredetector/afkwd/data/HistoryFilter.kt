package com.aistudio.snoredetector.afkwd.data

/** Which entries History shows. */
enum class HistoryFilter {
    ALL, SNORING, QUIET;

    fun shows(entry: NightEntry): Boolean = when (this) {
        ALL -> true
        SNORING -> entry is NightEntry.Snoring
        QUIET -> entry is NightEntry.Quiet
    }
}

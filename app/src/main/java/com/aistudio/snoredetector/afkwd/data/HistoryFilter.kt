package com.aistudio.snoredetector.afkwd.data

/** How History shows its nights. */
enum class HistoryView {
    CHART,

    /** Every section of a night is a row. Easier with a screen reader or a keyboard, and for selecting several. */
    LIST;

    companion object {
        /** For the settings. */
        const val KEY = "historyView"
    }
}

/** Which entries the list shows. */
enum class HistoryFilter {
    ALL, SNORING, QUIET;

    fun shows(entry: NightEntry): Boolean = when (this) {
        ALL -> true
        SNORING -> entry is NightEntry.Snoring
        QUIET -> entry is NightEntry.Quiet
    }
}

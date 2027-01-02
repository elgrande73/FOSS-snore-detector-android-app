package com.aistudio.snoredetector.afkwd.data

import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * A place with more to show than most people need. What somebody has opened or closed stays like that, also after a
 * restart. See "What is shown first" in CONCEPT.md.
 */
enum class Details(val key: String) {
    /** Below a night, on the dashboard as well as in History. */
    NIGHT("opensNight"),
    MONITORING("opensMonitoring"),
    FINE_TUNING("opensFineTuning");

    /** Nothing is stored for whoever had the app before there was this choice. They had everything in sight, so it is open. */
    fun isOpen(prefs: SharedPreferences): Boolean = prefs.getBoolean(key, true)

    fun remember(prefs: SharedPreferences, isOpen: Boolean) = prefs.edit { putBoolean(key, isOpen) }
}

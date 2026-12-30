package com.aistudio.snoredetector.afkwd.data

import android.content.SharedPreferences
import androidx.core.content.edit

/** The note on the dashboard after the update from version 1. It stays until it is closed, and never comes back. */
object UpdateNote {
    private const val KEY = "showsUpdateNote"

    /** At every start of an app that has been used before. Only version 1 did not store how long recordings are kept. */
    fun prepare(prefs: SharedPreferences) {
        if (!prefs.contains(ClipStorage.KEY) && !prefs.contains(KEY)) prefs.edit { putBoolean(KEY, true) }
    }

    fun isDue(prefs: SharedPreferences): Boolean = prefs.getBoolean(KEY, false)

    fun close(prefs: SharedPreferences) = prefs.edit { putBoolean(KEY, false) }
}

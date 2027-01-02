package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** What a new installation begins with. */
object FirstStart {
    /**
     * At every start, before anything else is stored: later, nobody can tell a new installation from an update. Whole
     * nights take a lot of space, so they are only kept for a week. Whoever already has the app keeps what they have, and
     * [UpdateNote] tells them so if it was version 1.
     */
    fun prepare(context: Context, prefs: SharedPreferences) {
        if (prefs.all.isNotEmpty() || context.getDatabasePath(AppDatabase.DATABASE_NAME).exists()) return UpdateNote.prepare(prefs)
        RecordingMode.DEFAULT.saveTo(prefs)
        prefs.edit {
            putString(ClipStorage.KEY, KeepRecordings.WEEK.name)
            for (details in Details.entries) putBoolean(details.key, false)
        }
    }
}

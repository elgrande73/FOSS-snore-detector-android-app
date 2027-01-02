package com.aistudio.snoredetector.afkwd.data

import android.content.Intent
import android.content.SharedPreferences
import androidx.core.content.edit

/** What is recorded while monitoring, from the least to the most. Only one at a time. */
enum class RecordingMode {
    OFF,

    /** Every episode from its first snore to its last one. */
    EPISODES,

    /** All sound of a night. The entries of its episodes are played from it. */
    NIGHTS;

    fun saveTo(prefs: SharedPreferences) = prefs.edit {
        putString(KEY, name)
        OLDER.forEach(::remove)
    }

    fun putInto(intent: Intent): Intent = intent.putExtra(KEY, name)

    companion object {
        const val KEY = "recordingMode"

        /** What a new installation starts with, see "What can be heard" in CONCEPT.md. */
        val DEFAULT = NIGHTS

        /** Two switches up to beta 12 of version 2.0. Backups can still have them. */
        const val OLDER_EPISODES = "saveAudioClips"
        const val OLDER_NIGHTS = "recordFullSession"
        private val OLDER = listOf(OLDER_EPISODES, OLDER_NIGHTS)

        fun load(prefs: SharedPreferences): RecordingMode = of(prefs.getString(KEY, null)) ?: when {
            prefs.getBoolean(OLDER_NIGHTS, false) -> NIGHTS
            // What it was for everybody who has never chosen until then
            prefs.getBoolean(OLDER_EPISODES, true) -> EPISODES
            else -> OFF
        }

        fun readFrom(intent: Intent): RecordingMode = of(intent.getStringExtra(KEY)) ?: EPISODES

        private fun of(name: String?) = entries.firstOrNull { it.name == name }
    }
}

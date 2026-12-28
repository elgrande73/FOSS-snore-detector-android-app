package com.aistudio.snoredetector.afkwd.data

import android.content.Intent
import android.content.SharedPreferences
import androidx.core.content.edit
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor

/** What is recorded while monitoring, from the least to the most. Only one at a time. */
enum class RecordingMode {
    OFF,

    /** The strongest seconds of each episode, see [RecordingSettings.strongestSeconds]. */
    STRONGEST,

    /** Every episode from its first snore to its last one. */
    EPISODES,

    /** All sound of a night. The entries of its episodes are played from it. */
    NIGHTS
}

data class RecordingSettings(val mode: RecordingMode = RecordingMode.EPISODES, val strongestSeconds: Int = 15) {
    /** See [SnoreMonitor.recordedSeconds]. */
    val secondsPerEpisode: Int
        get() = when (mode) {
            RecordingMode.STRONGEST -> strongestSeconds
            RecordingMode.EPISODES -> SnoreMonitor.WHOLE_EPISODE
            RecordingMode.OFF, RecordingMode.NIGHTS -> 0
        }

    fun saveTo(prefs: SharedPreferences) = prefs.edit {
        putString(MODE, mode.name)
        putInt(SECONDS, strongestSeconds)
        OLDER.forEach(::remove)
    }

    fun putInto(intent: Intent): Intent = intent.putExtra(MODE, mode.name).putExtra(SECONDS, strongestSeconds)

    companion object {
        const val MODE = "recordingMode"
        const val SECONDS = "strongestSeconds"
        val SECONDS_RANGE = 5..60
        const val SECONDS_STEP = 5

        /** Two switches up to beta 12 of version 2.0. Backups can still have them. */
        const val OLDER_EPISODES = "saveAudioClips"
        const val OLDER_NIGHTS = "recordFullSession"
        private val OLDER = listOf(OLDER_EPISODES, OLDER_NIGHTS)

        fun load(prefs: SharedPreferences) = RecordingSettings(
            mode = modeOf(prefs.getString(MODE, null)) ?: when {
                prefs.getBoolean(OLDER_NIGHTS, false) -> RecordingMode.NIGHTS
                prefs.getBoolean(OLDER_EPISODES, true) -> RecordingMode.EPISODES
                else -> RecordingMode.OFF
            },
            strongestSeconds = prefs.getInt(SECONDS, RecordingSettings().strongestSeconds).coerceIn(SECONDS_RANGE)
        )

        fun readFrom(intent: Intent) = RecordingSettings().let {
            RecordingSettings(modeOf(intent.getStringExtra(MODE)) ?: it.mode, intent.getIntExtra(SECONDS, it.strongestSeconds).coerceIn(SECONDS_RANGE))
        }

        private fun modeOf(name: String?) = RecordingMode.entries.firstOrNull { it.name == name }
    }
}

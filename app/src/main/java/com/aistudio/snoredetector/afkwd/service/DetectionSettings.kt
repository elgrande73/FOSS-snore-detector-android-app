package com.aistudio.snoredetector.afkwd.service

import android.content.Intent
import android.content.SharedPreferences
import androidx.annotation.StringRes
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.SoundSplitter
import kotlin.math.abs

/**
 * Stores the settings in use: the three detection criteria, who judges them, and what ends an episode. The same values apply to every
 * night, see "One set of settings" in CONCEPT.md, and to every microphone, because the criteria compare sounds with
 * the room and with each other.
 */
object DetectionSettings {
    const val MIN_LOUDNESS = "minLoudness"
    const val MIN_LIKENESS = "minLikeness"
    const val MIN_SERIES = "minSeries"
    const val MAX_BREAK = "maxBreak"
    const val LISTENER = "listener"

    val LOUDNESS_RANGE = SoundSplitter.START_DB..24f
    val LIKENESS_RANGE = 20f..90f
    val SERIES_RANGE = 1..6

    /** For [DetectionConfig.maxBreak]. Below ten seconds, two slow breaths would be two episodes. */
    val BREAKS = listOf(10, 20, 30, 60)

    val DEFAULTS = DetectionConfig()

    fun load(prefs: SharedPreferences) = DetectionConfig(
        minLoudness = prefs.getFloat(MIN_LOUDNESS, DEFAULTS.minLoudness).coerceIn(LOUDNESS_RANGE),
        minLikeness = prefs.getFloat(MIN_LIKENESS, DEFAULTS.minLikeness).coerceIn(LIKENESS_RANGE),
        minSeries = prefs.getInt(MIN_SERIES, DEFAULTS.minSeries).coerceIn(SERIES_RANGE),
        maxBreak = prefs.getInt(MAX_BREAK, DEFAULTS.maxBreak).let { saved -> BREAKS.minBy { abs(it - saved) } },
        listener = listener(prefs.getString(LISTENER, null))
    )

    fun save(prefs: SharedPreferences, config: DetectionConfig) = prefs.edit()
        .putFloat(MIN_LOUDNESS, config.minLoudness)
        .putFloat(MIN_LIKENESS, config.minLikeness)
        .putInt(MIN_SERIES, config.minSeries)
        .putInt(MAX_BREAK, config.maxBreak)
        .putString(LISTENER, config.listener.name)
        .apply()

    fun putInto(intent: Intent, config: DetectionConfig): Intent = intent
        .putExtra(MIN_LOUDNESS, config.minLoudness)
        .putExtra(MIN_LIKENESS, config.minLikeness)
        .putExtra(MIN_SERIES, config.minSeries)
        .putExtra(MAX_BREAK, config.maxBreak)
        .putExtra(LISTENER, config.listener.name)

    fun readFrom(intent: Intent) = DetectionConfig(
        minLoudness = intent.getFloatExtra(MIN_LOUDNESS, DEFAULTS.minLoudness),
        minLikeness = intent.getFloatExtra(MIN_LIKENESS, DEFAULTS.minLikeness),
        minSeries = intent.getIntExtra(MIN_SERIES, DEFAULTS.minSeries),
        maxBreak = intent.getIntExtra(MAX_BREAK, DEFAULTS.maxBreak),
        listener = listener(intent.getStringExtra(LISTENER))
    )

    private fun listener(name: String?) = Listener.entries.firstOrNull { it.name == name } ?: DEFAULTS.listener

    /** Removes settings that have no counterpart any more, such as the thresholds of the filters used up to 1.1.1. */
    fun removeOutdated(prefs: SharedPreferences) {
        val outdated = prefs.all.keys.filter { it.removePrefix("bluetooth_") in OUTDATED }
        if (outdated.isNotEmpty()) prefs.edit().apply { outdated.forEach(::remove) }.apply()
    }

    private val OUTDATED = setOf(
        "useRms", "rmsDbThreshold", "useZcr", "zcrThreshold", "useBandEnergy", "bandEnergyThreshold",
        "useLowFreqRatio", "lowFreqRatioThreshold", "minDurationSeconds", "minRepeats", "saveNearMisses"
    )
}

/**
 * Ready-made settings, from finding as much as possible to counting only what is loud and clear. They
 * are far enough apart to be worth a choice: in the recordings described in ARCHITECTURE.md, the
 * sensitive one finds a third more snores in a real night than the balanced one, and lets twice as many
 * other sounds through. With the last one it is half the snores, and a sixth of the other sounds.
 */
enum class DetectionPreset(
    @param:StringRes val label: Int,
    @param:StringRes val description: Int,
    private val minLoudness: Float,
    private val minLikeness: Float,
    private val minSeries: Int
) {
    SENSITIVE(R.string.sensitive, R.string.sensitive_text, 6f, 35f, 3),
    BALANCED(R.string.balanced, R.string.balanced_text, DetectionSettings.DEFAULTS.minLoudness, DetectionSettings.DEFAULTS.minLikeness, DetectionSettings.DEFAULTS.minSeries),
    LOUD_ONLY(R.string.loud_only, R.string.loud_only_text, 12f, 60f, 4);

    /** Who listens and when an episode is over are other matters, and stay as they are. */
    fun applyTo(config: DetectionConfig) =
        config.copy(minLoudness = minLoudness, minLikeness = minLikeness, minSeries = minSeries)

    companion object {
        /** The preset that [config] corresponds to, or null for own values. */
        fun of(config: DetectionConfig): DetectionPreset? = entries.firstOrNull { it.applyTo(config) == config }
    }
}

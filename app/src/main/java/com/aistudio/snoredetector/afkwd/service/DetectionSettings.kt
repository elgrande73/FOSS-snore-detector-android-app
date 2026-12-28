package com.aistudio.snoredetector.afkwd.service

import android.content.Intent
import android.content.SharedPreferences
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.SoundSplitter

/**
 * Stores the three detection criteria and hands them to the monitoring service. The same values
 * apply to every microphone, because the criteria compare sounds with the room and with each other.
 */
object DetectionSettings {
    const val MIN_LOUDNESS = "minLoudness"
    const val MIN_LIKENESS = "minLikeness"
    const val MIN_REPEATS = "minRepeats"
    const val IGNORE_MEDIA = "ignoreDuringMediaPlayback"

    val LOUDNESS_RANGE = SoundSplitter.START_DB..24f
    val LIKENESS_RANGE = 20f..90f
    val REPEATS_RANGE = 0..8

    val DEFAULTS = DetectionConfig()

    fun load(prefs: SharedPreferences) = DetectionConfig(
        minLoudness = prefs.getFloat(MIN_LOUDNESS, DEFAULTS.minLoudness).coerceIn(LOUDNESS_RANGE),
        minLikeness = prefs.getFloat(MIN_LIKENESS, DEFAULTS.minLikeness).coerceIn(LIKENESS_RANGE),
        minRepeats = prefs.getInt(MIN_REPEATS, DEFAULTS.minRepeats).coerceIn(REPEATS_RANGE),
        ignoreDuringMediaPlayback = prefs.getBoolean(IGNORE_MEDIA, DEFAULTS.ignoreDuringMediaPlayback)
    )

    fun save(prefs: SharedPreferences, config: DetectionConfig) = prefs.edit()
        .putFloat(MIN_LOUDNESS, config.minLoudness)
        .putFloat(MIN_LIKENESS, config.minLikeness)
        .putInt(MIN_REPEATS, config.minRepeats)
        .putBoolean(IGNORE_MEDIA, config.ignoreDuringMediaPlayback)
        .apply()

    fun putInto(intent: Intent, config: DetectionConfig): Intent = intent
        .putExtra(MIN_LOUDNESS, config.minLoudness)
        .putExtra(MIN_LIKENESS, config.minLikeness)
        .putExtra(MIN_REPEATS, config.minRepeats)
        .putExtra(IGNORE_MEDIA, config.ignoreDuringMediaPlayback)

    fun readFrom(intent: Intent) = DetectionConfig(
        minLoudness = intent.getFloatExtra(MIN_LOUDNESS, DEFAULTS.minLoudness),
        minLikeness = intent.getFloatExtra(MIN_LIKENESS, DEFAULTS.minLikeness),
        minRepeats = intent.getIntExtra(MIN_REPEATS, DEFAULTS.minRepeats),
        ignoreDuringMediaPlayback = intent.getBooleanExtra(IGNORE_MEDIA, DEFAULTS.ignoreDuringMediaPlayback)
    )

    /** Removes the thresholds of the filters used up to 1.1.1, which have no counterpart any more. */
    fun removeOutdated(prefs: SharedPreferences) {
        val outdated = prefs.all.keys.filter { it.removePrefix("bluetooth_") in OUTDATED }
        if (outdated.isNotEmpty()) prefs.edit().apply { outdated.forEach(::remove) }.apply()
    }

    private val OUTDATED = setOf(
        "useRms", "rmsDbThreshold", "useZcr", "zcrThreshold", "useBandEnergy", "bandEnergyThreshold",
        "useLowFreqRatio", "lowFreqRatioThreshold", "minDurationSeconds"
    )
}

/**
 * Ready-made settings, from finding as much as possible to counting only what is clear. In the test
 * recordings described in ARCHITECTURE.md, the sensitive one lets three to four times as many other
 * sounds through as the balanced one, and the strict one about a fifth of what the balanced one does.
 */
enum class DetectionPreset(
    val label: String,
    val description: String,
    private val minLoudness: Float,
    private val minLikeness: Float,
    private val minRepeats: Int
) {
    SENSITIVE("Sensitive", "Finds more faint and irregular snores, but also counts more sounds that aren't snores.", 6f, 45f, 3),
    BALANCED("Balanced", "Fits most bedrooms.", DetectionSettings.DEFAULTS.minLoudness, DetectionSettings.DEFAULTS.minLikeness, DetectionSettings.DEFAULTS.minRepeats),
    STRICT("Strict", "Only counts clear and regular snoring, and misses more of the rest.", 8f, 70f, 5);

    fun applyTo(config: DetectionConfig) =
        config.copy(minLoudness = minLoudness, minLikeness = minLikeness, minRepeats = minRepeats)

    companion object {
        /** The preset that [config] corresponds to, or null for own values. */
        fun of(config: DetectionConfig): DetectionPreset? = entries.firstOrNull { it.applyTo(config) == config }
    }
}

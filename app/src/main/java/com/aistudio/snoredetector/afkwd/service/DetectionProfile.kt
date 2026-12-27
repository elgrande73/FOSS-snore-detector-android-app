package com.aistudio.snoredetector.afkwd.service

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioDeviceInfo
import com.aistudio.snoredetector.afkwd.audio.AudioInputManager
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig

/**
 * One set of detection settings per kind of microphone. Bluetooth microphones are tuned for speech
 * and lose much of the deep sound of a snore, so values that fit one kind don't fit the other.
 *
 * "Pause during media playback" is not part of a set: it is about the player, not the microphone.
 */
enum class DetectionProfile(private val prefix: String, val defaults: DetectionConfig) {
    /** The phone's own, USB and wired microphones. Its keys predate the Bluetooth set. */
    STANDARD("", DetectionConfig()),
    BLUETOOTH("bluetooth_", DetectionConfig(lowFreqRatioThreshold = BLUETOOTH_LOW_FREQ_RATIO));

    /** The name under which [setting] is stored for this kind of microphone. */
    fun key(setting: String) = prefix + setting

    /**
     * Until the Bluetooth set is saved for the first time, it follows the standard one except for
     * the low-frequency ratio, so that values chosen before there were two sets aren't lost.
     */
    fun load(prefs: SharedPreferences): DetectionConfig {
        val base = if (this == STANDARD) defaults else STANDARD.load(prefs).let {
            it.copy(lowFreqRatioThreshold = minOf(it.lowFreqRatioThreshold, defaults.lowFreqRatioThreshold))
        }
        return DetectionConfig(
            useRms = true, // Amplitude dB criterion is mandatory and always enabled
            useZcr = prefs.getBoolean(key("useZcr"), base.useZcr),
            useBandEnergy = prefs.getBoolean(key("useBandEnergy"), base.useBandEnergy),
            useLowFreqRatio = prefs.getBoolean(key("useLowFreqRatio"), base.useLowFreqRatio),
            rmsDbThreshold = prefs.getFloat(key("rmsDbThreshold"), base.rmsDbThreshold),
            zcrThreshold = prefs.getFloat(key("zcrThreshold"), base.zcrThreshold),
            bandEnergyThreshold = prefs.getFloat(key("bandEnergyThreshold"), base.bandEnergyThreshold),
            lowFreqRatioThreshold = prefs.getFloat(key("lowFreqRatioThreshold"), base.lowFreqRatioThreshold),
            minDurationSeconds = prefs.getFloat(key("minDurationSeconds"), base.minDurationSeconds),
            ignoreDuringMediaPlayback = prefs.getBoolean("ignoreDuringMediaPlayback", true)
        )
    }

    /** Stores the whole set. From then on it no longer follows the standard one. */
    fun save(prefs: SharedPreferences, config: DetectionConfig) {
        prefs.edit()
            .putBoolean(key("useZcr"), config.useZcr)
            .putBoolean(key("useBandEnergy"), config.useBandEnergy)
            .putBoolean(key("useLowFreqRatio"), config.useLowFreqRatio)
            .putFloat(key("rmsDbThreshold"), config.rmsDbThreshold)
            .putFloat(key("zcrThreshold"), config.zcrThreshold)
            .putFloat(key("bandEnergyThreshold"), config.bandEnergyThreshold)
            .putFloat(key("lowFreqRatioThreshold"), config.lowFreqRatioThreshold)
            .putFloat(key("minDurationSeconds"), config.minDurationSeconds)
            .apply()
    }

    fun putInto(intent: Intent, config: DetectionConfig) {
        intent.putExtra(key("useZcr"), config.useZcr)
            .putExtra(key("useBandEnergy"), config.useBandEnergy)
            .putExtra(key("useLowFreqRatio"), config.useLowFreqRatio)
            .putExtra(key("rmsDbThreshold"), config.rmsDbThreshold)
            .putExtra(key("zcrThreshold"), config.zcrThreshold)
            .putExtra(key("bandEnergyThreshold"), config.bandEnergyThreshold)
            .putExtra(key("lowFreqRatioThreshold"), config.lowFreqRatioThreshold)
            .putExtra(key("minDurationSeconds"), config.minDurationSeconds)
    }

    fun readFrom(intent: Intent) = DetectionConfig(
        useRms = true,
        useZcr = intent.getBooleanExtra(key("useZcr"), defaults.useZcr),
        useBandEnergy = intent.getBooleanExtra(key("useBandEnergy"), defaults.useBandEnergy),
        useLowFreqRatio = intent.getBooleanExtra(key("useLowFreqRatio"), defaults.useLowFreqRatio),
        rmsDbThreshold = intent.getFloatExtra(key("rmsDbThreshold"), defaults.rmsDbThreshold),
        zcrThreshold = intent.getFloatExtra(key("zcrThreshold"), defaults.zcrThreshold),
        bandEnergyThreshold = intent.getFloatExtra(key("bandEnergyThreshold"), defaults.bandEnergyThreshold),
        lowFreqRatioThreshold = intent.getFloatExtra(key("lowFreqRatioThreshold"), defaults.lowFreqRatioThreshold),
        minDurationSeconds = intent.getFloatExtra(key("minDurationSeconds"), defaults.minDurationSeconds),
        ignoreDuringMediaPlayback = intent.getBooleanExtra("ignoreDuringMediaPlayback", true)
    )

    companion object {
        val BOOLEAN_SETTINGS = listOf("useZcr", "useBandEnergy", "useLowFreqRatio")
        val FLOAT_SETTINGS = listOf(
            "rmsDbThreshold", "zcrThreshold", "bandEnergyThreshold", "lowFreqRatioThreshold", "minDurationSeconds"
        )

        fun of(device: AudioDeviceInfo?): DetectionProfile =
            if (device != null && AudioInputManager.isBluetoothType(device.type)) BLUETOOTH else STANDARD

        /** The set for the microphone that would record now: a missing headset is replaced by the phone's. */
        fun forInput(context: Context, inputId: Int, inputName: String): DetectionProfile =
            of(AudioInputManager.findMatchingDeviceInfo(context, inputId, inputName))
    }
}

/**
 * Speech microphones cut most sound below 300 to 500 Hz. Simulated throaty snores reached 34-54% on
 * them instead of 67%, and brighter ones 10-25% instead of 34%.
 */
private const val BLUETOOTH_LOW_FREQ_RATIO = 0.20f

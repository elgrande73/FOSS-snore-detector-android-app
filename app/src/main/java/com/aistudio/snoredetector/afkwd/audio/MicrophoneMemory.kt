package com.aistudio.snoredetector.afkwd.audio

import android.content.Context
import android.media.AudioDeviceInfo
import com.aistudio.snoredetector.afkwd.dsp.MicrophoneHiss

/**
 * Remembers what was found out about each microphone. Kept apart from the settings, so that a backup
 * doesn't carry it to another phone.
 */
object MicrophoneMemory {
    private const val PREFS_NAME = "microphones"

    /** The level of the hiss found earlier, or null. */
    fun load(context: Context, device: AudioDeviceInfo?): Float? {
        val prefs = prefs(context)
        val key = key(device)
        return if (prefs.contains(key)) prefs.getFloat(key, 0f) else null
    }

    fun save(context: Context, device: AudioDeviceInfo?, hiss: MicrophoneHiss) {
        val level = hiss.level ?: return
        prefs(context).edit().putFloat(key(device), level).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun key(device: AudioDeviceInfo?) =
        "hiss_${device?.type ?: AudioDeviceInfo.TYPE_BUILTIN_MIC}_${device?.productName ?: ""}"
}

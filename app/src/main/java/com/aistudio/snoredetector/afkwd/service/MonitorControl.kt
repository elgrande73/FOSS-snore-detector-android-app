package com.aistudio.snoredetector.afkwd.service

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.AudioInputDevice
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.RecordingMode

/**
 * Starts and stops the monitor from the user's saved settings, so the in-app button and
 * [MonitorControlActivity] always launch the same session configuration.
 */
object MonitorControl {
    const val PREFS_NAME = "snore_detector_preferences"
    const val PREF_AUTOMATION_ENABLED = "automationControlEnabled"

    /** Whether to pause while this phone plays media, for the saved settings as well as for the service. */
    const val PAUSE_FOR_MEDIA = "ignoreDuringMediaPlayback"

    const val ACTION_START_MONITORING = "com.aistudio.snoredetector.afkwd.action.START_MONITORING"
    const val ACTION_STOP_MONITORING = "com.aistudio.snoredetector.afkwd.action.STOP_MONITORING"

    /** What an automation request should do. */
    enum class Decision {
        START,
        STOP,
        REJECT_DISABLED,
        REJECT_NO_MICROPHONE_PERMISSION,
        IGNORE
    }

    /**
     * Decides how to answer an automation request. Nothing happens unless the user opted in, and
     * starting twice is a no-op because monitoring is already doing what was asked.
     */
    fun decide(
        action: String?,
        automationEnabled: Boolean,
        hasMicrophonePermission: Boolean,
        isRunning: Boolean
    ): Decision = when {
        action != ACTION_START_MONITORING && action != ACTION_STOP_MONITORING -> Decision.IGNORE
        !automationEnabled -> Decision.REJECT_DISABLED
        action == ACTION_STOP_MONITORING -> Decision.STOP
        isRunning -> Decision.IGNORE
        !hasMicrophonePermission -> Decision.REJECT_NO_MICROPHONE_PERMISSION
        else -> Decision.START
    }

    fun isAutomationEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(PREF_AUTOMATION_ENABLED, false)

    fun pausesForMedia(prefs: SharedPreferences): Boolean = prefs.getBoolean(PAUSE_FOR_MEDIA, true)

    /** Builds the service start intent from saved settings only. */
    fun buildStartIntent(context: Context): Intent {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return Intent(context, SnoreDetectionService::class.java).apply {
            RecordingMode.load(prefs).putInto(this)
            putExtra("notifyOnSnore", prefs.getBoolean("notifyOnSnore", false))
            putExtra("audioInputId", prefs.getInt("selectedAudioInputId", -1))
            putExtra(
                "audioInputName",
                prefs.getString("selectedAudioInputName", AudioInputDevice.PHONE_MIC.name) ?: AudioInputDevice.PHONE_MIC.name
            )
            putExtra(PAUSE_FOR_MEDIA, pausesForMedia(prefs))
            DetectionSettings.putInto(this, DetectionSettings.load(prefs))
        }
    }

    /**
     * Starts or reconfigures the monitor. Must be called while the app is in the foreground: from
     * the background Android refuses the start on API 31+ and withholds the microphone on API 30+.
     */
    /** @return false, with a message, if a backup is being restored */
    fun startMonitoring(context: Context): Boolean {
        if (BackupManager.isRestoring.value) {
            Toast.makeText(context.applicationContext, R.string.start_after_restore, Toast.LENGTH_LONG).show()
            return false
        }
        ContextCompat.startForegroundService(context, buildStartIntent(context))
        return true
    }

    fun stopMonitoring(context: Context) {
        context.stopService(Intent(context, SnoreDetectionService::class.java))
    }
}

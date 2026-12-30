package com.aistudio.snoredetector.afkwd.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaRecorder
import android.os.Build
import androidx.annotation.RequiresApi
import com.aistudio.snoredetector.afkwd.data.Gap

/**
 * Knows when the app has to stop listening, see CONCEPT.md: during a call, and while media plays if the
 * user wants that. It asks Android whenever somebody asks it, and needs no permission.
 */
class PauseDetector(context: Context) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** Why the app must not listen at the moment, or null if it may. */
    fun reason(pausesForMedia: Boolean): Gap? = when {
        isInCall() -> Gap.CALL
        pausesForMedia && isMediaPlaying() -> Gap.MEDIA
        else -> null
    }

    private fun isInCall(): Boolean = when (audio.mode) {
        AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL -> true
        AudioManager.MODE_IN_COMMUNICATION -> isTalking()
        else -> false
    }

    /**
     * Whether another app really has a call. Some never tell Android that theirs is over, and before
     * Android 12 it does not notice that. A night must not get lost because of it.
     */
    private fun isTalking(): Boolean =
        audio.activeRecordingConfigurations.any { it.clientAudioSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION } ||
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_VOICE_COMMUNICATION }

    /** Music, a podcast, a video or a game that the microphone would hear. Alarms and notifications are none. */
    private fun isMediaPlaying(): Boolean {
        // Players that are paused stay in the list below
        if (!audio.isMusicActive) return false
        // Before Android 8, nobody tells what it is
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val players = audio.activePlaybackConfigurations
        return players.isEmpty() || players.any { it.audioAttributes.usage in MEDIA && !isOnlyInTheEar(it) }
    }

    /**
     * Whether it plays on headphones, where the microphone can't pick it up. Classic Bluetooth is left
     * out, because Android doesn't say whether that is a headset or a loudspeaker.
     */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun isOnlyInTheEar(player: AudioPlaybackConfiguration): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && player.audioDeviceInfo?.type in HEADPHONES

    private companion object {
        val MEDIA = setOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)
        val HEADPHONES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID
        )
    }
}

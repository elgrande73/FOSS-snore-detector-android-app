package com.aistudio.snoredetector.afkwd.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.ContextCompat

/**
 * Plays one recorded clip at a time. Holds the audio focus while playing, so a call or another
 * player stops it, and stops when headphones are unplugged instead of switching to the speaker.
 */
class ClipPlayer(
    private val context: Context,
    /** Something other than the user stopped playback. Runs on the main thread. */
    private val onInterrupted: () -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var mediaPlayer: MediaPlayer? = null
    private var holdsFocus = false
    private val handler = Handler(Looper.getMainLooper())

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    // Called on the main thread. Ducking is left to the system.
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onInterrupted()
    }

    private val focusRequest: AudioFocusRequest? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
    } else null

    private val unplugReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) onInterrupted()
        }
    }

    /**
     * Starts [path], replacing the current clip.
     *
     * @param fromMillis where to start, for a part of a long recording
     * @param lengthMillis how much of it to play, or null for everything
     * @return false if another app, such as a phone call, does not release the audio
     * @throws Exception if the file can't be played
     */
    fun play(path: String, fromMillis: Int = 0, lengthMillis: Long? = null, onFinished: () -> Unit): Boolean {
        releasePlayer()
        if (!holdsFocus) {
            if (requestFocus() != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
            holdsFocus = true
            ContextCompat.registerReceiver(
                context,
                unplugReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
        val player = MediaPlayer()
        mediaPlayer = player
        try {
            player.setAudioAttributes(attributes)
            player.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK) // autoplay goes on with the screen off
            player.setDataSource(path)
            player.prepare()
            player.setOnCompletionListener { onFinished() }
            if (fromMillis > 0) player.seekTo(fromMillis)
            player.start()
            if (lengthMillis != null) handler.postDelayed(onFinished, lengthMillis)
        } catch (e: Exception) {
            stop()
            throw e
        }
        return true
    }

    fun stop() {
        releasePlayer()
        if (holdsFocus) {
            holdsFocus = false
            abandonFocus()
            context.unregisterReceiver(unplugReceiver)
        }
    }

    private fun requestFocus(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
            audioManager.requestAudioFocus(focusRequest)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
            audioManager.abandonAudioFocusRequest(focusRequest)
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusListener)
        }
    }

    private fun releasePlayer() {
        handler.removeCallbacksAndMessages(null)
        mediaPlayer?.release()
        mediaPlayer = null
    }
}

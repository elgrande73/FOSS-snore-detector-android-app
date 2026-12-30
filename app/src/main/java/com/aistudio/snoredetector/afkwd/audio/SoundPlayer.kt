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
import android.util.Log
import androidx.core.content.ContextCompat
import com.aistudio.snoredetector.afkwd.data.SoundPart
import java.io.File
import java.io.IOException

/**
 * Plays what was recorded of a night, one part after the other, and knows which moment of the night
 * can be heard. Holds the audio focus while playing, so a call or another player stops it, and stops
 * when headphones are unplugged instead of switching to the speaker. For the main thread, and only while
 * the app is on the screen: Android mutes or freezes apps in the background.
 */
class SoundPlayer(
    private val context: Context,
    /** Something other than the user stopped playback. */
    private val onInterrupted: () -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var mediaPlayer: MediaPlayer? = null
    private var part: SoundPart? = null

    /** Until the player has arrived there, its own position is an old one. */
    private var seekingTo: Int? = null
    private var holdsFocus = false

    /** For the copy of what is playing that is loud enough. It must not be left over, because recordings can be deleted. */
    private val copies = File(context.cacheDir, "playing").apply { deleteRecursively() }
    private val watch = Handler(Looper.getMainLooper())

    /** The moment of the night that can be heard right now. */
    val positionMillis: Long?
        get() {
            val part = part ?: return null
            val played = seekingTo ?: mediaPlayer?.currentPosition ?: return null
            return (part.fileStartMillis + played).coerceAtMost(part.endMillis)
        }

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    // Ducking is left to the system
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
     * Plays [parts], which are in the order of time, from the moment [fromMillis] or the first one
     * after it that was recorded.
     *
     * @return false if there is nothing left to play, or another app such as a phone call does not release the audio
     * @throws Exception if the first file can't be played
     */
    fun play(parts: List<SoundPart>, fromMillis: Long, onFinished: () -> Unit): Boolean {
        release()
        val first = parts.indexOfFirst { it.endMillis > fromMillis }
        if (first < 0) {
            stop()
            return false
        }
        if (!holdsFocus) {
            if (requestFocus() != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
            holdsFocus = true
            ContextCompat.registerReceiver(
                context, unplugReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
        try {
            open(parts, first, fromMillis, onFinished)
        } catch (e: Exception) {
            stop()
            throw e
        }
        return true
    }

    private fun open(parts: List<SoundPart>, index: Int, fromMillis: Long, onFinished: () -> Unit) {
        release()
        val next = parts[index]
        val player = MediaPlayer()
        mediaPlayer = player
        part = next
        player.setAudioAttributes(attributes)
        player.setDataSource(louder(next.file).path)
        player.prepare()
        fun end() = goOn(parts, index + 1, next.endMillis, onFinished)
        player.setOnCompletionListener { end() }
        val offset = (maxOf(fromMillis, next.startMillis) - next.fileStartMillis).toInt()
        if (offset > 0) {
            seekingTo = offset
            player.setOnSeekCompleteListener { if (mediaPlayer === it) seekingTo = null }
            player.seekTo(offset)
        }
        player.start()
        if (next.hasMore) watch.postDelayed(object : Runnable {
            override fun run() {
                if (mediaPlayer !== player) return
                if ((positionMillis ?: 0) >= next.endMillis) end() else watch.postDelayed(this, WATCH_MILLIS)
            }
        }, WATCH_MILLIS)
    }

    /**
     * See "How loud it plays" in CONCEPT.md. The copy takes a moment and no more space than a part of a night. The whole nights
     * of early betas are too large for it.
     */
    private fun louder(file: File): File {
        val copy = File(copies, file.name)
        // Whoever moves the play line needs it again
        if (copy.isFile && copy.lastModified() >= file.lastModified()) return copy
        if (file.length() > MOST_BYTES) return file
        return try {
            copies.deleteRecursively()
            copies.mkdirs()
            SoundFile.raise(file, copy)
            copy
        } catch (e: IOException) {
            // Better quiet than not at all
            Log.w("SoundPlayer", "No space for a copy", e)
            copy.delete()
            file
        }
    }

    /** With the next part that can be played. A damaged one must not end the night. */
    private fun goOn(parts: List<SoundPart>, from: Int, playedUntil: Long, onFinished: () -> Unit) {
        for (index in from until parts.size) {
            if (parts[index].endMillis <= playedUntil) continue
            try {
                open(parts, index, playedUntil, onFinished)
                return
            } catch (_: Exception) {
                release()
            }
        }
        onFinished()
    }

    fun stop() {
        release()
        copies.deleteRecursively()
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

    private fun release() {
        watch.removeCallbacksAndMessages(null)
        mediaPlayer?.release()
        mediaPlayer = null
        part = null
        seekingTo = null
    }

    private companion object {
        const val WATCH_MILLIS = 50L
        const val MOST_BYTES = 50_000_000L
    }
}

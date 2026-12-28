package com.aistudio.snoredetector.afkwd

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaRecorder
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.PauseDetector
import com.aistudio.snoredetector.afkwd.data.Gap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 30, 34])
class PauseDetectorTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val pauses = PauseDetector(context)
    private val knowsPlayers = android.os.Build.VERSION.SDK_INT >= 26

    private fun play(vararg usages: Int) {
        if (knowsPlayers) shadowOf(audio).setActivePlaybackConfigurationsFor(usages.map { AudioAttributes.Builder().setUsage(it).build() })
    }

    @Test
    fun onlyMediaThatPlaysIsAReason() {
        assertNull(pauses.reason(pausesForMedia = true))
        shadowOf(audio).setIsMusicActive(true)
        assertEquals("As long as nobody tells what it is", Gap.MEDIA, pauses.reason(pausesForMedia = true))
        for (usage in listOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)) {
            play(AudioAttributes.USAGE_ALARM, usage)
            assertEquals(Gap.MEDIA, pauses.reason(pausesForMedia = true))
        }
        assertNull("Not if the user wants to listen all the time", pauses.reason(pausesForMedia = false))
        if (knowsPlayers) for (usage in listOf(
            AudioAttributes.USAGE_NOTIFICATION, AudioAttributes.USAGE_NOTIFICATION_RINGTONE, AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
        )) {
            play(usage)
            assertNull("$usage", pauses.reason(pausesForMedia = true))
        }
        // A player that is paused stays in the list
        play(AudioAttributes.USAGE_MEDIA)
        shadowOf(audio).setIsMusicActive(false)
        assertNull(pauses.reason(pausesForMedia = true))
    }

    @Test
    fun aCallIsAlwaysAReasonFromItsRingingOn() {
        for (mode in listOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL)) {
            audio.mode = mode
            assertEquals(Gap.CALL, pauses.reason(pausesForMedia = false))
        }
        shadowOf(audio).setIsMusicActive(true)
        assertEquals("It matters more than music", Gap.CALL, pauses.reason(pausesForMedia = true))
        audio.mode = AudioManager.MODE_NORMAL
        assertEquals(Gap.MEDIA, pauses.reason(pausesForMedia = true))
        shadowOf(audio).setIsMusicActive(false)
        assertNull(pauses.reason(pausesForMedia = true))
    }

    @Test
    fun aCallInAnotherAppCountsWhileSomebodyTalksOrListens() {
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        assertNull("Some apps forget to end this mode. The night must not get lost", pauses.reason(pausesForMedia = true))

        fun record(source: Int) = shadowOf(audio).run { setActiveRecordingConfigurations(listOf(createActiveRecordingConfiguration(7, source, "")), false) }
        record(MediaRecorder.AudioSource.MIC)
        assertNull("That is this app", pauses.reason(pausesForMedia = true))
        record(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
        assertEquals(Gap.CALL, pauses.reason(pausesForMedia = false))

        record(MediaRecorder.AudioSource.MIC)
        if (knowsPlayers) {
            play(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            assertEquals("With the microphone switched off, one still listens", Gap.CALL, pauses.reason(pausesForMedia = false))
        }
        audio.mode = AudioManager.MODE_NORMAL
        assertNull(pauses.reason(pausesForMedia = true))
    }
}

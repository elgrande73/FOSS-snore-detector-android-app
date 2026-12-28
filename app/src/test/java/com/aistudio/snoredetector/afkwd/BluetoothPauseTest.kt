package com.aistudio.snoredetector.afkwd

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.AudioInputManager
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.RecordingSettings
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers

/** With a Bluetooth microphone, a pause also gives its link free, so that media and calls can use the headset. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BluetoothPauseTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val bluetoothMic = AudioDeviceInfoBuilder.newBuilder()
        .setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        .build()
        .also(::markAsInput)
    private var service: ServiceController<SnoreDetectionService>? = null

    @Before
    fun audibleCaptureSource() {
        SnoreDetectionService.pauseCheckMillis = 50
        ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
            override fun readInShortArray(
                audioData: ShortArray,
                offsetInShorts: Int,
                shortsToRead: Int,
                isBlocking: Boolean
            ): Int {
                Thread.sleep(5)
                return shortsToRead
            }
        })
    }

    @After
    fun stopSession() {
        service?.destroy()
        SnoreDetectionService.pauseCheckMillis = 500
    }

    @Test
    fun sessionStartedDuringPlaybackStaysOffTheBluetoothLinkUntilMediaStops() {
        val shadow = shadowOf(audioManager)
        shadow.setIsMusicActive(true)

        startSession()

        assertRouteStaysDownFor(SETTLE_MS)

        shadow.setIsMusicActive(false)

        waitUntil("the route to come up after the grace period") { isRouteHeld() }
    }

    @Test
    fun routeIsReleasedDuringPlaybackAndRestoredAfterItWithTheTimelineIntact() {
        val shadow = shadowOf(audioManager)
        val sessionStart = System.currentTimeMillis()
        val watcher = CoroutineScope(Dispatchers.Default).launch { SnoreDetectionService.liveTrace.collect {} }
        startSession()
        waitUntil("the route to come up") { isRouteHeld() }
        waitUntil("a first timeline point") {
            SnoreDetectionService.liveTrace.value.levels.any { it.timeMillis >= sessionStart }
        }
        val firstPoint = SnoreDetectionService.liveTrace.value.levels.first()

        shadow.setIsMusicActive(true)
        shadow.setActivePlaybackConfigurationsFor(
            listOf(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
            ),
            true
        )
        ShadowLooper.idleMainLooper()

        waitUntil("the route to be released") { !isRouteHeld() }
        assertRouteStaysDownFor(SETTLE_MS)

        shadow.setIsMusicActive(false)
        shadow.setActivePlaybackConfigurationsFor(emptyList(), true)
        ShadowLooper.idleMainLooper()

        waitUntil("the route to be restored") { isRouteHeld() }
        assertEquals(firstPoint, SnoreDetectionService.liveTrace.value.levels.first())
        watcher.cancel()
    }

    @Test
    fun aCallGetsTheHeadsetEvenIfThePauseSettingIsOff() {
        startSession(ignoreDuringMediaPlayback = false)
        waitUntil("the route to come up") { isRouteHeld() }

        audioManager.mode = AudioManager.MODE_IN_CALL

        waitUntil("the route to be released") { !isRouteHeld() }
        assertEquals(Gap.CALL, SnoreDetectionService.pausedFor.value)
        assertRouteStaysDownFor(SETTLE_MS)

        audioManager.mode = AudioManager.MODE_NORMAL

        waitUntil("the route to be restored") { isRouteHeld() }
        assertEquals(null, SnoreDetectionService.pausedFor.value)
    }

    /** Up to Android 11, the route is one for all apps. */
    @Test
    @Config(sdk = [30])
    fun theRouteOfSomebodysCallStaysAsItIs() {
        for (mode in listOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION)) {
            audioManager.mode = mode
            audioManager.isBluetoothScoOn = true
            AudioInputManager.disableBluetoothCommunicationRouting(context)
            assertTrue("Somebody talks through a headset", audioManager.isBluetoothScoOn)
            assertEquals(mode, audioManager.mode)
        }
        audioManager.mode = AudioManager.MODE_NORMAL
        AudioInputManager.disableBluetoothCommunicationRouting(context)
        assertFalse("Left over from a session that was killed", audioManager.isBluetoothScoOn)
    }

    @Test
    fun routeStaysUpDuringPlaybackWhenThePauseSettingIsOff() {
        shadowOf(audioManager).setIsMusicActive(true)

        startSession(ignoreDuringMediaPlayback = false)

        waitUntil("the route to come up") { isRouteHeld() }
    }

    @Test
    fun aFullSessionRecordingContinuesInOneFileAcrossAMediaPause() {
        val directory = SessionRecordingStore.directory(context)
        val shadow = shadowOf(audioManager)
        startSession(recording = RecordingMode.NIGHTS)
        waitUntil("the recording to start") { SessionRecordingStore.list(directory).isNotEmpty() }

        waitUntil("the route to come up") { isRouteHeld() }
        shadow.setIsMusicActive(true)
        shadow.setActivePlaybackConfigurationsFor(
            listOf(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()),
            true
        )
        ShadowLooper.idleMainLooper()
        waitUntil("the route to be released") { !isRouteHeld() }
        shadow.setIsMusicActive(false)
        shadow.setActivePlaybackConfigurationsFor(emptyList(), true)
        ShadowLooper.idleMainLooper()
        waitUntil("the route to be restored") { isRouteHeld() }
        Thread.sleep(SETTLE_MS)

        assertEquals(1, SessionRecordingStore.list(directory).size)
    }

    private fun isRouteHeld() = audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO

    private fun startSession(ignoreDuringMediaPlayback: Boolean = true, recording: RecordingMode = RecordingMode.EPISODES) {
        val shadow = shadowOf(audioManager)
        shadow.setInputDevices(listOf(bluetoothMic))
        shadow.setAvailableCommunicationDevices(listOf(bluetoothMic))
        val intent = Intent(context, SnoreDetectionService::class.java)
            .putExtra("audioInputId", bluetoothMic.id)
            .putExtra("audioInputName", "Sleep mask")
            .putExtra("ignoreDuringMediaPlayback", ignoreDuringMediaPlayback)
            .putExtra(RecordingSettings.MODE, recording.name)
        service = Robolectric.buildService(SnoreDetectionService::class.java, intent)
            .create()
            .startCommand(0, 1)
    }

    /**
     * AudioDeviceInfoBuilder leaves the port role unset, which makes the device an output, and its
     * capability arrays null, which AudioInputManager.logDeviceDetails cannot read.
     */
    private fun markAsInput(device: AudioDeviceInfo) {
        val port = ReflectionHelpers.getField<Any>(device, "mPort")
        val audioPort = Class.forName("android.media.AudioPort")
        ReflectionHelpers.setField(audioPort, port, "mRole", AUDIO_PORT_ROLE_SOURCE)
        audioPort.declaredFields.filter { it.type == IntArray::class.java }.forEach {
            ReflectionHelpers.setField(audioPort, port, it.name, IntArray(0))
        }
    }

    private fun assertRouteStaysDownFor(millis: Long) {
        val end = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < end) {
            assertFalse("Route came up during playback", isRouteHeld())
            Thread.sleep(20)
        }
    }

    /** Capture runs on Dispatchers.Default, so these assertions wait on real time. */
    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + WAIT_LIMIT_MS
        while (!condition()) {
            assertTrue("Timed out waiting for $what", System.currentTimeMillis() < deadline)
            Thread.sleep(20)
        }
        assertEquals(null, SnoreDetectionService.serviceError.value)
    }

    private companion object {
        const val WAIT_LIMIT_MS = 10_000L
        const val SETTLE_MS = 1_000L
        const val AUDIO_PORT_ROLE_SOURCE = 1
    }
}

package com.aistudio.snoredetector.afkwd

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.AudioInputManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowBuild
import org.robolectric.util.ReflectionHelpers

/**
 * Android gives a Bluetooth microphone without a name of its own the name of the phone. On a
 * Fairphone that contained "phone", which the app took for the built-in microphone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BluetoothNamedLikeThePhoneTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private lateinit var builtIn: AudioDeviceInfo
    private lateinit var bluetooth: AudioDeviceInfo

    @Before
    fun fairphone() {
        ShadowBuild.setModel("Fairphone 6")
        builtIn = device(3, AudioDeviceInfo.TYPE_BUILTIN_MIC, "")
        bluetooth = device(40, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, "")
        shadowOf(audioManager).setInputDevices(listOf(builtIn, bluetooth))
        assertEquals("Fairphone 6", bluetooth.productName)
        assertEquals("Fairphone 6", Build.MODEL)
    }

    private fun find(id: Int, name: String) = AudioInputManager.findMatchingDeviceInfo(context, id, name)

    @Test
    fun theChosenBluetoothMicrophoneIsUsed() {
        assertEquals(40, find(40, "Fairphone 6")?.id)
        for (name in listOf("Sony Headphones", "Built-in Buds", "EarPhone X")) {
            assertEquals(name, 40, find(40, name)?.id)
        }
    }

    @Test
    fun afterReconnectingItIsFoundByNameAndNeverMistakenForTheBuiltInOne() {
        assertEquals("Saved by 1.1.1", 40, find(17, "Fairphone 6")?.id)
        val shown = AudioInputManager.getAvailableInputDevices(context).single { it.isBluetooth }.name
        assertEquals(40, find(17, shown)?.id)
        assertEquals("The old ID now belongs to the built-in one", 40, find(3, "Fairphone 6")?.id)
    }

    @Test
    fun theListDoesNotCallItByThePhonesName() {
        val shown = AudioInputManager.getAvailableInputDevices(context).single { it.isBluetooth }.name
        assertTrue(shown, shown.startsWith("Bluetooth Microphone"))
    }

    @Test
    fun theNameOfItsSpeakerSideIsUsedWhenThereIsOne() {
        shadowOf(audioManager).setOutputDevices(listOf(device(41, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Sleep mask")))
        assertEquals("Sleep mask", AudioInputManager.getAvailableInputDevices(context).single { it.isBluetooth }.name)
        assertEquals(40, find(17, "Sleep mask")?.id)
    }

    @Test
    fun thePhoneMicrophoneIsStillUsedWhenChosen() {
        assertEquals(3, find(-1, "Phone microphone")?.id)
        assertEquals(3, find(-1, "")?.id)
        assertEquals("Fallback when it is disconnected", 3, find(17, "Galaxy Buds")?.id)
    }

    @Test
    fun theDashboardTellsBothApart() {
        val used = AudioInputManager.evaluateAudioRouting(40, "Fairphone 6", bluetooth, bluetooth)
        assertEquals("Fairphone 6", used.activeDisplayName)
        assertFalse(used.isFallback)

        val fallback = AudioInputManager.evaluateAudioRouting(40, "Fairphone 6", builtIn, bluetooth)
        assertEquals("Phone microphone", fallback.activeDisplayName)
        assertTrue(fallback.isFallback)

        val named = AudioInputManager.evaluateAudioRouting(17, "Sleep mask", bluetooth, bluetooth)
        assertEquals("Sleep mask", named.activeDisplayName)
        assertFalse(named.isFallback)
    }

    private fun device(id: Int, type: Int, name: String): AudioDeviceInfo {
        val device = AudioDeviceInfoBuilder.newBuilder().setType(type).build()
        val port = ReflectionHelpers.getField<Any>(device, "mPort")
        val audioPort = Class.forName("android.media.AudioPort")
        audioPort.declaredFields.filter { it.type == IntArray::class.java }.forEach {
            ReflectionHelpers.setField(audioPort, port, it.name, IntArray(0))
        }
        ReflectionHelpers.setField(audioPort, port, "mRole", 1) // an input
        ReflectionHelpers.setField(audioPort, port, "mName", name)
        // The builder only knows output types
        if (type == AudioDeviceInfo.TYPE_BUILTIN_MIC) ReflectionHelpers.setField(port, "mType", 0x80000004.toInt())
        val handle = ReflectionHelpers.getField<Any>(port, "mHandle")
        ReflectionHelpers.setField(handle, "mId", id)
        return device
    }
}

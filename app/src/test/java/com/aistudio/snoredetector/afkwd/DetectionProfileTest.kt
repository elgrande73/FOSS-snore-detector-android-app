package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.AudioInputDevice
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.service.DetectionProfile
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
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
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DetectionProfileTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences(MonitorControl.PREFS_NAME, Context.MODE_PRIVATE)
    private val audio = shadowOf(app.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
    private val phoneMic = device(3, 0x80000004.toInt(), "")
    private val headset = device(40, 7, "Buds")
    private var service: ServiceController<SnoreDetectionService>? = null

    @Before
    fun connected() = audio.setInputDevices(listOf(phoneMic, headset))

    @After
    fun stop() {
        service?.destroy()
    }

    private fun SnoreViewModel.chooseHeadset() = updateSelectedAudioInput(availableInputDevices.value.single { it.isBluetooth })

    @Test
    fun eachKindOfMicrophoneKeepsItsOwnValues() {
        val viewModel = SnoreViewModel(app)
        assertEquals(DetectionProfile.STANDARD, viewModel.detectionProfile.value)
        assertEquals(0.65f, viewModel.lowFreqRatioThreshold.value, 0f)

        viewModel.chooseHeadset()
        assertEquals(DetectionProfile.BLUETOOTH, viewModel.detectionProfile.value)
        assertEquals(0.20f, viewModel.lowFreqRatioThreshold.value, 0f)
        viewModel.updateLowFreqRatioThreshold(0.15f)
        viewModel.updateRmsDbThreshold(48f)
        viewModel.updateUseZcr(false)

        viewModel.updateSelectedAudioInput(AudioInputDevice.PHONE_MIC)
        assertEquals(0.65f, viewModel.lowFreqRatioThreshold.value, 0f)
        assertEquals(55f, viewModel.rmsDbThreshold.value, 0f)
        assertTrue(viewModel.useZcr.value)
        viewModel.updateRmsDbThreshold(60f)

        viewModel.chooseHeadset()
        assertEquals(0.15f, viewModel.lowFreqRatioThreshold.value, 0f)
        assertEquals(48f, viewModel.rmsDbThreshold.value, 0f)
        assertFalse(viewModel.useZcr.value)
    }

    @Test
    fun theFirstBluetoothValuesComeFromTheExistingOnes() {
        prefs.edit().putFloat("rmsDbThreshold", 47f).putFloat("lowFreqRatioThreshold", 0.8f)
            .putBoolean("useBandEnergy", false).commit()
        val viewModel = SnoreViewModel(app)
        viewModel.chooseHeadset()
        assertEquals(47f, viewModel.rmsDbThreshold.value, 0f)
        assertEquals(0.20f, viewModel.lowFreqRatioThreshold.value, 0f)
        assertFalse(viewModel.useBandEnergy.value)

        // Independent from now on
        viewModel.updateSelectedAudioInput(AudioInputDevice.PHONE_MIC)
        viewModel.updateRmsDbThreshold(70f)
        assertEquals(47f, DetectionProfile.BLUETOOTH.load(prefs).rmsDbThreshold, 0f)
    }

    @Test
    fun aDisconnectedHeadsetIsReplacedByThePhoneAndItsValues() {
        val viewModel = SnoreViewModel(app)
        viewModel.chooseHeadset()
        audio.setInputDevices(listOf(phoneMic))
        viewModel.refreshAvailableInputDevices()
        assertEquals(DetectionProfile.STANDARD, viewModel.detectionProfile.value)
        assertEquals(0.65f, viewModel.lowFreqRatioThreshold.value, 0f)

        audio.setInputDevices(listOf(phoneMic, device(52, 7, "Buds"))) // back with a new ID
        viewModel.refreshAvailableInputDevices()
        assertEquals(DetectionProfile.BLUETOOTH, viewModel.detectionProfile.value)
        assertEquals(52, viewModel.selectedAudioInputId.value)
    }

    @Test
    fun restoringDefaultsResetsBothSets() {
        val viewModel = SnoreViewModel(app)
        viewModel.updateRmsDbThreshold(70f)
        viewModel.chooseHeadset()
        viewModel.updateLowFreqRatioThreshold(0.5f)
        viewModel.updateRmsDbThreshold(80f)

        viewModel.resetAllSettingsToDefaults()

        assertEquals(DetectionConfig(), DetectionProfile.STANDARD.load(prefs))
        assertEquals(DetectionProfile.BLUETOOTH.defaults, DetectionProfile.BLUETOOTH.load(prefs))
        assertEquals(DetectionProfile.STANDARD, viewModel.detectionProfile.value)
        assertEquals(55f, viewModel.rmsDbThreshold.value, 0f)
    }

    @Test
    fun theServiceUsesTheValuesOfTheMicrophoneThatRecords() {
        val bluetooth = DetectionConfig(lowFreqRatioThreshold = 0.18f, rmsDbThreshold = 49f, useZcr = false)
        DetectionProfile.BLUETOOTH.save(prefs, bluetooth)
        prefs.edit().putInt("selectedAudioInputId", 40).putString("selectedAudioInputName", "Buds").commit()

        val running = start()
        assertEquals(bluetooth, configOf(running))
        // The headset runs out of battery: the phone takes over
        useSettingsFor(running, phoneMic)
        assertEquals(DetectionConfig(), configOf(running))
        useSettingsFor(running, headset)
        assertEquals(bluetooth, configOf(running))
    }

    @Test
    fun theServiceUsesTheStandardValuesIfTheHeadsetIsMissing() {
        prefs.edit().putInt("selectedAudioInputId", 40).putString("selectedAudioInputName", "Buds").commit()
        audio.setInputDevices(listOf(phoneMic))
        assertEquals(DetectionConfig(), configOf(start()))
    }

    private fun start(): SnoreDetectionService {
        val intent: Intent = MonitorControl.buildStartIntent(app)
        return Robolectric.buildService(SnoreDetectionService::class.java, intent)
            .also { service = it }.create().startCommand(0, 1).get()
    }

    private fun configOf(service: SnoreDetectionService) =
        ReflectionHelpers.getField<DetectionConfig>(service, "currentConfig")

    private fun useSettingsFor(service: SnoreDetectionService, device: AudioDeviceInfo) {
        ReflectionHelpers.callInstanceMethod<Any>(
            service, "useSettingsFor", ReflectionHelpers.ClassParameter.from(AudioDeviceInfo::class.java, device)
        )
    }

    /** @param type the public type for Bluetooth (7), the internal one for the built-in microphone */
    private fun device(id: Int, type: Int, name: String): AudioDeviceInfo {
        val device = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
        val port = ReflectionHelpers.getField<Any>(device, "mPort")
        val audioPort = Class.forName("android.media.AudioPort")
        audioPort.declaredFields.filter { it.type == IntArray::class.java }.forEach {
            ReflectionHelpers.setField(audioPort, port, it.name, IntArray(0))
        }
        ReflectionHelpers.setField(audioPort, port, "mRole", 1) // an input
        ReflectionHelpers.setField(audioPort, port, "mName", name)
        if (type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO) ReflectionHelpers.setField(port, "mType", type)
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", id)
        return device
    }
}

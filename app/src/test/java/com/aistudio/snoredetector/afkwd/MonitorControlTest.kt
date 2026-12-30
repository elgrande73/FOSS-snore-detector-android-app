package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.AudioInputDevice
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.service.MonitorControl.Decision
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonitorControlTest {

    private lateinit var app: Application

    @After
    fun endTheViewModels() = AppTestData.resetDatabase()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        prefs().edit().clear().commit()
    }

    private fun prefs() = app.getSharedPreferences(MonitorControl.PREFS_NAME, Context.MODE_PRIVATE)

    private fun decide(
        action: String? = MonitorControl.ACTION_START_MONITORING,
        automationEnabled: Boolean = true,
        hasMicrophonePermission: Boolean = true,
        isRunning: Boolean = false
    ) = MonitorControl.decide(action, automationEnabled, hasMicrophonePermission, isRunning)

    @Test
    fun startsOnlyWhenOptedInWithMicrophoneAccess() {
        assertEquals(Decision.START, decide())
        assertEquals(Decision.REJECT_DISABLED, decide(automationEnabled = false))
        assertEquals(Decision.REJECT_NO_MICROPHONE_PERMISSION, decide(hasMicrophonePermission = false))
    }

    @Test
    fun startingARunningMonitorIsANoOp() {
        assertEquals(Decision.IGNORE, decide(isRunning = true))
    }

    @Test
    fun stopNeedsTheOptInButNotTheMicrophone() {
        val stop = MonitorControl.ACTION_STOP_MONITORING

        assertEquals(Decision.STOP, decide(action = stop, hasMicrophonePermission = false))
        assertEquals(Decision.STOP, decide(action = stop, isRunning = true))
        assertEquals(Decision.REJECT_DISABLED, decide(action = stop, automationEnabled = false))
    }

    @Test
    fun unknownActionsAreIgnoredWithoutDisclosingTheOptInState() {
        assertEquals(Decision.IGNORE, decide(action = null))
        assertEquals(Decision.IGNORE, decide(action = "android.intent.action.VIEW", automationEnabled = false))
    }

    @Test
    fun automationIsOffByDefaultAndPersists() {
        assertFalse(MonitorControl.isAutomationEnabled(app))

        val viewModel = AppTestData.viewModel(app)
        assertFalse(viewModel.automationControlEnabled.value)

        viewModel.updateAutomationControlEnabled(true)
        assertTrue(MonitorControl.isAutomationEnabled(app))
        assertTrue(AppTestData.viewModel(app).automationControlEnabled.value)
    }

    @Test
    fun restoringDefaultsTurnsAutomationOff() {
        val viewModel = AppTestData.viewModel(app)
        viewModel.updateAutomationControlEnabled(true)

        viewModel.resetAllSettingsToDefaults()

        assertFalse(viewModel.automationControlEnabled.value)
        assertFalse(MonitorControl.isAutomationEnabled(app))
    }

    @Test
    fun startIntentDefaultsMatchTheDetectionDefaults() {
        val defaults = DetectionConfig()

        val intent = MonitorControl.buildStartIntent(app)

        assertEquals(SnoreDetectionService::class.java.name, intent.component?.className)
        assertEquals(defaults, DetectionSettings.readFrom(intent))
        assertEquals(AudioInputDevice.PHONE_MIC.name, intent.getStringExtra("audioInputName"))
    }

    @Test
    fun startButtonSendsEverySettingChangedInTheApp() {
        val viewModel = AppTestData.viewModel(app)
        viewModel.tryDetection(DetectionConfig(minLoudness = 11f, minLikeness = 45f, minSeries = 1))
        assertEquals("Only tried", DetectionConfig(), DetectionSettings.readFrom(MonitorControl.buildStartIntent(app)))
        viewModel.applyTried()
        val recording = RecordingMode.NIGHTS
        viewModel.updateRecording(recording)
        viewModel.updateNotifyOnSnore(true)
        viewModel.updatePausesForMedia(false)
        viewModel.updateSelectedAudioInput(AudioInputDevice(id = 7, name = "USB Mic", typeDescription = "USB", type = 0))

        viewModel.startServiceDetection()

        val started = shadowOf(app).nextStartedService
        assertEquals(
            DetectionConfig(minLoudness = 11f, minLikeness = 45f, minSeries = 1),
            DetectionSettings.readFrom(started)
        )
        assertFalse(started.getBooleanExtra(MonitorControl.PAUSE_FOR_MEDIA, true))
        assertEquals(recording, RecordingMode.readFrom(started))
        assertTrue(started.getBooleanExtra("notifyOnSnore", false))
        assertEquals(7, started.getIntExtra("audioInputId", -1))
        assertEquals("USB Mic", started.getStringExtra("audioInputName"))
    }
}

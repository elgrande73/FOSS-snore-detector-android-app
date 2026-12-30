package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.dsp.Criterion
import com.aistudio.snoredetector.afkwd.data.parseDetectionSnapshot
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.ui.withThreshold
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DetectionSettingsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences(MonitorControl.PREFS_NAME, Context.MODE_PRIVATE)
    private val custom = DetectionConfig(minLoudness = 12f, minLikeness = 45f, minSeries = 2, maxBreak = 60)

    @After
    fun endTheViewModels() = AppTestData.resetDatabase()

    @Test
    fun valuesSurviveStorageAndTheWayToTheService() {
        assertEquals(DetectionConfig(), DetectionSettings.load(prefs))
        AppTestData.viewModel(app).run { tryDetection(custom); applyTried() }
        assertEquals(custom, DetectionSettings.load(prefs))
        assertEquals(custom, AppTestData.viewModel(app).detection.value)
        assertEquals(custom, DetectionSettings.readFrom(MonitorControl.buildStartIntent(app)))
        assertEquals("An empty intent means the defaults", DetectionConfig(), DetectionSettings.readFrom(Intent()))
    }

    @Test
    fun valuesOutsideTheSlidersAreLimited() {
        DetectionSettings.save(prefs, DetectionConfig(minLoudness = 0f, minLikeness = 400f, minSeries = 99, maxBreak = 47))
        assertEquals(DetectionConfig(minLoudness = 6f, minLikeness = 90f, minSeries = 6, maxBreak = 60), DetectionSettings.load(prefs))
    }

    @Test
    fun everySessionRemembersWhenItsEpisodesWereOver() {
        assertEquals(custom, parseDetectionSnapshot(custom.toSnapshot()))
        assertEquals("Up to beta 19 it was always the same", 30, parseDetectionSnapshot("minLoudness=7.0;minLikeness=55.0;minSeries=3;ignoreMedia=true")!!.maxBreak)
    }

    @Test
    fun theOldFiltersAreRemovedAndDoNotChangeTheNewOnes() {
        prefs.edit().putFloat("rmsDbThreshold", 80f).putBoolean("useZcr", false).putFloat("bluetooth_lowFreqRatioThreshold", 0.1f)
            .putInt("minRepeats", 4).putBoolean("saveAudioClips", false).commit()
        val viewModel = AppTestData.viewModel(app)
        assertEquals(DetectionConfig(), viewModel.detection.value)
        assertFalse(prefs.contains("minRepeats"))
        assertEquals(setOf("saveAudioClips"), prefs.all.keys.filter { it in setOf("saveAudioClips", "rmsDbThreshold", "useZcr") || it.startsWith("bluetooth_") }.toSet())
    }

    @Test
    fun presetsOnlyChangeTheCriteria() {
        assertEquals(DetectionPreset.BALANCED, DetectionPreset.of(DetectionConfig()))
        assertNull(DetectionPreset.of(custom))
        for (preset in DetectionPreset.entries) {
            val applied = preset.applyTo(custom)
            assertEquals(preset, DetectionPreset.of(applied))
            assertEquals("When an episode is over is another matter", 60, applied.maxBreak)
            assertTrue(applied.minLoudness in DetectionSettings.LOUDNESS_RANGE && applied.minLikeness in DetectionSettings.LIKENESS_RANGE && applied.minSeries in DetectionSettings.SERIES_RANGE)
        }
    }

    @Test
    fun slidersGiveRoundValues() {
        val config = DetectionConfig()
        assertEquals(9f, config.withThreshold(Criterion.LOUDNESS, 8.7f).minLoudness, 0f)
        assertEquals(45f, config.withThreshold(Criterion.LIKENESS, 46.2f).minLikeness, 0f)
        assertEquals(3, config.withThreshold(Criterion.REPETITION, 3.4f).minSeries)
    }

    @Test
    fun restoringDefaultsResetsTheCriteria() {
        val viewModel = AppTestData.viewModel(app)
        viewModel.tryDetection(custom)
        viewModel.applyTried()
        viewModel.tryDetection(custom.copy(maxBreak = 10))
        viewModel.resetAllSettingsToDefaults()
        assertEquals(DetectionConfig(), viewModel.detection.value)
        assertNull(viewModel.tried.value)
        assertEquals(DetectionConfig(), DetectionSettings.load(prefs))
    }
}

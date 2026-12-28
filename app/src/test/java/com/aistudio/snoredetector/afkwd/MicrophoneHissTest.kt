package com.aistudio.snoredetector.afkwd

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.MicrophoneMemory
import com.aistudio.snoredetector.afkwd.dsp.Bands
import com.aistudio.snoredetector.afkwd.dsp.MicrophoneHiss
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.log2
import kotlin.math.pow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MicrophoneHissTest {
    /** Background that would have [db] if it filled all frequencies, falling by [slope] dB per octave. */
    private fun background(db: Float, slope: Float = 0f) = FloatArray(Bands.COUNT) { band ->
        val hz = Bands.STEPS[band] * 15.625f
        10f.pow((db - 112.35f - slope * log2(hz / 3500)) / 10) * Bands.WIDTH_HZ[band] / 8000
    }

    @Test
    fun theQuietestHissCounts() {
        val hiss = MicrophoneHiss()
        assertEquals(0f, hiss.correction, 0f)
        hiss.update(background(52f))
        hiss.update(background(43f))
        hiss.update(background(60f))
        assertEquals(43f, hiss.level!!, 0.1f)
        assertEquals(-11.7f, hiss.correction, 0.1f)
    }

    @Test
    fun aFanIsNotHiss() {
        val hiss = MicrophoneHiss()
        hiss.update(background(45f, slope = 5f))
        assertNull(hiss.level)
    }

    @Test
    fun suppressedNoiseIsNotHiss() {
        val hiss = MicrophoneHiss()
        hiss.update(background(12f))
        assertNull(hiss.level)
    }

    @Test
    fun theCorrectionIsLimited() {
        assertEquals(-20f, MicrophoneHiss(70f).correction, 0f)
        assertEquals(8f, MicrophoneHiss(19f).correction, 0f)
    }

    @Test
    fun everyMicrophoneIsRemembered() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertNull(MicrophoneMemory.load(app, null))
        MicrophoneMemory.save(app, null, MicrophoneHiss())
        assertNull("Nothing learned, nothing stored", MicrophoneMemory.load(app, null))
        MicrophoneMemory.save(app, null, MicrophoneHiss(41f))
        assertEquals(41f, MicrophoneMemory.load(app, null)!!, 0f)
        val hiss = MicrophoneHiss(41f)
        hiss.switchTo(null)
        assertEquals(0f, hiss.correction, 0f)
    }
}

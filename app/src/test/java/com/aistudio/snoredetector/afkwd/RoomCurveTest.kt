package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.RoomCurve
import com.aistudio.snoredetector.afkwd.data.RoomNoise
import com.aistudio.snoredetector.afkwd.data.SessionTracker
import com.aistudio.snoredetector.afkwd.data.Trace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How loud the room was, which every chart of the loudness stands on. */
class RoomCurveTest {
    private val minute = 60_000L
    private val media = Trace.gapValue(Gap.MEDIA)
    private fun curve(vararg levels: Float, start: Long = 0) = RoomCurve(listOf(Trace(start, emptyList(), levels.toList())))

    @Test
    fun itGoesFromMinuteToMinute() {
        val curve = curve(30f, 40f, 34f)
        assertEquals("The level of a minute is in its middle", listOf(30f, 40f, 34f), listOf(30_000L, 90_000L, 150_000L).map(curve::at))
        assertEquals(35f, curve.at(minute), 0f)
        assertEquals("Before and after it, the closest one", listOf(30f, 34f), listOf(curve.at(0), curve.at(10 * minute)))
        assertEquals(listOf(90_000L), curve.bends(minute, 2 * minute))
    }

    @Test
    fun whatWasBeforeAPauseSaysNothingAboutAfterwards() {
        val curve = curve(30f, 30f, media, media, 50f, 50f)
        assertEquals(30f, curve.at(2 * minute), 0f)
        assertEquals("As soon as the app listens again", listOf(50f, 50f), listOf(curve.at(4 * minute), curve.at(4 * minute + 10_000)))
        // Two sessions of a night
        val later = RoomCurve(listOf(Trace(100 * minute, emptyList(), listOf(44f)), Trace(0, emptyList(), listOf(31f))))
        assertEquals(listOf(31f, 44f), listOf(later.at(minute), later.at(100 * minute)))
    }

    @Test
    fun aNightSaysWhatTheRoomWasLike() {
        assertEquals(33, curve(33.4f, 33.4f, 31f, 60f, media).usual)
        assertNull("Nobody listened", curve(media, media).usual)
        assertNull(RoomCurve(emptyList()).usual)
        assertEquals("Then it can't have been louder than what was heard", 28f, RoomCurve(emptyList()).at(0), 0f)
        assertEquals(listOf(RoomNoise.QUIET, RoomNoise.SOME, RoomNoise.LOUD), listOf(33f, 41f, 46f).map { RoomNoise.of(it) })
    }

    @Test
    fun onlyALongNoiseCanHideSnoring() {
        assertNull("Nine minutes", curve(*FloatArray(60) { if (it in 20 until 29) 50f else 32f }).loud)
        val rain = curve(*FloatArray(60) { if (it in 20 until 50) 50f + it % 4 else 32f }).loud!!
        assertEquals(listOf(20 * minute, 50 * minute, 30L, 53L), listOf(rain.startMillis, rain.endMillis, rain.minutes.toLong(), rain.loudest.toLong()))
        assertTrue(rain.isOneStretch)
        val cars = curve(*FloatArray(60) { if (it % 4 == 0) 50f else 32f }).loud!!
        assertEquals(15, cars.minutes)
        assertFalse("Now and then", cars.isOneStretch)
    }

    @Test
    fun aMinuteHasTheLevelFoundAtItsEnd() {
        val tracker = SessionTracker()
        // The app needs a moment to get to know the room
        for (second in 0 until 90) tracker.onAudio(1000.0, 1_000_000L + second * 1000, if (second < 20) 28f else if (second < 60) 36f else 41f)
        assertEquals(listOf(36f, 41f), tracker.trace()!!.roomDb)
    }
}

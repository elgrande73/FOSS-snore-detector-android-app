package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.SessionTracker
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTraceTest {
    private val start = 1_790_000_000_000L
    private val trace = Trace(
        startMillis = start,
        points = listOf(
            TracePoint(start, 1.2f, 14.25f, 87f, 6, null),
            TracePoint(start + 8 * 3_600_000L, 9.9f, 7f, 0f, 0, Rejection.UNSTEADY),
            TracePoint(start + 9 * 3_600_000L, 0.2f, 60f, 100f, 40, Rejection.NOT_REPEATED)
        ),
        roomDb = listOf(31f, 0f, 45f)
    )

    @Test
    fun aTraceSurvivesPacking() {
        val data = TraceCodec.encode(trace)
        assertEquals(17 + 3 * 8 + 3, data.size)
        val copy = TraceCodec.decode(data)!!
        assertEquals(trace.points, copy.points)
        assertEquals(trace.roomDb, copy.roomDb)
        assertEquals(start, copy.startMillis)
    }

    @Test
    fun valuesOutsideTheRangeAreLimited() {
        val point = TracePoint(start - 500, 99f, 90f, 100f, 999, null)
        val copy = TraceCodec.decode(TraceCodec.encode(Trace(start, listOf(point), emptyList())))!!.points.single()
        assertEquals(TracePoint(start, 25.5f, 63.75f, 100f, 255, null), copy)
    }

    @Test
    fun tracesOfEarlierBetasAreConverted() {
        val old = TraceCodec.encode(trace).also { it[0] = 1 }
        assertEquals(trace.points.map { it.series + 1 }, TraceCodec.decode(old)!!.points.map { it.series })
    }

    @Test
    fun damagedOrNewerDataIsRefused() {
        val data = TraceCodec.encode(trace)
        assertNull(TraceCodec.decode(ByteArray(0)))
        assertNull(TraceCodec.decode(data.copyOf(data.size - 1)))
        assertNull(TraceCodec.decode(data.copyOf().also { it[0] = 9 }))
    }

    @Test
    fun theTrackerNotesTheRoomOncePerMinuteAndLeavesGapsEmpty() {
        val tracker = SessionTracker()
        for (second in 0 until 300) {
            tracker.onAudio(1000.0, start + second * 1000, if (second < 60) 30f else 40f, gap = Gap.MEDIA.takeIf { second in 120 until 180 })
        }
        assertEquals(listOf(30f, 40f, Trace.gapValue(Gap.MEDIA), 40f, 40f), tracker.trace()!!.roomDb)
        assertEquals(4.0, tracker.monitoredMinutes, 0.001)
        assertEquals(1.0, tracker.gapMinutes(Gap.MEDIA), 0.001)
        assertEquals(listOf(start + 120_000..start + 180_000 to Gap.MEDIA), tracker.trace()!!.gaps())
        assertEquals(40f, tracker.backgroundDb!!, 0f)
    }

    @Test
    fun aRestoredSessionContinuesItsTrace() {
        val tracker = SessionTracker()
        tracker.restore(monitoredMinutes = 60.0, backgroundDb = 33f, trace = trace)
        tracker.onAudio(1000.0, start + 5 * 60_000, 33f, gap = null)
        val all = tracker.trace()!!
        assertEquals(trace.points, all.points)
        assertEquals(listOf(31f, 0f, 45f, 0f, 0f, 33f), all.roomDb)
        assertTrue(tracker.monitoredMinutes > 60.0)
        assertEquals(33f, tracker.backgroundDb!!, 0f)
    }

    @Test
    fun timeWithoutAnyAudioIsAGapToo() {
        val tracker = SessionTracker()
        for (second in 0 until 60) tracker.onAudio(1000.0, start + second * 1000, 30f, gap = null)
        tracker.onGap(Gap.MICROPHONE, 240_000, start + 300_000)
        for (second in 300 until 400) tracker.onAudio(1000.0, start + second * 1000, 30f, gap = null)
        assertEquals(4.0, tracker.gapMinutes(Gap.MICROPHONE), 0.001)
        assertEquals(listOf(start + 60_000..start + 300_000 to Gap.MICROPHONE), tracker.trace()!!.gaps())
    }

    @Test
    fun anUnusedTrackerHasNothing() {
        assertNull(SessionTracker().trace())
        assertNull(SessionTracker().backgroundDb)
    }
}

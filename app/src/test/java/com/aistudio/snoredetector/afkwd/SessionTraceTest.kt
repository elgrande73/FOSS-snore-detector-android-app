package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SessionGap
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
        assertEquals(listOf(SessionGap(start + 119_000, start + 179_000, Gap.MEDIA)), tracker.gaps(start, start + 299_000))
        assertEquals(listOf(start + 120_000..start + 180_000 to Gap.MEDIA), tracker.trace()!!.gaps())
        assertEquals(40f, tracker.backgroundDb!!, 0f)
    }

    @Test
    fun aRestoredSessionContinuesItsTrace() {
        val tracker = SessionTracker()
        val earlier = SessionGap(start + 60_000, start + 120_000, Gap.MICROPHONE)
        tracker.restore(MonitoringSession(startTime = start, endTime = start + 180_000, monitoredMinutes = 2.0, backgroundDb = 33f, gaps = SessionGap.encode(listOf(earlier))), trace)
        tracker.onAudio(1000.0, start + 5 * 60_000, 33f, gap = null)
        val all = tracker.trace()!!
        val gone = Trace.gapValue(Gap.INTERRUPTED)
        assertEquals(trace.points, all.points)
        assertEquals(listOf(31f, 0f, 45f, gone, gone, 33f), all.roomDb)
        assertEquals("The app was gone from the last sign of life on", listOf(earlier, SessionGap(start + 180_000, start + 299_000, Gap.INTERRUPTED)), tracker.gaps(start, start + 300_000))
        assertEquals(33f, tracker.backgroundDb!!, 0f)
    }

    @Test
    fun timeWithoutAnyAudioIsAGapToo() {
        val tracker = SessionTracker()
        for (second in 0 until 60) tracker.onAudio(1000.0, start + second * 1000, 30f, gap = null)
        tracker.expectNoAudio(Gap.MICROPHONE)
        val failed = SessionGap(start + 59_000, start + 200_000, Gap.MICROPHONE)
        assertEquals("While it lasts", listOf(failed), tracker.gaps(start, start + 200_000))
        for (second in 300 until 400) tracker.onAudio(1000.0, start + second * 1000, 30f, gap = null)
        assertEquals(listOf(failed.copy(endMillis = start + 299_000)), tracker.gaps(start, start + 399_000))
        assertEquals(listOf(start + 60_000..start + 300_000 to Gap.MICROPHONE), tracker.trace()!!.gaps())
    }

    @Test
    fun shortBreaksAreNoGapsAndMusicWithPausesIsOne() {
        val tracker = SessionTracker()
        // 40 seconds without the microphone, then three songs with two seconds between them
        for (second in 1L..60) tracker.onAudio(1000.0, start + second * 1000, 30f, gap = null)
        for (second in 101L..200) tracker.onAudio(1000.0, start + second * 1000, 30f, gap = null)
        for (second in 201L..800) tracker.onAudio(1000.0, start + second * 1000, 30f, gap = Gap.MEDIA.takeIf { second % 200 > 2 || second <= 202 })
        for (second in 801L..900) tracker.onAudio(1000.0, start + second * 1000, 30f, gap = null)
        assertEquals(listOf(SessionGap(start + 200_000, start + 799_000, Gap.MEDIA)), tracker.gaps(start, start + 900_000))
    }

    @Test
    fun aMicrophoneThatNeverWorkedIsOneLongGap() {
        assertEquals(listOf(SessionGap(start, start + 600_000, Gap.MICROPHONE)), SessionTracker().gaps(start, start + 600_000))
        val late = SessionTracker().apply { onAudio(1000.0, start + 300_000, 30f, gap = null) }
        assertEquals(listOf(SessionGap(start, start + 299_000, Gap.MICROPHONE)), late.gaps(start, start + 300_000))
    }

    @Test
    fun gapsSurviveTheDatabase() {
        val gaps = listOf(SessionGap(start, start + 60_000, Gap.MEDIA), SessionGap(start + 90_000, start + 900_000, Gap.INTERRUPTED))
        assertEquals(gaps, SessionGap.decode(SessionGap.encode(gaps)))
        assertEquals(emptyList<SessionGap>(), SessionGap.decode(SessionGap.encode(emptyList())))
        assertEquals(emptyList<SessionGap>(), SessionGap.decode(null))
        assertEquals("Damaged", emptyList<SessionGap>(), SessionGap.decode("1-2;x-y MEDIA;3-4 NONSENSE"))
    }

    @Test
    fun anUnusedTrackerHasNothing() {
        assertNull(SessionTracker().trace())
        assertNull(SessionTracker().backgroundDb)
    }
}

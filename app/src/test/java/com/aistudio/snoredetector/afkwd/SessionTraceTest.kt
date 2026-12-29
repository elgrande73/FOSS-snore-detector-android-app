package com.aistudio.snoredetector.afkwd

import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.data.SessionTracker
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SoundWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionTraceTest {
    private val start = 1_790_000_000_000L
    private val trace = Trace(
        startMillis = start,
        points = listOf(
            TracePoint(start, 1.2f, 14.25f, 87f, 6, null),
            TracePoint(start + 8 * 3_600_000L, 9.9f, 7f, 0f, 0, Rejection.UNSTEADY, hearing = Hearing(0, SoundWord.TALKING)),
            TracePoint(start + 9 * 3_600_000L, 0.2f, 60f, 100f, 40, Rejection.NOT_REPEATED, hearing = Hearing(100))
        ),
        roomDb = listOf(31f, 0f, 45f)
    )

    @Test
    fun aTraceSurvivesPacking() {
        val data = TraceCodec.encode(trace)
        assertEquals(17 + 3 * 10 + 3, data.size)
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
        val silent = trace.points.map { it.copy(hearing = null) }
        assertEquals("Beta 24", silent, TraceCodec.decode(AppTestData.traceBeforeTheNetwork(trace, 3))!!.points)
        assertEquals(trace.roomDb, TraceCodec.decode(AppTestData.traceBeforeTheNetwork(trace, 3))!!.roomDb)
        assertEquals("Beta 5", silent.map { it.series + 1 }, TraceCodec.decode(AppTestData.traceBeforeTheNetwork(trace, 1))!!.points.map { it.series })
        assertEquals("What it says now is stored in the new way", silent, TraceCodec.decode(TraceCodec.encode(TraceCodec.decode(AppTestData.traceBeforeTheNetwork(trace, 2))!!))!!.points)
    }

    @Test
    fun whateverTheNetworkSaysIsKept() {
        val hearings = listOf(null, Hearing(0), Hearing(55), Hearing(100)) + SoundWord.entries.map { Hearing(20 + it.ordinal, it) }
        val points = hearings.mapIndexed { index, hearing -> TracePoint(start + index * 60_000L, 1f, 10f, 50f, 2, null, hearing = hearing) }
        assertEquals(points, TraceCodec.decode(TraceCodec.encode(Trace(start, points, emptyList())))!!.points)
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
            tracker.onAudio(1000.0, start + second * 1000, if (second < 60) 30f else 40f, silentSince = (start + 119_000).takeIf { second in 120 until 180 })
        }
        assertEquals(listOf(30f, 40f, Trace.gapValue(Gap.MICROPHONE), 40f, 40f), tracker.trace()!!.roomDb)
        assertEquals(listOf(SessionGap(start + 119_000, start + 179_000, Gap.MICROPHONE)), tracker.gaps(start + 299_000))
        assertEquals(listOf(start + 120_000..start + 180_000 to Gap.MICROPHONE), tracker.trace()!!.gaps())
        assertEquals(40f, tracker.backgroundDb!!, 0f)
    }

    @Test
    fun aRestoredSessionContinuesItsTrace() {
        val tracker = SessionTracker()
        val earlier = SessionGap(start + 60_000, start + 120_000, Gap.MICROPHONE)
        tracker.restore(MonitoringSession(startTime = start, endTime = start + 180_000, monitoredMinutes = 2.0, backgroundDb = 33f, gaps = SessionGap.encode(listOf(earlier))), trace)
        tracker.onAudio(1000.0, start + 5 * 60_000, 33f)
        val all = tracker.trace()!!
        val gone = Trace.gapValue(Gap.INTERRUPTED)
        assertEquals(trace.points, all.points)
        assertEquals(listOf(31f, 0f, 45f, gone, gone, 33f), all.roomDb)
        assertEquals("The app was gone from the last sign of life on", listOf(earlier, SessionGap(start + 180_000, start + 299_000, Gap.INTERRUPTED)), tracker.gaps(start + 300_000))
        assertEquals(33f, tracker.backgroundDb!!, 0f)
    }

    /** Hears the room from second [from] to second [until]. */
    private fun SessionTracker.hear(from: Long, until: Long, silentSince: Long? = null) {
        for (second in from + 1..until) onAudio(1000.0, start + second * 1000, 30f, silentSince)
    }

    private fun gap(from: Long, until: Long, reason: Gap) = SessionGap(start + from * 1000, start + until * 1000, reason)

    @Test
    fun timeWithoutAnyAudioIsAGapToo() {
        val tracker = SessionTracker()
        tracker.hear(0, 60)
        tracker.expectNoAudio(Gap.MICROPHONE, start + 60_000)
        assertEquals("While it lasts", listOf(gap(60, 200, Gap.MICROPHONE)), tracker.gaps(start + 200_000))
        tracker.hear(300, 400)
        assertEquals(listOf(gap(60, 300, Gap.MICROPHONE)), tracker.gaps(start + 400_000))
        assertEquals(listOf(start + 61_000..start + 301_000 to Gap.MICROPHONE), tracker.trace()!!.gaps())
    }

    @Test
    fun everyPauseIsKeptWithItsReason() {
        val tracker = SessionTracker()
        tracker.start(start)
        // It begins with an audiobook. Then a short call, and one that interrupts some music
        tracker.expectNoAudio(Gap.MEDIA, start + 300)
        assertEquals(listOf(gap(0, 40, Gap.MEDIA)), tracker.gaps(start + 40_000))
        tracker.hear(600, 700)
        tracker.expectNoAudio(Gap.CALL, start + 700_300)
        tracker.hear(708, 800)
        tracker.expectNoAudio(Gap.MEDIA, start + 800_300)
        tracker.expectNoAudio(Gap.CALL, start + 900_000)
        tracker.expectNoAudio(Gap.MEDIA, start + 960_000)
        tracker.hear(1000, 1100)
        val gaps = listOf(gap(0, 600, Gap.MEDIA), gap(700, 708, Gap.CALL), gap(800, 900, Gap.MEDIA), gap(900, 960, Gap.CALL), gap(960, 1000, Gap.MEDIA))
        assertEquals(gaps, tracker.gaps(start + 1_100_000))
        assertEquals("Opening the microphone again is no gap", gaps, tracker.gaps(start + 1_104_000))
        // Every minute that began without listening says why
        val minutes = tracker.trace()!!.roomDb
        assertEquals(listOf(Gap.MEDIA, Gap.CALL), minutes.mapNotNull(Trace::gapOf))
    }

    @Test
    fun whatIsTooShortBelongsToWhatIsAroundIt() {
        val tracker = SessionTracker()
        tracker.hear(0, 60)
        tracker.hear(64, 200)
        assertEquals(emptyList<SessionGap>(), tracker.gaps(start + 200_000))
        // The microphone works for three seconds in between
        tracker.hear(200, 230, silentSince = start + 200_000)
        tracker.hear(230, 233)
        tracker.hear(233, 260, silentSince = start + 233_000)
        tracker.hear(260, 300)
        assertEquals(listOf(gap(200, 260, Gap.MICROPHONE)), tracker.gaps(start + 300_000))
        // The microphone fails, and then it turns out that this is because of a call
        tracker.expectNoAudio(Gap.MICROPHONE, start + 300_100)
        tracker.expectNoAudio(Gap.CALL, start + 300_700)
        assertEquals(listOf(gap(200, 260, Gap.MICROPHONE), gap(300, 400, Gap.CALL)), tracker.gaps(start + 400_000))
    }

    @Test
    fun aMicrophoneThatNeverWorkedIsOneLongGap() {
        assertEquals(listOf(gap(0, 600, Gap.MICROPHONE)), SessionTracker().apply { start(start) }.gaps(start + 600_000))
        val late = SessionTracker().apply { start(start); hear(299, 300) }
        assertEquals(listOf(gap(0, 299, Gap.MICROPHONE)), late.gaps(start + 300_000))
    }

    @Test
    fun gapsSurviveTheDatabase() {
        val gaps = listOf(SessionGap(start, start + 60_000, Gap.MEDIA), SessionGap(start + 90_000, start + 900_000, Gap.INTERRUPTED), SessionGap(start + 950_000, start + 957_000, Gap.CALL))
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

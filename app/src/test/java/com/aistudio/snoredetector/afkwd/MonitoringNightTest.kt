package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.AudioRecord
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.MicrophoneMemory
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.OldNights
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.soundIn
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.MicrophoneHiss
import com.aistudio.snoredetector.afkwd.service.AiInSession
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

/** Plays recordings through the real monitoring service, much faster than real time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonitoringNightTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val start = 1_790_000_000_000L

    /** For a session that begins after an earlier one. */
    @Volatile
    private var begin = start

    private val directory = SessionRecordingStore.directory(app)

    @Volatile
    private var position = 0
    private var eventsBeforeStop = 0
    private var running: ServiceController<SnoreDetectionService>? = null
    private var pausedText = ""
    private var monitoredBefore = 0L

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        directory.deleteRecursively()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        SnoreDetectionService.clock = { begin + position / 16L }
        SnoreDetectionService.pauseCheckMillis = 20
    }

    @After
    fun tearDown() {
        // Otherwise a test that failed would disturb the next one
        running?.destroy()
        SnoreDetectionService.clock = System::currentTimeMillis
        SnoreDetectionService.pauseCheckMillis = 500
        SnoreDetectionService.noAudioLimitMillis = 10_000
        say(null)
        ShadowAudioRecord.clearSource()
        FakeNetwork.forget(app)
        AppTestData.resetDatabase()
    }

    /** For [seconds] seconds, there is a [reason] to pause. Then the [next] one, or the user has switched the pause off, or it is over. */
    private class Pause(val at: Int, val seconds: Int, val reason: Gap, val next: Pause? = null, val isSwitchedOff: Boolean = false)

    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun say(reason: Gap?) {
        shadowOf(audio).setIsMusicActive(reason == Gap.MEDIA)
        audio.mode = if (reason == Gap.CALL) AudioManager.MODE_IN_CALL else AudioManager.MODE_NORMAL
    }

    /**
     * @param failAt where the microphone stops working once, in seconds. Nobody hears the [outage] seconds after it.
     * @param pauses must be in the order in which they come. The time goes on without the microphone.
     */
    private fun record(
        samples: ShortArray, recording: RecordingMode = RecordingMode.EPISODES, config: DetectionConfig = DetectionConfig(), failAt: Int? = null, outage: Int = 0,
        beforeRead: (Int) -> Unit = {}, beforeStop: () -> Unit = {}, switchNightAt: List<Int> = emptyList(), pauses: List<Pause> = emptyList(),
        /** From here on, nothing comes any more until the microphone is stopped. */
        hangsAt: Int? = null,
        /** Where the user applies other settings. */
        changeAt: Int? = null, changeTo: DetectionConfig = config
    ) {
        position = 0
        pauses.firstOrNull { it.at == 0 }?.let { say(it.reason) }
        var hasFailed = false
        var missed = 0
        var hasHung = false
        ShadowAudioRecord.setSourceProvider { recorder: AudioRecord ->
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                    beforeRead(position)
                    pauses.firstOrNull { position - it.at * 16_000 in 0 until 1024 }?.let { say(it.reason) }
                    if (hangsAt != null && !hasHung && position >= hangsAt * 16_000) {
                        hasHung = true
                        while (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) Thread.sleep(5)
                        position += outage * 16_000
                        return 0
                    }
                    if (failAt != null && !hasFailed && position >= failAt * 16_000) {
                        hasFailed = true
                        return AudioRecord.ERROR_DEAD_OBJECT
                    }
                    if (hasFailed && missed == 0) {
                        missed = outage * 16_000
                        position += missed
                    }
                    if (position + size > samples.size) {
                        Thread.sleep(5)
                        return 0
                    }
                    samples.copyInto(data, offset, position, position + size)
                    position += size
                    return size
                }
            }
        }
        // The night is counted as a whole when it is over, with the settings in use
        DetectionSettings.save(app.getSharedPreferences(BackupManager.PREFERENCES_NAME, 0), config)
        val intent = DetectionSettings.putInto(Intent(app, SnoreDetectionService::class.java), config).let(recording::putInto)
        val service = Robolectric.buildService(SnoreDetectionService::class.java, intent).create().startCommand(0, 1).also { running = it }
        // The settings reach a running service with another start
        switchNightAt.forEachIndexed { index, second ->
            waitFor { position >= second * 16_000 }
            val other = if (recording == RecordingMode.NIGHTS) RecordingMode.EPISODES else RecordingMode.NIGHTS
            service.get().onStartCommand((if (index % 2 == 0) other else recording).putInto(Intent(intent)), 0, 2 + index)
        }
        if (changeAt != null) {
            waitFor { position >= changeAt * 16_000 }
            DetectionSettings.save(app.getSharedPreferences(BackupManager.PREFERENCES_NAME, 0), changeTo)
            service.get().onStartCommand(DetectionSettings.putInto(Intent(intent), changeTo), 0, 7)
        }
        for (first in pauses) {
            for (pause in generateSequence(first) { it.next }) {
                // The first one began at its time, see above
                if (pause !== first) say(pause.reason)
                waitFor { SnoreDetectionService.pausedFor.value == pause.reason }
                monitoredBefore = SnoreDetectionService.monitoredSeconds.value
                position += pause.seconds * 16_000
                Thread.sleep(3 * SnoreDetectionService.pauseCheckMillis)
                // It follows a moment later
                pausedText = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(SnoreDetectionService.NOTIFICATION_ID).extras.getString("android.text").orEmpty()
                assertEquals("The time stands still", monitoredBefore, SnoreDetectionService.monitoredSeconds.value)
            }
            val end = System.currentTimeMillis()
            if (first.isSwitchedOff) service.get().onStartCommand(Intent(intent).putExtra(MonitorControl.PAUSE_FOR_MEDIA, false), 0, 9) else say(null)
            waitFor { SnoreDetectionService.pausedFor.value == null }
            val checks = (System.currentTimeMillis() - end) / SnoreDetectionService.pauseCheckMillis
            assertTrue("$checks", if (first.isSwitchedOff) checks <= 3 else checks >= 9)
        }
        waitFor { position + 1024 > samples.size }
        eventsBeforeStop = SnoreDetectionService.sessionEventCount.value
        beforeStop()
        running = null
        service.destroy()
        waitFor { SnoreDetectionService.activeSessionId.value == null }
    }

    /** Here, the encoder passes sound on as it is, so a file has the samples between the headers of its blocks. */
    private fun samplesOf(file: File): ShortArray {
        assertEquals("aac", file.extension)
        val bytes = file.readBytes()
        val sound = java.io.ByteArrayOutputStream()
        var at = 0
        while (at < bytes.size) {
            val length = (bytes[at + 3].toInt() and 3 shl 11) or (bytes[at + 4].toInt() and 0xFF shl 3) or (bytes[at + 5].toInt() and 0xFF shr 5)
            sound.write(bytes, at + 7, length - 7)
            at += length
        }
        val samples = java.nio.ByteBuffer.wrap(sound.toByteArray()).order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
        return ShortArray(samples.remaining()).also(samples::get)
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 60_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("Timed out", condition())
    }

    @Test
    fun aNightIsStoredWithItsSnoresClipsAndTrace(): Unit = runBlocking {
        val samples = TestSounds(230.0).snoring(10.0, 70.0).speech(85.0, 120.0).snoring(170.0, 229.0, level = 56.0).samples()
        record(samples)
        val db = AppDatabase.getDatabase(app)

        val (first, second) = db.snoreDao().getAllEvents().first().sortedBy { it.timestamp }.also { assertEquals(2, it.size) }
        assertEquals(start + 10_000.0, first.timestamp.toDouble(), 500.0)
        assertEquals(60.0, first.durationSeconds, 4.0)
        assertTrue("${first.snoreCount}", first.snoreCount!! in 12..16)
        assertTrue("${first.likeness}", first.likeness!! >= 60f)
        assertTrue("${first.aboveRoomDb}", first.aboveRoomDb!! in 14f..26f)
        assertEquals(50f, first.maxDb, 4f)
        assertTrue(first.peakDb!! > first.maxDb)
        assertTrue("The second one is louder", second.maxDb > first.maxDb + 5)
        // Their recordings have all of it, from a second before the first snore until a second after the last one
        val recording = SessionRecordingStore.list(directory).single()
        assertEquals("One for the session", start, recording.startTimeMillis)
        for ((event, part) in listOf(first, second) zip recording.parts) {
            assertEquals("A second before. Stored times are up to a tenth of a second too early", event.timestamp - 950.0, part.startMillis.toDouble(), 60.0)
            assertEquals("And a second after it, unless monitoring was stopped before", 2.0, (part.endMillis - part.startMillis) / 1000.0 - event.durationSeconds, if (event === second) 1.0 else 0.2)
            assertEquals(listOf(part.file), event.soundIn(listOf(recording))!!.parts.map { it.file })
            val from = ((part.startMillis - start) * 16).toInt()
            val heard = samplesOf(part.file)
            assertEquals((part.endMillis - part.startMillis) * 16.0, heard.size.toDouble(), 16.0)
            assertArrayEquals("What was played", samples.copyOfRange(from, from + heard.size), heard)
        }

        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals(session.id, first.sessionId)
        assertEquals(2, session.snoreEventCount)
        assertEquals(230 / 60.0, session.monitoredMinutes, 0.05)
        assertEquals(0.0, session.microphoneGapMinutes!!, 0.0)
        assertTrue(session.aboveRoomDb!! in 14f..30f)
        assertEquals(30f, session.backgroundDb!!, 3f)

        val trace = TraceCodec.decode(db.traceDao().get(session.id)!!.data)!!
        assertEquals(first.snoreCount!! + second.snoreCount!!, trace.points.count { it.rejection == null })
        assertTrue("Speech is in the trace too", trace.points.count { it.rejection != null } >= 5)
        assertEquals(4, trace.roomDb.size)
        assertTrue(trace.roomDb.all { it in 27f..34f })
    }

    /** A microphone that gives nothing but silence, one that fails, a break, and another recording mode after each break. */
    @Test
    fun everySecondOfANightIsInHistoryInEveryMode(): Unit = runBlocking {
        val db = AppDatabase.getDatabase(app)
        val recordings = SessionRecordingStore.directory(app).also(SessionRecordingStore::deleteAll)
        ClipStorage(app, db.snoreDao(), db.sessionDao()).setKeep(KeepRecordings.ALWAYS)
        val samples = TestSounds(520.0).snoring(20.0, 60.0).speech(80.0, 100.0).snoring(300.0, 340.0).samples()
        samples.fill(0, 120 * 16_000, 280 * 16_000)
        for (mode in RecordingMode.entries) {
            record(samples, mode, failAt = 360, outage = 90)
            begin += position / 16 + 45 * 60_000
        }
        val sessions = db.sessionDao().getAllSessionsOnce().sortedBy { it.id }
        val events = db.snoreDao().getAllEvents().first()
        val night = History.of(events, sessions, SessionRecordingStore.list(recordings)).nights.single()

        night.entries.zipWithNext { before, after -> assertEquals(before.endMillis, after.startMillis) }
        assertEquals(sessions.first().startTime.toDouble(), night.entries.first().startMillis.toDouble(), 500.0)
        assertEquals(sessions.last().endTime.toDouble(), night.entries.last().endMillis.toDouble(), 500.0)
        assertEquals("What the dashboard and the statistics say", NightStats.summarize(sessions).single(), night.summary)
        assertEquals(night.summary!!.monitoredMinutes * 60, night.monitoredSeconds, 0.001)
        assertEquals(events.map { it.id }.sorted(), night.events.map { it.id })

        for ((session, mode) in sessions zip RecordingMode.entries) {
            val own = night.entries.filter { it.startMillis >= session.startTime - 500 && it.endMillis <= session.endTime + 500 }
            assertEquals("$mode", listOf("quiet", "snoring", "quiet", "MICROPHONE", "quiet", "snoring", "quiet", "MICROPHONE", "quiet"), own.map {
                when (it) { is NightEntry.Snoring -> "snoring"; is NightEntry.Quiet -> "quiet"; is NightEntry.NotMonitored -> "${it.reason}" }
            })
            assertEquals("$mode", 520.0, own.sumOf { it.seconds }, 3.0)
            assertEquals("$mode: all of the silence, although it takes ten seconds until it is certain", 160.0, own[3].seconds, 2.0)
            assertEquals("$mode", 90.0, own[7].seconds, 2.0)
            // Only the recording of a whole night has the time without snoring
            assertEquals("$mode", mode == RecordingMode.NIGHTS, own.filterIsInstance<NightEntry.Quiet>().all { it.sound != null })
            assertEquals("$mode", mode == RecordingMode.NIGHTS, own.filterIsInstance<NightEntry.Quiet>().any { it.sound != null })
        }
        SessionRecordingStore.deleteAll(recordings)
    }

    /** An audiobook at first, a short call in the middle of snoring, music that a call interrupts, and a call at the end. */
    @Test
    fun everyPauseIsNotMonitoredInEveryMode(): Unit = runBlocking {
        val db = AppDatabase.getDatabase(app)
        SessionRecordingStore.deleteAll(directory)
        ClipStorage(app, db.snoreDao(), db.sessionDao()).setKeep(KeepRecordings.ALWAYS)
        // Snoring all the time, also where nobody listens
        val samples = TestSounds(400.0).snoring(5.0, 160.0).snoring(200.0, 399.0).samples()
        val pauses = listOf(
            Pause(0, 60, Gap.MEDIA), Pause(100, 12, Gap.CALL),
            Pause(240, 30, Gap.MEDIA, next = Pause(270, 20, Gap.CALL, next = Pause(290, 15, Gap.MEDIA))), Pause(350, 45, Gap.CALL)
        )
        for (mode in RecordingMode.entries) {
            SessionRecordingStore.deleteAll(directory)
            record(samples, mode, pauses = pauses)
            val session = db.sessionDao().getAllSessionsOnce().maxBy { it.id }
            val events = db.snoreDao().getAllEvents().first().filter { it.sessionId == session.id }
            val entries = History.of(events, listOf(session), SessionRecordingStore.list(directory)).nights.single().entries
            fun name(entry: NightEntry) = when (entry) { is NightEntry.Snoring -> "snoring"; is NightEntry.Quiet -> "quiet"; is NightEntry.NotMonitored -> "${entry.reason}" }

            assertEquals("$mode", listOf("MEDIA", "CALL", "MEDIA", "CALL", "MEDIA", "CALL"), entries.map(::name).filter { it != "snoring" && it != "quiet" })
            for ((gap, seconds) in entries.filterIsInstance<NightEntry.NotMonitored>() zip listOf(60.0, 12.0, 30.0, 20.0, 15.0, 45.0)) assertEquals("$mode: ${gap.reason}", seconds, gap.seconds, 1.6)
            // No episode goes on after a pause, although there is less than half a minute between the snores
            val call = entries.indexOfFirst { name(it) == "CALL" }
            assertTrue("$mode: ${entries.map(::name)}", entries.subList(0, call).any { it is NightEntry.Snoring } && entries.subList(call, entries.size).any { it is NightEntry.Snoring })
            assertEquals("$mode: all of it adds up", 400.0, entries.sumOf { it.seconds }, 1.5)
            assertEquals("$mode: what the dashboard said all the time", session.monitoredMinutes * 60, monitoredBefore + 5.0, 6.0)
            assertEquals("Paused for a call", pausedText)

            // Nothing was recorded during a pause
            val gaps = entries.filterIsInstance<NightEntry.NotMonitored>()
            fun touches(from: Long, until: Long) = gaps.any { from < it.endMillis - 700 && until > it.startMillis + 700 }
            val nights = SessionRecordingStore.list(directory)
            assertEquals("$mode: one recording, whatever interrupts it", if (mode == RecordingMode.OFF) 0 else 1, nights.size)
            assertEquals(mode == RecordingMode.NIGHTS, nights.any { it.isWhole })
            for (part in nights.flatMap { it.parts }) assertFalse("$mode", touches(part.startMillis, part.endMillis))
            begin += 5 * 3_600_000
        }
        assertEquals("Nothing went wrong", 0, db.errorLogDao().getAllLogs().first().size)
        SessionRecordingStore.deleteAll(directory)
    }

    @Test
    fun aMicrophoneThatFailsBecauseOfACallIsNoProblem(): Unit = runBlocking {
        val db = AppDatabase.getDatabase(app)
        // Older phones take the microphone away before they say that there is a call
        record(TestSounds(200.0).snoring(5.0, 60.0).samples(), failAt = 70, pauses = listOf(Pause(70, 60, Gap.CALL)))
        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals(listOf(Gap.CALL), SessionGap.decode(session.gaps).map { it.reason })
        assertEquals(140 / 60.0, session.monitoredMinutes, 0.05)
        assertEquals("Nobody has to read about it under Problems", 0, db.errorLogDao().getAllLogs().first().size)
    }

    @Test
    fun aMicrophoneThatHangsDoesNotHangTheApp(): Unit = runBlocking {
        val db = AppDatabase.getDatabase(app)
        val samples = TestSounds(200.0).snoring(5.0, 60.0).snoring(150.0, 198.0).samples()
        // During a call. The app notices the call although nothing comes from the microphone
        record(samples, hangsAt = 70, pauses = listOf(Pause(70, 60, Gap.CALL)))
        val call = db.sessionDao().getAllSessionsOnce().single()
        assertEquals(listOf(Gap.CALL), SessionGap.decode(call.gaps).map { it.reason })
        assertEquals(0, db.errorLogDao().getAllLogs().first().size)

        // For no reason. Then it is opened again
        SnoreDetectionService.noAudioLimitMillis = 1_500
        begin += 10 * 3_600_000
        record(samples, hangsAt = 70, outage = 60)
        val failure = db.sessionDao().getAllSessionsOnce().maxBy { it.id }
        assertEquals(listOf(Gap.MICROPHONE), SessionGap.decode(failure.gaps).map { it.reason })
        assertEquals("The night goes on", 2, db.snoreDao().getAllEvents().first().count { it.sessionId == failure.id })
        assertEquals("Under Problems", 1, db.errorLogDao().getAllLogs().first().size)
    }

    @Test
    fun whoeverListensAllTheTimeHasNoPause(): Unit = runBlocking {
        SnoreDetectionService.pauseCheckMillis = 100
        // Rain to fall asleep: it pauses, and the user switches that off
        record(TestSounds(120.0).snoring(60.0, 118.0).samples(), pauses = listOf(Pause(10, 20, Gap.MEDIA, isSwitchedOff = true)))
        val db = AppDatabase.getDatabase(app)
        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals(listOf(20.0), SessionGap.decode(session.gaps).map { Math.round(it.millis / 1000.0).toDouble() })
        assertEquals("It snores to the sound of rain", 57.0, db.snoreDao().getAllEvents().first().single().durationSeconds, 4.0)
    }

    /** While the AI model is on the phone, it listens along. If it comes later, it hears the same in the recording. */
    @Test
    fun theNetworkHearsANightAtOnceOrAfterwards(): Unit = runBlocking {
        val db = AppDatabase.getDatabase(app)
        suspend fun points(session: MonitoringSession) = TraceCodec.decode(db.traceDao().get(session.id)!!.data)!!.points
        val samples = TestSounds(130.0).snoring(10.0, 60.0).speech(70.0, 85.0).snoring(95.0, 125.0, level = 44.0).samples()
        val config = DetectionConfig(listener = Listener.TOGETHER)
        AppTestData.useRealBlocks()
        record(samples, RecordingMode.NIGHTS, config)
        val silent = db.sessionDao().getAllSessionsOnce().single()
        assertTrue(points(silent).isNotEmpty() && points(silent).all { it.hearing == null })
        assertEquals("Classic judges it", false, silent.isHeardByNetwork)

        val networks = ArrayList<FakeNetwork>()
        FakeNetwork.install(app) { FakeNetwork().also { networks += it } }
        networks.clear()
        begin += 5 * 3_600_000
        // The network needs a moment, and the time here goes by much faster than at night
        record(samples, RecordingMode.NIGHTS, config, beforeRead = { Thread.sleep(4) })
        val heard = db.sessionDao().getAllSessionsOnce().maxBy { it.id }
        assertTrue(heard.isHeardByNetwork)
        assertTrue("One for the whole night, and it is closed: ${networks.map { it.isClosed }}", networks.single().let { it.isClosed && it.windows > 20 })
        assertEquals(points(silent).map { it.classic }, points(heard).map { it.classic })

        OldNights(app).let { nights -> nights.listenTo(nights.find().single(), FakeNetwork()) {} }
        val afterwards = db.sessionDao().getSession(silent.id)!!
        assertTrue(afterwards.isHeardByNetwork)
        // On a slow computer, a few answers can come too late
        val both = points(heard) zip points(afterwards)
        assertTrue("${both.map { it.first.hearing }}", both.count { it.first.hearing != null && it.second.hearing != null } >= both.size * 0.9)
        for ((then, now) in both) if (then.hearing != null && now.hearing != null) assertEquals("${then.startMillis - heard.startTime}", then.hearing!!.likeness.toDouble(), now.hearing!!.likeness.toDouble(), 3.0)
        assertEquals(heard.snoreEventCount, afterwards.snoreEventCount)
        assertEquals(emptyList<String>(), db.errorLogDao().getAllLogs().first().map { it.message })
    }

    /** What is recorded only matters for nights from before the network was here. */
    @Test
    fun theNetworkHearsEveryNightWhateverIsRecorded(): Unit = runBlocking {
        val db = AppDatabase.getDatabase(app)
        FakeNetwork.install(app)
        val samples = TestSounds(40.0).snoring(8.0, 36.0).samples()
        for (mode in RecordingMode.entries) {
            var isListening = true
            record(samples, mode, DetectionConfig(listener = Listener.TOGETHER), beforeRead = {
                Thread.sleep(4)
                isListening = isListening && SnoreDetectionService.aiInSession.value == AiInSession.LISTENING
            })
            assertTrue("$mode", isListening && SnoreDetectionService.aiInSession.value == AiInSession.ABSENT)
            val session = db.sessionDao().getAllSessionsOnce().maxBy { it.id }
            val points = TraceCodec.decode(db.traceDao().get(session.id)!!.data)!!.points
            assertTrue("$mode: ${points.map { it.hearing }}", points.size > 5 && points.count { it.hearing != null } >= points.size * 0.9)
            assertTrue("$mode", session.isHeardByNetwork)
            begin += 26 * 3_600_000
        }
    }

    /** What goes wrong in the network must not cost anything that Classic hears. */
    @Test
    fun aNetworkThatFailsDoesNotStopTheNight(): Unit = runBlocking {
        val db = AppDatabase.getDatabase(app)
        var windows = 0
        FakeNetwork.install(app)
        EarModel.openNetwork = { FakeNetwork { if (++windows > 9) error("out of order") else FakeNetwork.snoringIfLoud(it) } }
        val listened = ArrayList<AiInSession>()
        record(TestSounds(130.0).snoring(10.0, 60.0).snoring(95.0, 125.0).samples(), config = DetectionConfig(listener = Listener.TOGETHER), beforeRead = {
            Thread.sleep(1)
            SnoreDetectionService.aiInSession.value.let { if (listened.lastOrNull() != it) listened += it }
        })
        assertEquals("What the dashboard says", listOf(AiInSession.LISTENING, AiInSession.FAILED), listened)
        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals(2, session.snoreEventCount)
        assertEquals(false, session.isHeardByNetwork)
        db.errorLogDao().getAllLogs().first { it.isNotEmpty() }
        assertEquals("Once", listOf("The AI stopped working. Since then, Classic has judged alone."), db.errorLogDao().getAllLogs().first().map { it.message })
    }

    /** While a night goes on, new settings only decide what counts from now on. When it is over, it is counted as a whole. */
    @Test
    fun settingsThatChangeInTheMiddleOfANightAreForAllOfIt(): Unit = runBlocking {
        val db = AppDatabase.getDatabase(app)
        // Snoring that is about 14 dB above the room, long before the change and after it
        val samples = TestSounds(380.0).snoring(10.0, 40.0, level = 44.0).speech(226.0, 236.0).snoring(320.0, 350.0, level = 44.0).samples()
        val strict = DetectionConfig(minLoudness = 24f)
        for ((before, after) in listOf(strict to DetectionConfig(), DetectionConfig() to strict)) {
            record(samples, config = before, changeAt = 260, changeTo = after, beforeRead = { if (it > 250 * 16_000) Thread.sleep(1) })
            assertEquals("What the dashboard said until then", 1, eventsBeforeStop)
            val session = db.sessionDao().getAllSessionsOnce().maxBy { it.id }
            val events = db.sessionDao().getEventsForSession(session.id)
            assertEquals(if (after == strict) 0 else 2, events.size)
            assertEquals(NightCounter.markOf(after), session.detectionSettings)
            assertEquals(events.sumOf { it.durationSeconds } / 60, session.totalSnoreMinutes, 0.05)
            begin += 5 * 3_600_000
        }
        assertEquals("The night whose settings are not in use any more is counted again too", 1, db.sessionDao().getAllSessionsOnce().map { it.detectionSettings }.distinct().size)
    }

    /** Somebody only talks for 20 seconds. That counts as time without snoring, so it can be seen. */
    @Test
    fun aMeasurementWithoutSnoringIsKeptHoweverShort(): Unit = runBlocking {
        val db = AppDatabase.getDatabase(app)
        val nights = SessionRecordingStore.directory(app)
        ClipStorage(app, db.snoreDao(), db.sessionDao()).setKeep(KeepRecordings.ALWAYS) // to the clean-up, the nights of this test are months ago
        for (mode in RecordingMode.entries) {
            SessionRecordingStore.deleteAll(nights)
            record(TestSounds(20.0).speech(5.0, 15.0).samples(), recording = mode)
            val session = db.sessionDao().getAllSessionsOnce().maxBy { it.id }
            val listed = History.of(emptyList(), listOf(session)).sessions.single()
            assertEquals("$mode", 20.0, NightEntry.of(session, emptyList()).single().let { (it as NightEntry.Quiet).seconds }, 1.0)
            assertEquals(session, listed.recorded)
            assertEquals("$mode", 0, NightStats.summarize(listOf(session)).single().score)
            assertTrue("$mode: the timeline shows what was heard", TraceCodec.decode(db.traceDao().get(session.id)!!.data)!!.points.isNotEmpty())

            val recordings = SessionRecordingStore.of(nights, session)
            assertEquals("$mode", if (mode == RecordingMode.NIGHTS) 1 else 0, recordings.size)
            for (recording in recordings) assertEquals(20_000.0, (recording.endTimeMillis - recording.startTimeMillis).toDouble(), 200.0)
        }
        assertEquals(0, db.snoreDao().getAllEvents().first().size)
    }

    @Test
    fun aLongEpisodeStaysOneEntryAlthoughItIsSavedAgainAndAgain(): Unit = runBlocking {
        record(TestSounds(250.0).snoring(5.0, 249.0).samples(), recording = RecordingMode.OFF)
        val event = AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().single()
        assertEquals(243.0, event.durationSeconds, 6.0)
        assertEquals("Nothing is recorded", emptyList<Any>(), SessionRecordingStore.list(directory))
        assertEquals(1, eventsBeforeStop)
    }

    @Test
    fun theFirstSnoreShowsUpAtOnce(): Unit = runBlocking {
        // Nobody has to wait for the end of the episode: the entry is there while the snoring goes on
        record(TestSounds(45.0).snoring(5.0, 44.0).samples(), beforeStop = {
            assertEquals(1, SnoreDetectionService.sessionEventCount.value)
            waitFor { runBlocking { AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().size } == 1 }
        })
        val event = AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().single()
        val part = event.soundIn(SessionRecordingStore.list(directory))!!.parts.single()
        assertEquals("No drafts are left", listOf(part.file), directory.walk().filter { it.isFile }.toList())
    }

    @Test
    fun withARepetitionOfTwoTheSecondSnoreIsCountedAndStoredAtOnce(): Unit = runBlocking {
        // The recording ends half a second after the second snore, so nothing could have waited for more
        record(TestSounds(25.9).snore(20.0).snore(24.0).samples(), config = DetectionConfig(minSeries = 2), beforeStop = {
            assertEquals(2, SnoreDetectionService.sessionSnoreCount.value)
            assertEquals(1, SnoreDetectionService.sessionEventCount.value)
            assertTrue(SnoreDetectionService.isCurrentlySnoring.value)
            waitFor { runBlocking { AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().size } == 1 }
        })
        assertEquals(2, AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().single().snoreCount)
    }

    @Test
    fun anEntryThatIsDeletedDuringItsEpisodeDoesNotComeBack(): Unit = runBlocking {
        val dao = AppDatabase.getDatabase(app).snoreDao()
        val snoring = TestSounds(100.0).snoring(10.0, 98.0).samples()
        val feed = snoring.size / 2
        var isDeleted = false
        record(snoring, beforeRead = { position ->
            if (!isDeleted && position > feed) runBlocking {
                waitFor { runBlocking { dao.getAllEvents().first().size } == 1 }
                dao.deleteEvents(listOf(dao.getAllEvents().first().single().id))
                isDeleted = true
            }
        })
        assertTrue(isDeleted)
        assertEquals(0, dao.getAllEvents().first().size)
    }

    @Test
    fun aNightGoesOnAfterTheMicrophoneFailed(): Unit = runBlocking {
        val samples = TestSounds(500.0).snoring(10.0, 60.0).snoring(300.0, 380.0).samples()
        record(samples, failAt = 70, outage = 200)
        val db = AppDatabase.getDatabase(app)
        val events = db.snoreDao().getAllEvents().first().sortedBy { it.timestamp }
        assertEquals("Snoring before and after", 2, events.size)
        assertEquals(start + 300_000.0, events[1].timestamp.toDouble(), 1000.0)

        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals("Still one session", 300 / 60.0, session.monitoredMinutes, 0.1)
        assertEquals(200 / 60.0, session.microphoneGapMinutes!!, 0.1)
        val gaps = TraceCodec.decode(db.traceDao().get(session.id)!!.data)!!.gaps()
        assertEquals(listOf(Gap.MICROPHONE), gaps.map { it.second })
        val report = db.errorLogDao().getAllLogs().first().single()
        assertTrue(report.message, "The microphone delivered no sound" in report.message)
    }

    @Test
    fun snoringThatIsInterruptedIsRecordedFromTheFirstSnoreOn(): Unit = runBlocking {
        // What was reported for beta 11: snoring, talking, snoring, and only the end of it could be heard
        val samples = TestSounds(90.0).snoring(10.0, 24.0).speech(26.0, 40.0).snoring(42.0, 60.0, level = 56.0).samples()
        record(samples)
        val event = AppDatabase.getDatabase(app).snoreDao().getAllEvents().first().single()
        val part = event.soundIn(SessionRecordingStore.list(directory))!!.parts.single()
        assertEquals(start + 9_000.0, part.startMillis.toDouble(), 300.0)
        assertEquals(53_000.0, (part.endMillis - part.startMillis).toDouble(), 3_000.0)
        assertEquals(53.0 * 16_000, samplesOf(part.file).size.toDouble(), 3.0 * 16_000)
    }

    @Test
    fun withAWholeNightTheEntriesAreHeardFromIt(): Unit = runBlocking {
        SessionRecordingStore.deleteAll(directory)
        val samples = TestSounds(150.0).snoring(10.0, 40.0).snoring(100.0, 140.0).samples()
        // Not so fast that the recorder has to leave something out
        record(samples, recording = RecordingMode.NIGHTS, beforeRead = { Thread.sleep(2) })
        // The files have their final names when the session is over
        val nights = SessionRecordingStore.list(directory)
        assertTrue("Nothing is recorded twice", nights.single().isWhole)
        assertTrue(nights.single().parts.all { "-" in it.file.name })
        val events = AppDatabase.getDatabase(app).snoreDao().getAllEvents().first()
        assertEquals(2, events.size)
        for (event in events) {
            val sound = event.soundIn(nights)!!
            assertEquals(event.timestamp - 1_000, sound.startMillis)
            assertEquals(event.timestamp + event.durationSeconds * 1000 + 1_000, sound.endMillis.toDouble(), 2.0)
        }
        SessionRecordingStore.deleteAll(directory)
    }

    @Test
    fun aWholeNightIsRecordedWithoutTheTimeInWhichTheMicrophoneFailed(): Unit = runBlocking {
        val samples = TestSounds(300.0).snoring(10.0, 30.0).samples()
        SessionRecordingStore.deleteAll(directory)
        record(samples, recording = RecordingMode.NIGHTS, failAt = 60, outage = 100)
        waitFor { SessionRecordingStore.list(directory).single().parts.all { "-" in it.file.name } }
        val (before, after) = SessionRecordingStore.list(directory).single().parts
        assertEquals(60.0, (before.endMillis - before.startMillis) / 1000.0, 0.2)
        assertEquals(start + 160_000.0, after.startMillis.toDouble(), 200.0)
        assertEquals("All that was heard", samples.size - 100 * 16_000.0, samplesOf(before.file).size + samplesOf(after.file).size.toDouble(), 3_000.0)
        SessionRecordingStore.deleteAll(directory)
    }

    @Test
    fun theRecordingOfTheNightCanBeSwitchedWhileMonitoring(): Unit = runBlocking {
        SessionRecordingStore.deleteAll(directory)
        // Not faster than ten times real time, so that the switch comes where it should
        record(TestSounds(80.0).samples(), switchNightAt = listOf(20, 40, 60), beforeRead = { Thread.sleep(5) })
        waitFor { SessionRecordingStore.list(directory).filter { it.isWhole }.let { all -> all.size == 2 && all.all { night -> night.parts.all { "-" in it.file.name } } } }
        val (second, first) = SessionRecordingStore.list(directory).filter { it.isWhole }.map { night -> night.parts.single().let { (it.startMillis - start) / 1000.0 to (it.endMillis - start) / 1000.0 } }
        assertEquals(20.0, first.first, 3.0)
        assertEquals(40.0, first.second, 3.0)
        assertEquals(60.0, second.first, 3.0)
        assertEquals("Until the end", 80.0, second.second, 1.0)
        SessionRecordingStore.deleteAll(directory)
    }

    @Test
    fun aSilencedMicrophoneIsNotAQuietNight(): Unit = runBlocking {
        val samples = TestSounds(300.0).snoring(10.0, 60.0).samples()
        samples.fill(0, 100 * 16_000, 250 * 16_000) // as if another app had taken the microphone
        record(samples)
        val session = AppDatabase.getDatabase(app).sessionDao().getAllSessionsOnce().single()
        assertEquals(150 / 60.0, session.microphoneGapMinutes!!, 0.05)
        assertEquals(150 / 60.0, session.monitoredMinutes, 0.05)
    }

    /** At first, after a pause, and when another app gives the microphone back. */
    @Test
    fun noStartOfTheMicrophoneIsASound(): Unit = runBlocking {
        // The app knows the hiss of the microphone from earlier nights. So it takes the noise for the room
        MicrophoneMemory.save(app, null, MicrophoneHiss(31.3f))
        val samples = TestSounds(120.0, room = 40.0).samples()
        for ((from, until) in listOf(0.0 to 0.2, 50.0 to 51.5, 70.0 to 90.0)) samples.fill(0, (from * 16_000).toInt(), (until * 16_000).toInt())
        record(samples, pauses = listOf(Pause(at = 20, seconds = 30, Gap.MEDIA)))
        val db = AppDatabase.getDatabase(app)
        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals(listOf(Gap.MEDIA, Gap.MICROPHONE), SessionGap.decode(session.gaps).map { it.reason })
        assertEquals(emptyList<Double>(), TraceCodec.decode(db.traceDao().get(session.id)!!.data)!!.points.map { (it.startMillis - session.startTime) / 1000.0 })
    }

    @Test
    fun aQuietNightHasASessionButNoEntries(): Unit = runBlocking {
        record(TestSounds(70.0).samples())
        val db = AppDatabase.getDatabase(app)
        assertTrue(db.snoreDao().getAllEvents().first().isEmpty())
        val session = db.sessionDao().getAllSessionsOnce().single()
        assertEquals(0, session.snoreEventCount)
        assertNotNull(session.backgroundDb)
    }
}

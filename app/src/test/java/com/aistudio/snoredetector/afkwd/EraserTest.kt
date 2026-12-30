package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.Deletion
import com.aistudio.snoredetector.afkwd.data.Eraser
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.Heard
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightPiece
import com.aistudio.snoredetector.afkwd.data.Note
import com.aistudio.snoredetector.afkwd.data.Selection
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SessionTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.ToDelete
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.merged
import com.aistudio.snoredetector.afkwd.data.withSummary
import com.aistudio.snoredetector.afkwd.data.without
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** "Deleting" in CONCEPT.md: whatever is chosen is gone everywhere, and nothing else is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EraserTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val directory = SessionRecordingStore.directory(app)
    private val active = ReflectionHelpers.getStaticField<MutableStateFlow<Long?>>(SnoreDetectionService::class.java, "_activeSessionId")
    private lateinit var db: AppDatabase
    private val eraser by lazy { Eraser(app, db) }
    private val start = 1_790_000_000_000L

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        prefs.edit().clear().commit()
        directory.deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        active.value = null
        directory.deleteRecursively()
        db.close()
        AppTestData.resetDatabase()
    }

    private fun snores(from: Int) = (0..7).map { TracePoint(start + (from + it * 4) * 1000L, 1f, 15f, 80f, 5, null) }

    /** Ten minutes with an episode from 100 to 129 and one from 300 to 329 seconds, and a sound in between. */
    private suspend fun session(at: Int = 0, isWhole: Boolean = true): Long {
        val from = start + at * 1000L
        val config = DetectionConfig()
        val id = db.sessionDao().insertSession(MonitoringSession(startTime = from, endTime = from + 600_000, monitoredMinutes = 10.0, detectionSettings = config.toSnapshotForTests()))
        val sounds = snores(at + 100) + TracePoint(from + 200_000, 2f, 9f, 20f, 1, Rejection.VOICE) + snores(at + 300)
        db.traceDao().save(SessionTrace(id, TraceCodec.encode(Trace(from, sounds, List(10) { 30f + it }))))
        for (second in listOf(100, 300)) db.snoreDao().insertEvent(SnoreEvent(timestamp = from + second * 1000, durationSeconds = 29.0, maxDb = 45f, sessionId = id))
        NightCounter(app, db).update()
        // Every second has its own number
        fun record(first: Int, last: Int) = PcmFile(SessionRecordingStore.newRecording(directory, from, isWhole), "${from + first * 1000}-${(last - first) * 1000}").run {
            for (second in first until last) write(ShortArray(16_000) { (at + second).toShort() })
        }
        if (isWhole) record(0, 600) else listOf(99 to 130, 299 to 330).forEach { (first, last) -> record(first, last) }
        return id
    }

    private fun DetectionConfig.toSnapshotForTests() = NightCounter.markOf(this).substringBefore(";rule")
    private suspend fun history() = History.of(db.snoreDao().getAllEventsOnce(), db.sessionDao().getAllSessionsOnce(), SessionRecordingStore.list(directory))
    private suspend fun night(): HistoryNight = history().nights.single()
    private suspend fun trace(id: Long) = TraceCodec.decode(db.traceDao().get(id)!!.data)!!
    private suspend fun delete(piece: NightPiece, how: Deletion) = eraser.delete(ToDelete.of(piece), how)

    /** For example "quiet 0-100", in seconds. */
    private suspend fun entries() = night().entries.map { entry ->
        val kind = when (entry) {
            is NightEntry.Snoring -> "snoring"
            is NightEntry.Quiet -> "quiet"
            is NightEntry.NotMonitored -> "${entry.reason}".lowercase()
        }
        "$kind ${(entry.startMillis - start) / 1000}-${(entry.endMillis - start) / 1000}"
    }

    /** The seconds that can still be heard, from the numbers in the files. */
    private fun heard(): Set<Int> = SessionRecordingStore.list(directory).flatMap { it.parts }.flatMapTo(HashSet()) { part ->
        val samples = part.file.samples()
        assertEquals("The name says how long it is", part.endMillis - part.startMillis, samples.size / 16L)
        assertEquals("And when it was", (part.startMillis - start) / 1000, samples.first().toLong())
        samples.toSet().map { it.toInt() }
    }

    private val before = listOf("quiet 0-100", "snoring 100-129", "quiet 129-300", "snoring 300-329", "quiet 329-600")

    @Test
    fun onlyTheRecordingOfTimeWithoutSnoring(): Unit = runBlocking {
        val id = session()
        assertEquals(before, entries())
        val session = db.sessionDao().getSession(id)
        val events = db.snoreDao().getAllEventsOnce()
        delete(NightPiece(night(), night().entries[2]), Deletion.RECORDING)
        assertEquals("The entries stay", before, entries())
        assertEquals(session, db.sessionDao().getSession(id))
        assertEquals(events, db.snoreDao().getAllEventsOnce())
        assertEquals("With everything that was measured", 17, trace(id).points.size)
        assertEquals((0..128).toSet() + (300..599), heard())
        val entries = night().entries.map { it as? NightEntry.Quiet }
        assertNotNull(entries[0]!!.sound)
        assertNull("Nobody can hear it any more", entries[2]!!.sound)
        assertNotNull(entries[4]!!.sound)
        assertEquals("The episodes still can be heard", 2, night().sounds.size)
        assertFalse("And this can't be deleted again", Deletion.RECORDING in ToDelete.of(NightPiece(night(), night().entries[2])).choices)
    }

    @Test
    fun timeWithoutSnoringWithItsRecording(): Unit = runBlocking {
        val id = session()
        val events = db.snoreDao().getAllEventsOnce()
        delete(NightPiece(night(), night().entries[2]), Deletion.ENTRY)
        assertEquals(listOf("quiet 0-100", "snoring 100-129", "deleted 129-300", "snoring 300-329", "quiet 329-600"), entries())
        assertEquals("The episodes are the same", events, db.snoreDao().getAllEventsOnce())
        assertEquals((0..128).toSet() + (300..599), heard())
        val session = db.sessionDao().getSession(id)!!
        assertEquals("This time doesn't count any more", (600 - 171) / 60.0, session.monitoredMinutes, 1e-9)
        assertEquals(58 / 60.0, session.totalSnoreMinutes, 1e-9)
        assertEquals(16, session.soundCount)
        assertTrue("Nothing is known about it", trace(id).points.none { it.startMillis in start + 130_000 until start + 300_000 })
        assertEquals("Nor how loud the room was in the minutes that are gone as a whole", listOf(30f, 31f, 32f, 4f, 4f, 35f, 36f, 37f, 38f, 39f), trace(id).roomDb)
    }

    @Test
    fun onlyTheRecordingOfAnEpisode(): Unit = runBlocking {
        for (isWhole in listOf(true, false)) {
            val id = session(isWhole = isWhole)
            val events = db.snoreDao().getAllEventsOnce()
            delete(NightPiece(night(), night().entries[1]), Deletion.RECORDING)
            assertEquals(before, entries())
            assertEquals(events, db.snoreDao().getAllEventsOnce())
            assertEquals("Its margin goes with it, if that is all there is", if (isWhole) (0..99).toSet() + (129..599) else (299..329).toSet(), heard())
            assertEquals(listOf(events.maxBy { it.timestamp }.id), night().sounds.keys.toList())
            eraser.delete(ToDelete(emptyList(), setOf(id)), Deletion.ENTRY)
        }
    }

    @Test
    fun anEpisodeWithItsRecording(): Unit = runBlocking {
        val id = session()
        delete(NightPiece(night(), night().entries[1]), Deletion.ENTRY)
        assertEquals(listOf("quiet 0-100", "deleted 100-129", "quiet 129-300", "snoring 300-329", "quiet 329-600"), entries())
        val session = db.sessionDao().getSession(id)!!
        assertEquals(listOf(1, 29 / 60.0, 571 / 60.0), listOf(session.snoreEventCount, session.totalSnoreMinutes, session.monitoredMinutes))
        assertEquals((0..99).toSet() + (129..599), heard())
        // It stays like this, whatever counts
        DetectionSettings.save(prefs, DetectionConfig(6f, 20f, 1))
        NightCounter(app, db).update()
        assertEquals("deleted 100-129", entries()[1])
        assertEquals(listOf("snoring 200-202", "snoring 300-329"), entries().filter { it.startsWith("snoring") })
    }

    @Test
    fun aFalseAlarmIsTimeWithoutSnoringAndNothingIsLost(): Unit = runBlocking {
        val id = session(isWhole = false)
        val recorded = heard()
        assertEquals(listOf(Deletion.RECORDING, Deletion.ENTRY, Deletion.FALSE_ALARM), ToDelete.of(NightPiece(night(), night().entries[1])).choices)
        assertEquals("Only an episode can be one", listOf(Deletion.ENTRY), ToDelete.of(NightPiece(night(), night().entries[2])).choices)
        delete(NightPiece(night(), night().entries[1]), Deletion.FALSE_ALARM)
        assertEquals(listOf("quiet 0-300", "snoring 300-329", "quiet 329-600"), entries())
        assertEquals(10.0, db.sessionDao().getSession(id)!!.monitoredMinutes, 0.0)
        assertEquals(recorded, heard())
        assertNotNull("It can still be heard", (night().entries[0] as NightEntry.Quiet).sound)
        DetectionSettings.save(prefs, DetectionConfig(6f, 20f, 1))
        NightCounter(app, db).update()
        assertEquals("The user knows better than any setting", listOf("snoring 200-202", "snoring 300-329"), entries().filter { it.startsWith("snoring") })
    }

    @Test
    fun aMarkedPartLeavesTheRestAsItWas(): Unit = runBlocking {
        val id = session()
        val (first, second) = db.snoreDao().getAllEventsOnce().sortedBy { it.timestamp }
        val part = start + 110_000..start + 150_000
        assertEquals(listOf(Deletion.RECORDING, Deletion.ENTRY), ToDelete.of(NightPiece(night(), part)).choices)
        delete(NightPiece(night(), part), Deletion.ENTRY)
        assertEquals("Up to the borders", listOf("quiet 0-100", "snoring 100-110", "deleted 110-150", "quiet 150-300", "snoring 300-329", "quiet 329-600"), entries())
        val (rest, untouched) = db.snoreDao().getAllEventsOnce().sortedBy { it.timestamp }
        assertEquals(second, untouched)
        assertEquals("It is still the same episode, with the snores that are left", first.id to 3, rest.id to rest.snoreCount)
        assertEquals((0..109).toSet() + (150..599), heard())
        // As soon as the night is counted again, it ends with its last snore
        DetectionSettings.save(prefs, DetectionConfig(maxBreak = 20))
        NightCounter(app, db).update()
        assertEquals(listOf("snoring 100-109", "deleted 110-150", "quiet 150-300"), entries().subList(1, 5).filterNot { it == "quiet 109-110" })
        assertEquals(2, db.sessionDao().getSession(id)!!.snoreEventCount)
    }

    @Test
    fun aPartInTheMiddleOfAnEpisodeMakesTwoOfIt(): Unit = runBlocking {
        session()
        delete(NightPiece(night(), start + 109_500..start + 119_500), Deletion.ENTRY)
        assertEquals(listOf("snoring 100-110", "deleted 110-120", "snoring 120-129"), entries().subList(1, 4))
        assertEquals(listOf(3, 3, 8), db.snoreDao().getAllEventsOnce().sortedBy { it.timestamp }.map { it.snoreCount })
        // Without a single snore, there is no snoring
        delete(NightPiece(night(), start + 100_500..start + 109_500), Deletion.ENTRY)
        assertEquals(listOf("quiet 0-101", "deleted 101-120", "snoring 120-129"), entries().subList(0, 3))
    }

    @Test
    fun whatIsDeletedNextToEachOtherIsOneTime(): Unit = runBlocking {
        val id = session()
        val session = db.sessionDao().getSession(id)!!
        db.sessionDao().updateSession(session.copy(gaps = SessionGap.encode(listOf(SessionGap(start + 140_000, start + 170_000, Gap.CALL)))).withSummary(db.sessionDao().getEventsForSession(id)))
        assertEquals(listOf("quiet 129-140", "call 140-170", "quiet 170-300"), entries().subList(2, 5))
        val night = night()
        eraser.delete(ToDelete.of(history(), Selection(events = setOf(night.events.first().id), quiet = setOf(night.entries[2].startMillis))), Deletion.ENTRY)
        assertEquals("The call is a reason of its own", listOf("quiet 0-100", "deleted 100-140", "call 140-170", "quiet 170-300"), entries().subList(0, 4))
        delete(NightPiece(night(), start + 130_000..start + 160_000), Deletion.ENTRY)
        assertEquals("What was marked is deleted, whatever it was", listOf("quiet 0-100", "deleted 100-160", "call 160-170", "quiet 170-300"), entries().subList(0, 4))
    }

    @Test
    fun notesGoWithTheTimeTheyAreAbout(): Unit = runBlocking {
        session()
        val quiet = night().entries[2]
        val times = listOf(night().entries[1], quiet).map(night()::exactTimes) + listOf(start + 400_000..start + 500_000)
        db.noteDao().insert(times.mapIndexed { i, time -> Note(startMillis = time.first, endMillis = time.last, text = listOf("loud", "talking about trains", "cat")[i]) })
        suspend fun notes() = db.noteDao().getAllOnce().map { it.text }
        delete(NightPiece(night(), quiet), Deletion.RECORDING)
        assertEquals("The entry stays with its note", listOf("loud", "talking about trains", "cat"), notes())
        delete(NightPiece(night(), quiet), Deletion.ENTRY)
        assertEquals(listOf("loud", "cat"), notes())
        delete(NightPiece(night(), night().entries[1]), Deletion.FALSE_ALARM)
        delete(NightPiece(night(), start + 390_000..start + 440_000), Deletion.ENTRY)
        assertEquals("Most of its time is still there", listOf("loud", "cat"), notes())
        delete(NightPiece(night(), start + 440_000..start + 460_000), Deletion.ENTRY)
        assertEquals(listOf("loud"), notes())
        eraser.delete(ToDelete.of(history(), Selection.all(history().nights, null)), Deletion.ENTRY)
        assertEquals(emptyList<String>(), notes())
    }

    @Test
    fun whatWasHeardFollowsFromWhatIsLeft(): Unit = runBlocking {
        val id = session()
        suspend fun heard() = night().entries.map { (it as? NightEntry.Quiet)?.heard }
        assertEquals(listOf(listOf(Heard.SILENCE), null, listOf(Heard.LIKE_A_VOICE), null, listOf(Heard.SILENCE)), heard())
        delete(NightPiece(night(), night().entries[1]), Deletion.FALSE_ALARM)
        assertEquals("Two times without snoring have become one", listOf(listOf(Heard.LIKE_A_VOICE), null, listOf(Heard.SILENCE)), heard())
        delete(NightPiece(night(), start + 190_000..start + 210_000), Deletion.ENTRY)
        assertEquals(listOf(listOf(Heard.SILENCE), null, listOf(Heard.SILENCE), null, listOf(Heard.SILENCE)), heard())
        assertTrue("LIKE_A_VOICE" !in db.sessionDao().getSession(id)!!.heard!!)
    }

    @Test
    fun aNightOfWhichNothingIsLeftDisappears(): Unit = runBlocking {
        val id = session()
        val other = session(at = 1_200)
        val night = night()
        assertEquals(2, night.sessions.size)
        eraser.delete(ToDelete.of(history(), Selection.of(null).toggle(night, night.sessions[0]).copy(sessions = emptySet())), Deletion.ENTRY)
        assertEquals("The night goes on after it", "deleted 0-600", entries().first())
        assertEquals("Everything that was monitored of it is gone", 0.0, db.sessionDao().getSession(id)!!.monitoredMinutes, 0.0)
        assertEquals((1_200..1_799).toSet(), heard())
        eraser.delete(ToDelete.of(NightPiece(night(), night().range)), Deletion.ENTRY)
        assertEquals(emptyList<HistoryNight>(), history().nights)
        assertEquals(emptyList<MonitoringSession>(), db.sessionDao().getAllSessionsOnce())
        assertNull(db.traceDao().get(other))
        assertEquals(emptySet<Int>(), heard())
    }

    @Test
    fun aWholeSessionDisappearsAsIfItHadNeverBeen(): Unit = runBlocking {
        val id = session()
        val other = session(at = 1_200)
        val what = ToDelete.of(history(), Selection.of(null).toggle(night(), night().sessions[0]))
        assertEquals(listOf(0, setOf(id), listOf(Deletion.RECORDING, Deletion.ENTRY)), listOf(what.entries, what.sessions, what.choices))
        eraser.delete(what, Deletion.RECORDING)
        assertEquals("At first only its recording", listOf(id, other), db.sessionDao().getAllSessionsOnce().map { it.id }.sorted())
        assertEquals(1, SessionRecordingStore.list(directory).size)
        eraser.delete(what, Deletion.ENTRY)
        assertEquals(listOf("quiet 1200-1300", "snoring 1300-1329"), entries().take(2))
        assertNull(db.traceDao().get(id))
    }

    @Test
    fun theNightThatIsGoingOnStays(): Unit = runBlocking {
        val id = session()
        active.value = id
        val night = night()
        assertTrue(night.entries.none { night.canDelete(it, running = id) })
        assertEquals(Selection(), Selection.all(listOf(night), running = id))
        eraser.delete(ToDelete(listOf(start..start + 200_000), setOf(id)), Deletion.ENTRY)
        assertEquals(before, entries())
        active.value = null
        assertEquals(before.size, Selection.all(listOf(night), running = null).let { it.events.size + it.quiet.size })
    }

    @Test
    fun episodesOfVersionOneHaveTheirOwnFile(): Unit = runBlocking {
        val files = listOf(File(app.filesDir, "a.wav"), File(app.filesDir, "b.wav")).onEach { it.writeBytes(ByteArray(32_044)) }
        val id = db.sessionDao().insertSession(MonitoringSession(startTime = start, endTime = start + 100_000, monitoredMinutes = 0.0, isBackfilled = true))
        for ((i, file) in files.withIndex()) db.snoreDao().insertEvent(SnoreEvent(timestamp = start + i * 50_000, durationSeconds = 5.0, maxDb = 60f, audioFilePath = file.path, sessionId = id))
        delete(NightPiece(night(), night().entries[0]), Deletion.RECORDING)
        assertEquals(listOf(false, true), files.map { it.exists() })
        assertEquals("The entry stays", listOf("snoring 0-5", "snoring 50-55"), entries())
        delete(NightPiece(night(), night().entries[0]), Deletion.ENTRY)
        assertEquals("Nobody knows what was around it", listOf("snoring 50-55"), entries())
        delete(NightPiece(night(), night().entries[0]), Deletion.ENTRY)
        assertEquals(0, history().nights.size)
        assertEquals(listOf(false, false), files.map { it.exists() })
    }

    /** The app can be ended at any moment, and nobody would notice a file that is still there. */
    @Test
    fun whatWasInterruptedIsFinishedAtTheNextStart(): Unit = runBlocking {
        val id = session()
        val copy = File(app.cacheDir, "copy").also { directory.copyRecursively(it, overwrite = true) }
        delete(NightPiece(night(), start + 110_000..start + 150_000), Deletion.ENTRY)
        directory.deleteRecursively()
        copy.copyRecursively(directory)
        assertEquals(600, heard().size)
        ClipStorage(app, db.snoreDao(), db.sessionDao()).cleanUp()
        assertEquals((0..109).toSet() + (150..599), heard())
        val files = SessionRecordingStore.list(directory).flatMap { it.parts }.map { it.file.name to it.file.lastModified() }
        ClipStorage(app, db.snoreDao(), db.sessionDao()).cleanUp()
        assertEquals("And not again", files, SessionRecordingStore.list(directory).flatMap { it.parts }.map { it.file.name to it.file.lastModified() })
        assertNotNull(db.sessionDao().getSession(id))
    }

    @Test
    fun timesAreJoinedAndTakenAway() {
        assertEquals(listOf(1L..5L, 7L..9L), listOf(7L..9L, 1L..3L, 2L..5L).merged())
        assertEquals(listOf(1L..9L), listOf(7L..9L, 1L..5L).merged(closeMillis = 2))
        assertEquals(listOf(0L..2L, 4L..6L, 8L..10L), (0L..10L).without(listOf(6L..8L, 2L..4L, 3L..4L, 20L..30L)))
        assertEquals(emptyList<LongRange>(), (0L..10L).without(listOf(-5L..20L)))
        assertEquals(listOf(0L..10L), (0L..10L).without(listOf(10L..20L)))
    }
}

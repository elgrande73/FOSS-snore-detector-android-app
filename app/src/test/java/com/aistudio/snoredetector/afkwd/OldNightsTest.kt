package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.Adts
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.audio.SoundReader
import com.aistudio.snoredetector.afkwd.audio.TrainedEar
import com.aistudio.snoredetector.afkwd.audio.Volume
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.OldNight
import com.aistudio.snoredetector.afkwd.data.OldNights
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.EarWindows
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.Yamnet
import com.aistudio.snoredetector.afkwd.schedule.OldNightsJob
import com.aistudio.snoredetector.afkwd.schedule.OldNightsProgress
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.EarController
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/** The network listens to nights that were recorded before it was there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OldNightsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val directory = SessionRecordingStore.directory(app)
    private val active = ReflectionHelpers.getStaticField<MutableStateFlow<Long?>>(SnoreDetectionService::class.java, "_activeSessionId")
    private val db get() = AppDatabase.getDatabase(app)
    private val nights get() = OldNights(app)
    private val start = RecordedNight.START

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        prefs.edit().clear().commit()
        directory.deleteRecursively()
        FakeNetwork.install(app)
    }

    @After
    fun tearDown() {
        active.value = null
        directory.deleteRecursively()
        FakeNetwork.forget(app)
        AppTestData.resetDatabase()
    }

    private val samples get() = RecordedNight.samples
    private val sounds get() = RecordedNight.sounds

    /** @param parts in seconds, what was recorded of it */
    private fun night(parts: List<Pair<Int, Int>> = listOf(0 to 120, 120 to 240), isWhole: Boolean = true, later: Long = 0): Long = RecordedNight.save(start + later, parts, isWhole)

    private fun points(id: Long): List<TracePoint> = runBlocking { TraceCodec.decode(db.traceDao().get(id)!!.data)!!.points }
    private fun session(id: Long) = runBlocking { db.sessionDao().getSession(id)!! }
    private fun problems() = runBlocking { db.errorLogDao().getAllLogs().first().map { it.message } }

    @Test
    fun aNightIsHeardAsItWouldHaveBeenAtOnce(): Unit = runBlocking {
        val id = night()
        DetectionSettings.save(prefs, DetectionConfig(listener = Listener.TRAINED_EAR))
        NightCounter(app).update()
        val before = session(id)
        assertEquals("Until then, Classic judges it", false, before.isHeardByNetwork)

        val found = nights.find().single()
        assertEquals(id, found.session.id)
        assertTrue("Every sound, and the reading: ${found.work} for ${sounds.size}", found.work in sounds.size + 100..3 * sounds.size + 120)
        val progress = ArrayList<Int>()
        nights.listenTo(found, FakeNetwork(), onProgress = progress::add)
        assertTrue("$progress", progress.last() == 0 && OldNight.workFor(found.unheardIn(found.parts[1])) in progress && progress == progress.sortedDescending())

        // Here, the night goes by much faster than a network on another thread could answer
        val network = FakeNetwork()
        val live = RecordedNight.listen { windows -> CompletableFuture.completedFuture(Yamnet.hearing(TrainedEar.highest(network, windows))) }.sounds
        val now = points(id)
        assertEquals(live.map { it.startMillis / 100 }, now.map { it.startMillis / 100 })
        val across = now.count { it.hearing == null }
        assertTrue("One sound can lie across two files: $across", across <= 1)
        for ((sound, point) in live zip now) if (point.hearing != null) assertTrue("${sound.startMillis - start}: ${sound.hearing}, ${point.hearing}", abs(sound.hearing!!.likeness - point.hearing!!.likeness) <= 3)
        assertEquals("What Classic said stays", sounds.map { it.classic }, now.map { it.classic })

        val after = session(id)
        assertTrue("From now on it is a night like any other", after.isHeardByNetwork)
        assertTrue("With more snoring: ${before.totalSnoreMinutes}, ${after.totalSnoreMinutes}", before.totalSnoreMinutes > 1 && after.totalSnoreMinutes > before.totalSnoreMinutes + 0.3)
        assertEquals(emptyList<Any>(), nights.find())
        assertEquals(emptyList<String>(), problems())

        DetectionSettings.save(prefs, DetectionConfig())
        NightCounter(app).update()
        assertEquals("And Classic still finds what it found", before.totalSnoreMinutes, session(id).totalSnoreMinutes, 0.0)
    }

    @Test
    fun onlyNightsThatWereRecordedAsAWholeAreOffered(): Unit = runBlocking {
        val day = 86_400_000L
        night(isWhole = false)
        night(parts = listOf(0 to 120), later = day)
        night(parts = emptyList(), later = 2 * day)
        val running = night(later = 3 * day)
        val older = night(later = 4 * day)
        val newer = night(later = 5 * day)
        active.value = running
        assertEquals("Newest first", listOf(newer, older), nights.find().map { it.session.id })
        active.value = null
        assertEquals(listOf(newer, older, running), nights.find().map { it.session.id })
    }

    /** Android can stop the job at any time, for example when the phone is unplugged. */
    @Test
    fun whatIsDoneStaysDone(): Unit = runBlocking {
        val id = night()
        val all = nights.find().single()
        val sounds2 = all.unheardIn(all.parts[1])
        val network = FakeNetwork()
        val job = async(Dispatchers.Default) { nights.listenTo(all, network) { if (it == OldNight.workFor(sounds2)) coroutineContext.cancel() } }
        try {
            job.await()
            error("It goes on")
        } catch (_: CancellationException) {
        }
        val heard = points(id).filter { it.hearing != null }
        assertTrue("${heard.size} of ${sounds.size}", heard.isNotEmpty() && heard.size < sounds.size && heard.all { it.startMillis < start + 120_000 })
        assertEquals("Half a night is judged by Classic", false, session(id).isHeardByNetwork)
        val rest = nights.find().single()
        assertEquals("What was told is what is left", OldNight.workFor(sounds2), rest.work)
        assertTrue("${rest.work} of ${all.work}", rest.work in 60 until all.work - 60)
        // Other settings in between don't forget it
        DetectionSettings.save(prefs, DetectionConfig(minLikeness = 40f, listener = Listener.TOGETHER))
        NightCounter(app).update()
        assertEquals(rest.work, nights.find().single().work)
        val second = FakeNetwork()
        nights.listenTo(nights.find().single(), second) {}
        assertEquals("Only the second part", rest.work - (sounds2.last().endMillis - sounds2.first().startMillis) / 2_000, second.windows.toLong())
        assertTrue(session(id).isHeardByNetwork)
    }

    @Test
    fun aNightThatCannotBeHeardIsNotTriedAgainAndAgain(): Unit = runBlocking {
        val broken = night()
        val fine = night(later = -86_400_000)
        // Nothing in a bedroom sounds like this
        val network = FakeNetwork { if (it.all { value -> abs(value) == abs(it[0]) }) error("cannot listen to this") else FakeNetwork.snoringIfLoud(it) }
        val part = directory.walk().first { it.name.startsWith("${start + 120_000}") }
        part.delete()
        PcmFile(part.parentFile!!, part.nameWithoutExtension).write(ShortArray(120 * 16_000) { if (it / 4_000 % 2 == 0) 32_000 else -32_000 })
        for (night in nights.find()) OldNights(app, pausesMillis = listOf(1, 1)).listenTo(night, network) {}
        assertEquals("The first half was heard", true, points(broken).any { it.hearing != null })
        assertEquals(false, session(broken).isHeardByNetwork)
        assertEquals(true, session(fine).isHeardByNetwork)
        assertEquals(emptyList<Any>(), nights.find())
        db.errorLogDao().getAllLogs().first { it.isNotEmpty() }
        assertEquals("Once", listOf("The AI could not listen to an older night."), problems())
        // Whoever removes the model and loads it again can try once more
        FakeNetwork.install(app.also { EarModel(it).remove() })
        assertEquals(listOf(broken), nights.find().map { it.session.id })
    }

    /** On a slow phone, Android stops the job long before a night is done. So little can be lost, however often that happens. */
    @Test
    fun itMakesNoDifferenceHowOftenItIsInterrupted(): Unit = runBlocking {
        val once = night()
        val often = night(later = 86_400_000)
        nights.listenTo(nights.find().last(), FakeNetwork()) {}
        val steps = ArrayList<Int>()
        OldNights(app, stepMillis = 0).listenTo(nights.find().single(), FakeNetwork()) {
            steps += it
            assertEquals("Whoever begins again now has as much to do as was told", it, runBlocking { nights.find().single().work })
        }
        assertEquals("Stored after every sound", points(often).count { it.hearing != null }, steps.distinct().size)
        assertEquals(points(once).map { it.hearing }, points(often).map { it.hearing })
        assertEquals(session(once).totalSnoreMinutes, session(often).totalSnoreMinutes, 0.0)
    }

    /** For example because another app needs the decoder. */
    @Test
    fun whatFailsForAMomentIsTriedAgain(): Unit = runBlocking {
        val id = night()
        var windows = 0
        val network = FakeNetwork { if (++windows in listOf(3, 4, 30)) error("not now") else FakeNetwork.snoringIfLoud(it) }
        OldNights(app, stepMillis = 0, pausesMillis = listOf(1, 1)).listenTo(nights.find().single(), network) {}
        assertTrue(session(id).isHeardByNetwork)
        assertTrue(points(id).count { it.hearing == null } <= 1)
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun nightsThatAreDeletedMeanwhileStayAway(): Unit = runBlocking {
        val id = night()
        val found = nights.find().single()
        db.sessionDao().deleteSessionById(id)
        db.traceDao().deleteOrphans()
        nights.listenTo(found, FakeNetwork()) {}
        directory.deleteRecursively()
        nights.listenTo(found, FakeNetwork()) {}
        assertEquals(0, db.sessionDao().getAllSessionsOnce().size)
        assertNull(db.traceDao().get(id))
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun theJobListensToAllOfThemWhileThePhoneIsCharging(): Unit = runBlocking {
        val ids = listOf(night(), night(later = 86_400_000))
        OldNightsJob.start(app)
        val job = (app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).allPendingJobs.single()
        assertTrue(job.isRequireCharging && job.isPersisted)
        assertTrue(OldNightsJob.isPlanned(app))
        val told = ArrayList<OldNightsProgress>()
        val teller = async(Dispatchers.Default) { OldNightsJob.progress.collect { progress -> progress?.let { told += it } } }
        assertTrue("Nothing is left", OldNightsJob.listenToAll(app))
        teller.cancel()
        assertTrue(ids.all { session(it).isHeardByNetwork })
        assertTrue("$told", told.isNotEmpty() && told.all { it.nights in 1..2 } && told.map { it.percent } == told.map { it.percent }.sorted())
        assertTrue("After such a short time, nobody can say how long it takes", told.all { it.minutesLeft == null })
        OldNightsJob.stop(app)
        assertEquals(false, OldNightsJob.isPlanned(app))
    }

    /** Android can stop a job after ten minutes, and lets those wait that it has stopped. So it ends by itself before that. */
    @Test
    fun whatIsLeftGoesOnFromWhereItWas(): Unit = runBlocking {
        night()
        night(later = 86_400_000)
        val model = EarModel(app)
        model.wantsOldNights = true
        val all = nights.find().sumOf { it.work }
        assertEquals("No time for anything", false, OldNightsJob.listenToAll(app, untilNanos = System.nanoTime()))
        assertTrue("The user still wants it", model.wantsOldNights)
        assertEquals(all, model.allWork(nights.find().sumOf { it.work }))
        // Until the first of the two nights is done
        nights.listenTo(nights.find().first(), FakeNetwork()) {}
        val left = nights.find().sumOf { it.work }
        assertEquals("The percentage counts everything that there was", (100 * (1 - left / all.toFloat())).toInt(), OldNightsJob.percentDone(left, model.allWork(left)))
        assertTrue("$left of $all", OldNightsJob.percentDone(left, model.allWork(left)) in 40..60)
        assertEquals("With what was measured", 12, OldNightsJob.minutesFor(115, 10f))
        assertTrue(OldNightsJob.listenToAll(app))
        assertEquals("Then nobody has to wait for anything any more", false, model.wantsOldNights)
        assertEquals("And the next ones begin at zero", 0, OldNightsJob.percentDone(50, model.allWork(50)))
    }

    /** Android starts the next one before the service of the last one is gone, and tells the last one to stop, although that has just ended. */
    @Test
    fun theNextJobWorksInTheSameService(): Unit = runBlocking {
        val id = night()
        val service = Robolectric.buildService(OldNightsJob::class.java).create()
        val params = Shadow.newInstanceOf(JobParameters::class.java)
        assertTrue(service.get().onStartJob(params))
        assertTrue("If Android stops it, it goes on later", service.get().onStopJob(params))
        assertTrue(service.get().onStartJob(params))
        withTimeout(30_000) { while (!session(id).isHeardByNetwork) delay(20) }
        service.destroy()
    }

    /** "Force stop" also takes the job away. */
    @Test
    fun openingTheAppStartsWhatAndroidHasForgotten(): Unit = runBlocking {
        night()
        val scope = CoroutineScope(Dispatchers.Default)
        EarController(app, scope)
        assertEquals("Nobody has asked for it", false, OldNightsJob.isPlanned(app))
        EarController(app, scope).listenToOldNights()
        OldNightsJob.stop(app)
        val opened = EarController(app, scope)
        assertTrue(OldNightsJob.isPlanned(app))
        val plan = opened.oldNights.first { it != null }!!
        assertEquals(listOf(true, 0, null), listOf(plan.isPlanned, plan.percent, plan.minutesLeft))
        opened.stopListening()
        assertEquals(false, OldNightsJob.isPlanned(app))
        EarController(app, scope)
        assertEquals("Whoever stops it means it", false, OldNightsJob.isPlanned(app))
        scope.cancel()
    }

    /** The night that is going on can't wait, and the older ones can. */
    @Test
    fun soundsOfThisNightComeFirst() {
        val isHeard = CountDownLatch(1)
        val live = TrainedEar({ FakeNetwork { isHeard.await(); FakeNetwork.snoringIfLoud(it) } }) {}
        val answer = live.listen(listOf(FloatArray(EarWindows.SIZE)))
        val old = CompletableFuture.runAsync { TrainedEar.letLiveSoundsGoFirst() }
        Thread.sleep(200)
        assertEquals("It waits", false, old.isDone)
        isHeard.countDown()
        old.get(10, TimeUnit.SECONDS)
        assertTrue(answer.isDone)
        live.close()
    }

    @Test
    fun withoutTheModelNothingHappens(): Unit = runBlocking {
        val id = night()
        EarModel(app).remove()
        OldNightsJob.listenToAll(app)
        assertEquals(false, session(id).isHeardByNetwork)
        assertEquals(1, nights.find().size)
    }

    /** For whoever plays it later, see [Volume]. */
    @Test
    fun theEncoderNotesHowLoudEveryBlockIs() {
        AppTestData.useRealBlocks()
        val folder = File(app.cacheDir, "levels").apply { deleteRecursively() }
        // A value whose first byte could begin a block of AAC. The pieces don't fit to the blocks, so two more come back than are full
        val file = SoundFile.create(folder, "sound").apply { repeat(20) { write(ShortArray(3_000) { 0x0A05 }) }; close() }
        val levels = Adts.levels(file.file)
        assertEquals("aac", file.file.extension)
        assertEquals(List(60) { -22.125f }, levels.toList())
    }

    /** What a decoder gives back comes in pieces of any size. */
    @Test
    fun aRecordingIsReadFromAnyMomentOn() {
        val file = File(app.cacheDir, "read").apply { deleteRecursively() }
        val written = ShortArray(100_001) { (it * 31).toShort() }
        val wav = PcmFile(file, "sound").apply { write(written) }.file
        AppTestData.useRealBlocks()
        val aac = SoundFile.create(file, "sound").apply { for (from in written.indices step 3072) write(written.copyOfRange(from, minOf(from + 3072, written.size))); close() }.file
        assertEquals("aac", aac.extension)
        for (recording in listOf(wav, aac)) for (fromMillis in listOf(-500L, 0L, 1_000L, 3_333L, 6_200L)) {
            val read = ArrayList<Short>()
            var start = -1L
            SoundReader.read(recording, fromMillis) { samples, count, position ->
                if (start < 0) start = position
                assertEquals("Without a gap", start + read.size, position)
                read += samples.take(count)
                true
            }
            val from = maxOf(0, fromMillis) * 16
            assertTrue("${recording.name} from $from: $start", start in from - 5 * 1024..from)
            assertEquals(written.drop(start.toInt()).take(read.size), read)
            assertTrue("To the end: ${start + read.size}", start + read.size > written.size - 1024)
        }
        var pieces = 0
        SoundReader.read(wav) { _, _, _ -> ++pieces < 3 }
        assertEquals("As soon as nobody wants more, it ends", 3, pieces)
        SoundReader.read(wav, fromMillis = 60_000) { _, _, _ -> error("There is nothing") }
    }

    /** What the settings say about the nights so far. Every night is in one of the three groups, also one with several sessions. */
    @Test
    fun theSurveyCountsEveryNightOnce(): Unit = runBlocking {
        val day = 24 * 3_600_000L
        suspend fun survey() = nights.survey().let { listOf(it.heard, it.waiting, it.left) }
        assertEquals(listOf(0, 0, 0), survey())
        night(parts = emptyList())
        night(parts = RecordedNight.episodes, isWhole = false, later = day)
        val whole = night(later = 2 * day)
        // Two sessions of the same night: a short test, and later the night
        night(parts = emptyList(), later = 3 * day)
        val second = night(later = 3 * day + 20 * 60_000)
        assertEquals(listOf(0, 2, 2), survey())
        assertEquals(listOf(second, whole), nights.find().map { it.session.id })

        nights.listenTo(nights.find().first(), FakeNetwork()) {}
        assertEquals("It has heard a part of that night", listOf(1, 1, 2), survey())
        nights.listenTo(nights.find().single(), FakeNetwork()) {}
        assertEquals(listOf(2, 0, 2), survey())
        // Whoever only tried it in a quiet room has no night to judge
        db.sessionDao().insertSession(session(whole).copy(id = 0, startTime = start + 9 * day, endTime = start + 9 * day + 120_000, soundCount = 0))
        assertEquals(listOf(2, 0, 2), survey())
        // One that is still going on is no night so far
        active.value = whole
        assertEquals(listOf(1, 0, 2), survey())
    }
}

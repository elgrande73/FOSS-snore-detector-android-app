package com.aistudio.snoredetector.afkwd

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.TrainedEar
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.EarProblem
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.dsp.EarWindows
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The file with the network, and the thread on which it listens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EarModelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val model = EarModel(app)

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        FakeNetwork.prepare()
    }

    @After
    fun tearDown() {
        FakeNetwork.forget(app)
        AppTestData.resetDatabase()
    }

    @Test
    fun theRightFileIsTriedOutAndKept() {
        assertEquals(EarState.Missing, model.state())
        assertNull(model.open())
        FakeNetwork.offer(app)
        assertNull(model.install(FakeNetwork.CHOSEN))
        val ready = EarModel(app).state() as EarState.Ready
        assertTrue("$ready", ready.windowMillis > 0 && ready.windowMillis < 50)
        assertEquals("Nothing else is left", listOf("yamnet.tflite"), FakeNetwork.files(app))
        model.open()!!.close()
        model.remove()
        assertEquals(EarState.Missing, EarModel(app).state())
        assertEquals(emptyList<String>(), FakeNetwork.files(app))
    }

    @Test
    fun anotherFileIsRefused() {
        val files = mapOf(
            "Another one" to ByteArray(5_000).inputStream(), "Only the beginning" to ByteArray(4_999) { (it * 7).toByte() }.inputStream(), "Nothing" to ByteArray(0).inputStream(),
            "Endless" to object : InputStream() {
                override fun read() = 1
            }
        )
        for ((name, file) in files) {
            FakeNetwork.offer(app, file)
            assertEquals(name, EarProblem.WRONG_FILE, model.install(FakeNetwork.CHOSEN))
            assertEquals(name, emptyList<String>(), FakeNetwork.files(app))
        }
        FakeNetwork.offer(app, object : InputStream() {
            override fun read() = throw IOException("The card was taken out")
        })
        assertEquals(EarProblem.NOT_READ, model.install(FakeNetwork.CHOSEN))
        assertEquals(EarState.Missing, model.state())
    }

    @Test
    fun aNetworkThatDoesNotWorkIsRefused() {
        for (problem in listOf(IllegalArgumentException("not a model"), UnsatisfiedLinkError("no library"), OutOfMemoryError())) {
            FakeNetwork.prepare { throw problem }
            FakeNetwork.offer(app)
            assertEquals("$problem", EarProblem.NOT_WORKING, model.install(FakeNetwork.CHOSEN))
        }
        FakeNetwork.prepare { FakeNetwork { error("fails while listening") } }
        FakeNetwork.offer(app)
        assertEquals(EarProblem.NOT_WORKING, model.install(FakeNetwork.CHOSEN))
        assertEquals(EarState.Missing, model.state())
    }

    @Test
    fun aPhoneThatIsMuchTooSlowSaysSoSoon() {
        val network = FakeNetwork { Thread.sleep(810); emptyMap() }
        FakeNetwork.prepare { network }
        FakeNetwork.offer(app)
        assertEquals(EarProblem.TOO_SLOW, model.install(FakeNetwork.CHOSEN))
        assertTrue("${network.windows}", network.windows <= 4 && network.isClosed)
    }

    @Test
    fun aPhoneWithoutTheLibraryIsNotAskedForAFile() {
        EarModel.isSupported = { false }
        assertEquals(EarState.Unsupported, model.state())
    }

    @Test
    fun theCostsAreForAWholeNight() {
        assertEquals("A phone of 2021", 4, EarState.Ready(12.3f).minutesPerNight)
        assertTrue(EarState.Ready(12.3f).batteryPercentPerNight < 1)
        assertEquals("An old one", 59, EarState.Ready(200f).minutesPerNight)
        assertEquals(6.6f, EarState.Ready(200f).batteryPercentPerNight, 0.1f)
        assertEquals("Never nothing", 1, EarState.Ready(0.1f).minutes(1))
    }

    private val window = listOf(FloatArray(EarWindows.SIZE) { 0.1f })

    @Test
    fun theHighestScoreOfAllWindowsCounts() {
        var number = 0
        val ear = TrainedEar({ FakeNetwork { if (number++ == 0) mapOf(FakeNetwork.SNORING to 0.0625f, FakeNetwork.TALKING to 0.9f) else mapOf(FakeNetwork.SNORING to 0.3f) } }) { throw it }
        val hearing = ear.listen(window + window).get()!!
        assertEquals(74, hearing.likeness)
        assertEquals("TALKING", hearing.word?.name)
        assertNull("There was not enough sound", ear.listen(emptyList()).get())
        ear.close()
        assertNull("It is over", ear.listen(window).get())
    }

    @Test
    fun aNetworkThatFailsIsNotAskedAgain() {
        val failures = ArrayList<Throwable>()
        var windows = 0
        val network = FakeNetwork { if (++windows == 3) error("broken") else mapOf(FakeNetwork.SNORING to 1f) }
        val ear = TrainedEar({ network }, onFailure = failures::add)
        assertEquals(listOf(100, 100, null, null, null), List(5) { ear.listen(window).get()?.likeness })
        assertEquals(3, windows)
        assertEquals(listOf("broken"), failures.map { it.message })
        ear.close()

        // It can also fail before it has heard anything. Then the night says why
        FakeNetwork.install(app)
        EarModel.openNetwork = { throw UnsatisfiedLinkError("another processor") }
        model.open()!!.use { deaf -> assertEquals(listOf(null, null), List(2) { deaf.listen(window).get() }) }
        val log = AppDatabase.getDatabase(app).errorLogDao()
        val problem = runBlocking { log.getAllLogs().first { it.isNotEmpty() }.single() }
        assertEquals("The AI stopped working. Since then, Classic has judged alone.", problem.message)
        assertTrue(problem.diagnosticDetails.contains("another processor"))
    }

    @Test
    fun aPhoneThatCannotKeepUpLeavesTheRestToClassic() {
        val isBusy = CountDownLatch(1)
        val ear = TrainedEar({ FakeNetwork { isBusy.await(10, TimeUnit.SECONDS); mapOf(FakeNetwork.SNORING to 1f) } }) { throw it }
        val answers = List(30) { ear.listen(window) }
        assertEquals("These don't wait in line", 10, answers.count { it.isDone })
        isBusy.countDown()
        assertEquals(List(20) { 100 } + List(10) { null }, answers.map { it.get()?.likeness })
        assertEquals("Afterwards it listens again", 100, ear.listen(window).get()?.likeness)
        ear.close()
    }

    /** Otherwise it would be behind for the rest of the night, and every answer would come too late. */
    @Test
    fun aPhoneThatIsTooSlowLeavesSomeSoundsOut() {
        val network = FakeNetwork { Thread.sleep(100); mapOf(FakeNetwork.SNORING to 1f) }
        val ear = TrainedEar({ network }, startsWithinMillis = 250) { throw it }
        val heard = List(10) { ear.listen(window) }.map { it.get()?.likeness }
        assertTrue("$heard", heard.first() == 100 && heard.last() == null && heard.count { it == 100 } in 1..3)
        assertEquals("The next one gets its answer", 100, ear.listen(window).get()?.likeness)
        ear.close()
    }

    /** Whoever has waited for too long goes on without an answer. That must not count as a question for the rest of the night. */
    @Test
    fun questionsThatNobodyWaitsForBlockNothing() {
        val isBusy = CountDownLatch(1)
        val network = FakeNetwork { isBusy.await(10, TimeUnit.SECONDS); mapOf(FakeNetwork.SNORING to 1f) }
        val ear = TrainedEar({ network }) { throw it }
        List(30) { ear.listen(window) }.forEach { it.cancel(false) }
        val answer = ear.listen(window)
        assertFalse("It waits in line like any other", answer.isDone)
        isBusy.countDown()
        assertEquals(100, answer.get()?.likeness)
        assertTrue("The others are left out, except for the one that it was listening to: ${network.windows}", network.windows <= 2)
        // Older nights go on as well
        CompletableFuture.runAsync { TrainedEar.letLiveSoundsGoFirst() }.get(10, TimeUnit.SECONDS)
        ear.close()
    }
}

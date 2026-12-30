package com.aistudio.snoredetector.afkwd.schedule

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.Network
import com.aistudio.snoredetector.afkwd.audio.lowPriorityThread
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.ErrorLogger
import com.aistudio.snoredetector.afkwd.data.OldNight
import com.aistudio.snoredetector.afkwd.data.OldNights
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * How far the network is with all older nights, while it listens to them.
 *
 * @property nights how many are left, with the one it is listening to
 * @property percent of all the work that is done
 * @property minutesLeft null until it is known how fast this phone is with it
 */
data class OldNightsProgress(val nights: Int, val percent: Int, val minutesLeft: Int?)

/**
 * Lets the network listen to older nights while the phone is charging. Android can stop this at any time, for example
 * when the phone is unplugged, and it goes on later. See [OldNights], and "Listening to older nights" in CONCEPT.md.
 */
class OldNightsJob : JobService() {
    // Monitoring can go on at the same time
    private val dispatcher = Executors.newSingleThreadExecutor { lowPriorityThread("OldNights", it) }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            var isDone = true
            try {
                isDone = listenToAll(applicationContext, untilNanos = System.nanoTime() + SLOT_NANOS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e)
            } catch (e: LinkageError) {
                report(e)
            }
            jobFinished(params, false)
            // As a new one, because Android lets a job wait longer and longer that has to begin again too often
            if (!isDone) start(applicationContext)
        }
        return true
    }

    private fun report(e: Throwable) =
        ErrorLogger.log(applicationContext, "OLD_NIGHTS_FAILED", getString(R.string.old_nights_failed), e, component = "OldNightsJob")

    /**
     * Only ends what is going on. Android can start the next job in the same service, and it also stops one that has just
     * ended by itself.
     *
     * @return that it goes on as soon as it can
     */
    override fun onStopJob(params: JobParameters): Boolean {
        scope.coroutineContext.cancelChildren()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        dispatcher.close()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 4202

        /** Android can stop a job after ten minutes, and has done that with every one until Android 11. */
        private const val SLOT_NANOS = 8 * 60_000_000_000L

        /** Before that, the first sounds say too little about all the others. */
        private const val LONG_ENOUGH_NANOS = 60_000_000_000L
        private val _progress = MutableStateFlow<OldNightsProgress?>(null)

        /** Null while nothing happens, also while it waits for the charger. */
        val progress = _progress.asStateFlow()

        private fun scheduler(context: Context) = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler

        fun start(context: Context) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, OldNightsJob::class.java))
                .setRequiresCharging(true)
                .setBackoffCriteria(TimeUnit.SECONDS.toMillis(30), JobInfo.BACKOFF_POLICY_LINEAR)
                .setPersisted(true)
                .build()
            scheduler(context).schedule(job)
        }

        fun stop(context: Context) = scheduler(context).cancel(JOB_ID)

        /** Whether it is going on, or waits for the charger. */
        fun isPlanned(context: Context): Boolean = scheduler(context).allPendingJobs.any { it.id == JOB_ID }

        /** @return whether nothing is left to do */
        internal suspend fun listenToAll(context: Context, untilNanos: Long = Long.MAX_VALUE): Boolean {
            val model = EarModel(context)
            val nights = OldNights(context)
            val found = nights.find()
            val all = model.allWork(found.sumOf { it.work })
            val isDone = found.isEmpty() || model.openNetwork()?.use { network -> listenTo(found, all, nights, network, model, untilNanos) } ?: true
            if (isDone) model.wantsOldNights = false
            return isDone
        }

        private suspend fun listenTo(found: List<OldNight>, all: Int, nights: OldNights, network: Network, model: EarModel, untilNanos: Long): Boolean {
            val start = System.nanoTime()
            val before = found.sumOf { it.work }
            try {
                for ((index, night) in found.withIndex()) {
                    val rest = found.drop(index + 1).sumOf { it.work }
                    fun tell(leftOfNight: Int) {
                        val left = rest + leftOfNight
                        val passed = System.nanoTime() - start
                        if (passed >= LONG_ENOUGH_NANOS && left < before) model.workPerMinute = (before - left) / (passed / 60_000_000_000f)
                        _progress.value = OldNightsProgress(found.size - index, percentDone(left, all), minutesFor(left, model.workPerMinute))
                    }
                    tell(night.work)
                    if (!nights.listenTo(night, network, isOver = { System.nanoTime() >= untilNanos }, onProgress = ::tell)) return false
                }
                return true
            } finally {
                _progress.value = null
            }
        }

        fun percentDone(left: Int, all: Int): Int = if (all <= 0) 0 else (100 * (1 - left / all.toFloat())).toInt().coerceIn(0, 100)

        fun minutesFor(work: Int, perMinute: Float?): Int? = perMinute?.let { ceil(work / it).toInt() }
    }
}

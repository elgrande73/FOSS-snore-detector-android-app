package com.aistudio.snoredetector.afkwd.schedule

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.lowPriorityThread
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.ErrorLogger
import com.aistudio.snoredetector.afkwd.data.OldNights
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** @property night which one the network is listening to, from 1 on, @property done how much of it, from 0 to 1 */
data class OldNightsProgress(val night: Int, val nights: Int, val done: Float)

/**
 * Lets the network listen to older nights while the phone is charging. Android can stop this at any time, for example
 * when the phone is unplugged, and it goes on later. See [OldNights].
 */
class OldNightsJob : JobService() {
    // Monitoring can go on at the same time
    private val dispatcher = Executors.newSingleThreadExecutor { lowPriorityThread("OldNights", it) }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            try {
                listenToAll(applicationContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e)
            } catch (e: LinkageError) {
                report(e)
            }
            jobFinished(params, false)
        }
        return true
    }

    private fun report(e: Throwable) =
        ErrorLogger.log(applicationContext, "OLD_NIGHTS_FAILED", getString(R.string.old_nights_failed), e, component = "OldNightsJob")

    /** @return that it goes on as soon as it can */
    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        dispatcher.close()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 4202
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

        internal suspend fun listenToAll(context: Context) {
            val nights = OldNights(context)
            val found = nights.find()
            if (found.isEmpty()) return
            EarModel(context).openNetwork()?.use { network ->
                try {
                    for ((index, night) in found.withIndex()) {
                        fun tell(done: Float) {
                            _progress.value = OldNightsProgress(index + 1, found.size, done)
                        }
                        tell(0f)
                        nights.listenTo(night, network, ::tell)
                    }
                } finally {
                    _progress.value = null
                }
            }
        }
    }
}

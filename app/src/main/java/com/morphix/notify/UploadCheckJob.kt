package com.morphix.notify

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.morphix.data.local.FeedRepository
import com.morphix.runtime.definition.Experience
import com.morphix.runtime.engine.DefinitionEngine
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Looks for new uploads while the app is closed, so an automation on `channel.uploaded` can run.
 * It is scheduled only while the layout has such an automation; nobody else pays for it.
 */
@AndroidEntryPoint
class UploadCheckJob : JobService() {

    @Inject
    lateinit var feed: FeedRepository

    @Inject
    lateinit var engine: DefinitionEngine

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            // The automations are part of the layout, which loads as the process starts.
            engine.state.first { it.experience != null }
            val result = runCatching { feed.refresh(force = false) }
            Log.i("Morphix", "Upload check: $result")
            // The automations run on the events of the refresh; the process may go once the job ends.
            delay(SETTLE_MS)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val EVENT = "channel.uploaded"
        private const val JOB_ID = 3001
        private const val PERIOD_MS = 60 * 60 * 1000L
        private const val SETTLE_MS = 5_000L

        fun isWanted(experience: Experience?): Boolean = experience?.workflows.orEmpty().any { it.enabled && it.trigger.event == EVENT }

        fun update(context: Context, wanted: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val pending = scheduler.getPendingJob(JOB_ID) != null
            when {
                wanted && !pending -> scheduler.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(context, UploadCheckJob::class.java))
                        .setPeriodic(PERIOD_MS)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build(),
                )

                !wanted && pending -> scheduler.cancel(JOB_ID)
            }
        }
    }
}

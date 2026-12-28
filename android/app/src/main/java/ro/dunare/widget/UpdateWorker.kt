package ro.dunare.widget

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching { Repo.refresh(applicationContext, inputData.getBoolean("fresh", false)) }
        runCatching { Ranges.fetch(applicationContext) }
        DunareWidgetProvider.updateAll(applicationContext)
        if (BuildConfig.FLAVOR == "direct") runCatching { AppUpdater.checkHourly(applicationContext) }
        if (BuildConfig.FLAVOR == "direct") runCatching { TesterCheck.check(applicationContext) }
        Result.success()
    }

    companion object {
        private val NET = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Actualizare automată în fundal la fiecare 15 minute (cel mai des permis de Android). */
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<UpdateWorker>(15, TimeUnit.MINUTES)
                .setConstraints(NET).build()
            WorkManager.getInstance(ctx)
                .enqueueUniquePeriodicWork("dunare_periodic", ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun runNow(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<UpdateWorker>()
                .setInputData(workDataOf("fresh" to true))
                .setConstraints(NET).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("dunare_now", ExistingWorkPolicy.REPLACE, req)
        }
    }
}

package com.metrolist.android.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.metrolist.android.BuildConfig
import com.metrolist.shared.settings.Settings
import java.util.concurrent.TimeUnit

class WeBossUpdateWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (BuildConfig.UPDATER_ENABLED && Settings.shared.checkForUpdates && Settings.shared.updateNotifications) {
            AppUpdateManager.checkAtStartup(applicationContext, networkEnabled = true)
        }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            if (!BuildConfig.UPDATER_ENABLED) return
            val request = PeriodicWorkRequestBuilder<WeBossUpdateWorker>(15, TimeUnit.MINUTES)
                .setInitialDelay(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "weboss-update-notices",
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }
    }
}

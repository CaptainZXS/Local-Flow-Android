package com.localflow.android

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.localflow.android.data.platform.BackgroundWorkScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidBackgroundScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) : BackgroundWorkScheduler {
    override fun schedule(intervalMinutes: Int) {
        val sanitized = intervalMinutes.coerceIn(15, 24 * 60)
        val request = PeriodicWorkRequestBuilder<BackgroundCheckWorker>(sanitized.toLong(), TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            BackgroundCheckWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }
}

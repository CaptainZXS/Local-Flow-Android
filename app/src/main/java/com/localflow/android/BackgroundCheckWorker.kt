package com.localflow.android

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.localflow.android.domain.LocalFlowEngine
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

class BackgroundCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val engine = EntryPointAccessors.fromApplication(
            applicationContext,
            WorkerEngineEntryPoint::class.java,
        ).localFlowEngine()
        return try {
            engine.runBackgroundCheck()
            Result.success()
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "localflow_background_check"
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WorkerEngineEntryPoint {
    fun localFlowEngine(): LocalFlowEngine
}

package com.localflow.android.data.repository

import android.util.Log
import com.localflow.android.common.EngineResult
import com.localflow.android.common.Limits
import com.localflow.android.common.LocalFlowError
import com.localflow.android.data.db.DiagnosticHistoryDao
import com.localflow.android.data.db.DiagnosticHistoryEntity
import com.localflow.android.data.di.IoDispatcher
import com.localflow.android.model.DiagnosticReport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DiagnosticHistoryRepository @Inject constructor(
    private val dao: DiagnosticHistoryDao,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val history: Flow<List<DiagnosticReport>> = dao.observeRecent(Limits.DIAGNOSTIC_HISTORY_LIMIT)
        .map { entities -> entities.mapNotNull(::decode) }

    suspend fun recent(limit: Int = Limits.DIAGNOSTIC_HISTORY_LIMIT): List<DiagnosticReport> = withContext(io) {
        dao.getRecent(limit).mapNotNull(::decode)
    }

    suspend fun latest(): DiagnosticReport? = recent(1).firstOrNull()

    suspend fun add(report: DiagnosticReport): EngineResult<Unit> = withContext(io) {
        try {
            val encoded = json.encodeToString(report)
            dao.insert(
                DiagnosticHistoryEntity(
                    id = report.id,
                    checkedAtEpochMs = report.checkedAtEpochMs,
                    destination = report.destination,
                    port = report.port,
                    networkLabel = report.selectedNetworkLabel,
                    outcome = report.outcome.wire,
                    reachable = report.reachable,
                    reportJson = encoded,
                ),
            )
            dao.trimTo(Limits.DIAGNOSTIC_HISTORY_LIMIT)
            EngineResult.Success(Unit)
        } catch (error: Exception) {
            Log.w(TAG, "Could not persist diagnostic history", error)
            EngineResult.Failure(
                LocalFlowError.Storage("The diagnostic finished, but its history entry could not be saved.", error.message),
            )
        }
    }

    suspend fun clear(): EngineResult<Unit> = withContext(io) {
        try {
            dao.deleteAll()
            EngineResult.Success(Unit)
        } catch (error: Exception) {
            Log.w(TAG, "Could not clear diagnostic history", error)
            EngineResult.Failure(LocalFlowError.Storage("Could not clear diagnostic history.", error.message))
        }
    }

    private fun decode(entity: DiagnosticHistoryEntity): DiagnosticReport? = try {
        json.decodeFromString<DiagnosticReport>(entity.reportJson)
    } catch (error: Exception) {
        Log.w(TAG, "Skipping unreadable diagnostic history entry ${entity.id}", error)
        null
    }

    private companion object {
        const val TAG = "LocalFlowHistory"
    }
}

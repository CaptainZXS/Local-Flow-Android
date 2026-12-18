package com.localflow.android.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.localflow.android.common.EngineResult
import com.localflow.android.common.LocalFlowError
import com.localflow.android.data.db.AppDatabase
import com.localflow.android.data.di.IoDispatcher
import com.localflow.android.model.AppRule
import com.localflow.android.model.IpRule
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Replaces both rule tables in one Room transaction so a failed import never leaves half a config. */
@Singleton
class ConfigRepository @Inject constructor(
    private val database: AppDatabase,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend fun replaceRules(ipRules: List<IpRule>, appRules: List<AppRule>): EngineResult<Unit> =
        withContext(io) {
            try {
                database.withTransaction {
                    val ipDao = database.ipRuleDao()
                    val appDao = database.appRuleDao()
                    ipDao.deleteAll()
                    if (ipRules.isNotEmpty()) ipDao.insertAll(ipRules.map { it.toEntity() })
                    appDao.deleteAll()
                    if (appRules.isNotEmpty()) appDao.insertAll(appRules.map { it.toEntity() })
                }
                EngineResult.Success(Unit)
            } catch (error: SQLiteConstraintException) {
                EngineResult.Failure(
                    LocalFlowError.Storage(
                        "Could not import rules: a duplicate or invalid entry was found. Existing rules were not replaced.",
                        error.message,
                    ),
                )
            } catch (error: Exception) {
                EngineResult.Failure(
                    LocalFlowError.Storage(
                        "Could not import rules. Existing rules were not replaced.",
                        error.message,
                    ),
                )
            }
        }
}

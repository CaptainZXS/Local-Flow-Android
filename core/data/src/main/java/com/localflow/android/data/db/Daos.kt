package com.localflow.android.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface IpRuleDao {
    @Query("SELECT * FROM ip_rules ORDER BY name COLLATE NOCASE ASC, ip ASC")
    fun observeAll(): Flow<List<IpRuleEntity>>

    @Query("SELECT * FROM ip_rules ORDER BY name COLLATE NOCASE ASC, ip ASC")
    suspend fun getAll(): List<IpRuleEntity>

    @Query("SELECT * FROM ip_rules WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): IpRuleEntity?

    @Query("SELECT * FROM ip_rules WHERE ip = :ip LIMIT 1")
    suspend fun findByIp(ip: String): IpRuleEntity?

    @Query("SELECT COUNT(*) FROM ip_rules WHERE id = :id")
    suspend fun countById(id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: IpRuleEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(entities: List<IpRuleEntity>)

    @Update
    suspend fun update(entity: IpRuleEntity)

    @Query("DELETE FROM ip_rules WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM ip_rules")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM ip_rules")
    suspend fun count(): Int
}

@Dao
interface AppRuleDao {
    @Query("SELECT * FROM app_rules ORDER BY name COLLATE NOCASE ASC, packageName ASC")
    fun observeAll(): Flow<List<AppRuleEntity>>

    @Query("SELECT * FROM app_rules ORDER BY name COLLATE NOCASE ASC, packageName ASC")
    suspend fun getAll(): List<AppRuleEntity>

    @Query("SELECT * FROM app_rules WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AppRuleEntity?

    @Query("SELECT * FROM app_rules WHERE packageName = :packageName LIMIT 1")
    suspend fun findByPackage(packageName: String): AppRuleEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: AppRuleEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(entities: List<AppRuleEntity>)

    @Update
    suspend fun update(entity: AppRuleEntity)

    @Query("DELETE FROM app_rules WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM app_rules")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM app_rules")
    suspend fun count(): Int
}

@Dao
interface DiagnosticHistoryDao {
    @Query("SELECT * FROM diagnostic_history ORDER BY checkedAtEpochMs DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<DiagnosticHistoryEntity>>

    @Query("SELECT * FROM diagnostic_history ORDER BY checkedAtEpochMs DESC LIMIT :limit")
    suspend fun getRecent(limit: Int): List<DiagnosticHistoryEntity>

    @Query("SELECT * FROM diagnostic_history WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DiagnosticHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DiagnosticHistoryEntity)

    @Query("DELETE FROM diagnostic_history WHERE checkedAtEpochMs < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    @Query(
        "DELETE FROM diagnostic_history WHERE id NOT IN " +
            "(SELECT id FROM diagnostic_history ORDER BY checkedAtEpochMs DESC LIMIT :keep)",
    )
    suspend fun trimTo(keep: Int)

    @Query("DELETE FROM diagnostic_history")
    suspend fun deleteAll()
}

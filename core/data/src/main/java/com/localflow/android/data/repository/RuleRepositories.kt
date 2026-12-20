package com.localflow.android.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.localflow.android.common.EngineResult
import com.localflow.android.common.IpV4
import com.localflow.android.common.Limits
import com.localflow.android.common.LocalFlowError
import com.localflow.android.common.PackageNames
import com.localflow.android.common.RuleIds
import com.localflow.android.common.TextSanitizer
import com.localflow.android.data.db.AppDatabase
import com.localflow.android.data.db.AppRuleDao
import com.localflow.android.data.db.AppRuleEntity
import com.localflow.android.data.db.IpRuleDao
import com.localflow.android.data.db.IpRuleEntity
import com.localflow.android.data.di.IoDispatcher
import com.localflow.android.model.AppRule
import com.localflow.android.model.InstalledApp
import com.localflow.android.model.IpPolicy
import com.localflow.android.model.IpRule
import com.localflow.android.model.IpRuleDraft
import com.localflow.android.model.NetworkPolicy
import com.localflow.android.model.PackageBaseline
import com.localflow.android.model.VpnPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class IpRuleRepository @Inject constructor(
    private val dao: IpRuleDao,
    private val database: AppDatabase,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    val rules: Flow<List<IpRule>> = dao.observeAll().map { entities -> entities.map { it.toDomain() } }

    suspend fun getAll(): List<IpRule> = withContext(io) { dao.getAll().map { it.toDomain() } }

    suspend fun getById(id: String): IpRule? = withContext(io) { dao.getById(id)?.toDomain() }

    suspend fun add(draft: IpRuleDraft, nowMs: Long = System.currentTimeMillis()): EngineResult<IpRule> =
        withContext(io) {
            val normalizedIp = when (val result = IpV4.validate(draft.ip)) {
                is IpV4.Result.Valid -> result.canonical
                is IpV4.Result.Invalid -> return@withContext EngineResult.Failure(
                    LocalFlowError.Validation(result.reason, field = "ip"),
                )
            }
            if (draft.port != null && draft.port != 0 && draft.port !in 1..65535) {
                return@withContext EngineResult.Failure(
                    LocalFlowError.Validation("Port must be between 1 and 65535, or leave blank.", field = "port"),
                )
            }
            val duplicate = dao.findByIp(normalizedIp)
            if (duplicate != null) {
                return@withContext EngineResult.Failure(
                    LocalFlowError.Conflict("An IP rule already exists for $normalizedIp."),
                )
            }
            val rule = IpRule(
                id = generateUniqueId { dao.countById(it) > 0 },
                name = TextSanitizer.cleanName(draft.name, normalizedIp),
                ip = normalizedIp,
                port = draft.port?.takeIf { it in 1..65535 },
                policy = draft.policy,
                description = TextSanitizer.cleanDescription(draft.description),
                enabled = true,
                createdAtEpochMs = nowMs,
                updatedAtEpochMs = nowMs,
            )
            try {
                dao.insert(rule.toEntity())
            } catch (_: SQLiteConstraintException) {
                return@withContext EngineResult.Failure(
                    LocalFlowError.Conflict("An IP rule already exists for $normalizedIp."),
                )
            }
            EngineResult.Success(rule)
        }

    suspend fun update(
        id: String,
        draft: IpRuleDraft,
        nowMs: Long = System.currentTimeMillis(),
    ): EngineResult<IpRule> = withContext(io) {
        val existing = dao.getById(id)
            ?: return@withContext EngineResult.Failure(LocalFlowError.NotFound("That IP rule no longer exists."))
        val normalizedIp = when (val result = IpV4.validate(draft.ip)) {
            is IpV4.Result.Valid -> result.canonical
            is IpV4.Result.Invalid -> return@withContext EngineResult.Failure(
                LocalFlowError.Validation(result.reason, field = "ip"),
            )
        }
        if (draft.port != null && draft.port != 0 && draft.port !in 1..65535) {
            return@withContext EngineResult.Failure(
                LocalFlowError.Validation("Port must be between 1 and 65535, or leave blank.", field = "port"),
            )
        }
        val duplicate = dao.findByIp(normalizedIp)
        if (duplicate != null && duplicate.id != id) {
            return@withContext EngineResult.Failure(
                LocalFlowError.Conflict("An IP rule already exists for $normalizedIp."),
            )
        }
        val updated = existing.toDomain().copy(
            name = TextSanitizer.cleanName(draft.name, normalizedIp),
            ip = normalizedIp,
            port = draft.port?.takeIf { it in 1..65535 },
            policy = draft.policy,
            description = TextSanitizer.cleanDescription(draft.description),
            updatedAtEpochMs = nowMs,
        )
        try {
            dao.update(updated.toEntity())
        } catch (_: SQLiteConstraintException) {
            return@withContext EngineResult.Failure(
                LocalFlowError.Conflict("An IP rule already exists for $normalizedIp."),
            )
        }
        EngineResult.Success(updated)
    }

    suspend fun delete(id: String): EngineResult<Unit> = withContext(io) {
        val existing = dao.getById(id)
            ?: return@withContext EngineResult.Failure(LocalFlowError.NotFound("That IP rule no longer exists."))
        dao.deleteById(existing.id)
        EngineResult.Success(Unit)
    }

    suspend fun setEnabled(
        id: String,
        enabled: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): EngineResult<Unit> = withContext(io) {
        val existing = dao.getById(id)
            ?: return@withContext EngineResult.Failure(LocalFlowError.NotFound("That IP rule no longer exists."))
        dao.update(existing.copy(enabled = enabled, updatedAtEpochMs = nowMs))
        EngineResult.Success(Unit)
    }

    suspend fun replaceAll(rules: List<IpRule>): EngineResult<Unit> = withContext(io) {
        try {
            database.withTransaction {
                dao.deleteAll()
                if (rules.isNotEmpty()) dao.insertAll(rules.map { it.toEntity() })
            }
            EngineResult.Success(Unit)
        } catch (error: SQLiteConstraintException) {
            EngineResult.Failure(
                LocalFlowError.Storage("Could not replace IP rules: a duplicate or invalid rule was found.", error.message),
            )
        }
    }

    private suspend fun generateUniqueId(exists: suspend (String) -> Boolean): String {
        var id = RuleIds.newId()
        var attempts = 0
        while (exists(id) && attempts < 8) {
            id = RuleIds.newId()
            attempts++
        }
        return id
    }
}

@Singleton
class AppRuleRepository @Inject constructor(
    private val dao: AppRuleDao,
    private val database: AppDatabase,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    val rules: Flow<List<AppRule>> = dao.observeAll().map { entities -> entities.map { it.toDomain() } }

    suspend fun getAll(): List<AppRule> = withContext(io) { dao.getAll().map { it.toDomain() } }

    suspend fun getById(id: String): AppRule? = withContext(io) { dao.getById(id)?.toDomain() }

    suspend fun add(
        packageName: String,
        displayName: String?,
        networkPolicy: NetworkPolicy,
        vpnPolicy: VpnPolicy,
        description: String,
        installed: InstalledApp,
        nowMs: Long = System.currentTimeMillis(),
    ): EngineResult<AppRule> = withContext(io) {
        if (!PackageNames.isValid(packageName)) {
            return@withContext EngineResult.Failure(
                LocalFlowError.Validation("Enter a valid Android package name.", field = "packageName"),
            )
        }
        if (installed.packageName != packageName) {
            return@withContext EngineResult.Failure(
                LocalFlowError.Validation("The selected application is no longer available.", field = "packageName"),
            )
        }
        if (dao.count() >= Limits.MAX_APP_RULE_COUNT) {
            return@withContext EngineResult.Failure(
                LocalFlowError.Conflict("LocalFlow supports at most ${Limits.MAX_APP_RULE_COUNT} app policies."),
            )
        }
        if (dao.findByPackage(packageName) != null) {
            return@withContext EngineResult.Failure(
                LocalFlowError.Conflict("An app policy already exists for $packageName."),
            )
        }
        val rule = AppRule(
            id = generateUniqueId { dao.getById(it) != null },
            name = TextSanitizer.cleanName(displayName, installed.label.ifBlank { packageName }),
            packageName = packageName,
            networkPolicy = networkPolicy,
            vpnPolicy = vpnPolicy,
            description = TextSanitizer.cleanDescription(description),
            enabled = true,
            baseline = installed.toBaseline(),
            createdAtEpochMs = nowMs,
            updatedAtEpochMs = nowMs,
        )
        try {
            dao.insert(rule.toEntity())
        } catch (_: SQLiteConstraintException) {
            return@withContext EngineResult.Failure(
                LocalFlowError.Conflict("An app policy already exists for $packageName."),
            )
        }
        EngineResult.Success(rule)
    }

    suspend fun update(
        id: String,
        displayName: String?,
        networkPolicy: NetworkPolicy,
        vpnPolicy: VpnPolicy,
        description: String,
        nowMs: Long = System.currentTimeMillis(),
    ): EngineResult<AppRule> = withContext(io) {
        val existing = dao.getById(id)
            ?: return@withContext EngineResult.Failure(LocalFlowError.NotFound("That app policy no longer exists."))
        val updated = existing.toDomain().copy(
            name = TextSanitizer.cleanName(displayName, existing.name),
            networkPolicy = networkPolicy,
            vpnPolicy = vpnPolicy,
            description = TextSanitizer.cleanDescription(description),
            updatedAtEpochMs = nowMs,
        )
        dao.update(updated.toEntity())
        EngineResult.Success(updated)
    }

    suspend fun delete(id: String): EngineResult<Unit> = withContext(io) {
        val existing = dao.getById(id)
            ?: return@withContext EngineResult.Failure(LocalFlowError.NotFound("That app policy no longer exists."))
        dao.deleteById(existing.id)
        EngineResult.Success(Unit)
    }

    suspend fun setEnabled(
        id: String,
        enabled: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): EngineResult<Unit> = withContext(io) {
        val existing = dao.getById(id)
            ?: return@withContext EngineResult.Failure(LocalFlowError.NotFound("That app policy no longer exists."))
        dao.update(existing.copy(enabled = enabled, updatedAtEpochMs = nowMs))
        EngineResult.Success(Unit)
    }

    suspend fun approveBaseline(
        id: String,
        installed: InstalledApp,
        nowMs: Long = System.currentTimeMillis(),
    ): EngineResult<AppRule> = withContext(io) {
        val existing = dao.getById(id)
            ?: return@withContext EngineResult.Failure(LocalFlowError.NotFound("That app policy no longer exists."))
        if (installed.packageName != existing.packageName) {
            return@withContext EngineResult.Failure(
                LocalFlowError.Conflict("The installed package no longer matches this policy."),
            )
        }
        val updated = existing.toDomain().copy(
            baseline = installed.toBaseline(),
            updatedAtEpochMs = nowMs,
        )
        dao.update(updated.toEntity())
        EngineResult.Success(updated)
    }

    suspend fun replaceAll(rules: List<AppRule>): EngineResult<Unit> = withContext(io) {
        try {
            database.withTransaction {
                dao.deleteAll()
                if (rules.isNotEmpty()) dao.insertAll(rules.map { it.toEntity() })
            }
            EngineResult.Success(Unit)
        } catch (error: SQLiteConstraintException) {
            EngineResult.Failure(
                LocalFlowError.Storage("Could not replace app policies: a duplicate or invalid entry was found.", error.message),
            )
        }
    }

    private suspend fun generateUniqueId(exists: suspend (String) -> Boolean): String {
        var id = RuleIds.newId()
        var attempts = 0
        while (exists(id) && attempts < 8) {
            id = RuleIds.newId()
            attempts++
        }
        return id
    }
}

internal fun IpRuleEntity.toDomain(): IpRule = IpRule(
    id = id,
    name = name,
    ip = ip,
    port = port,
    policy = if (policy == IpPolicy.THROUGH_VPN.name) IpPolicy.THROUGH_VPN else IpPolicy.BYPASS_VPN,
    description = description,
    enabled = enabled,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
)

internal fun IpRule.toEntity(): IpRuleEntity = IpRuleEntity(
    id = id,
    name = name,
    ip = ip,
    port = port,
    policy = policy.name,
    description = description,
    enabled = enabled,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
)

internal fun AppRuleEntity.toDomain(): AppRule = AppRule(
    id = id,
    name = name,
    packageName = packageName,
    networkPolicy = NetworkPolicy.fromWire(networkPolicy) ?: NetworkPolicy.SYSTEM_DEFAULT,
    vpnPolicy = VpnPolicy.fromWire(vpnPolicy) ?: VpnPolicy.DEFAULT,
    description = description,
    enabled = enabled,
    baseline = baselineVersionCode?.let { code ->
        PackageBaseline(
            versionCode = code,
            versionName = baselineVersionName,
            lastUpdateTime = baselineLastUpdateTime,
        )
    },
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
)

internal fun AppRule.toEntity(): AppRuleEntity = AppRuleEntity(
    id = id,
    name = name,
    packageName = packageName,
    networkPolicy = networkPolicy.name,
    vpnPolicy = vpnPolicy.name,
    description = description,
    enabled = enabled,
    baselineVersionCode = baseline?.versionCode,
    baselineVersionName = baseline?.versionName,
    baselineLastUpdateTime = baseline?.lastUpdateTime,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
)

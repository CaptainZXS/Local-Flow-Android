package com.localflow.android.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "ip_rules",
    indices = [Index(value = ["ip"], unique = true)],
)
data class IpRuleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val ip: String,
    val port: Int?,
    val policy: String,
    val description: String,
    val enabled: Boolean,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Entity(
    tableName = "app_rules",
    indices = [Index(value = ["packageName"], unique = true)],
)
data class AppRuleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val packageName: String,
    /** Independent network-selection dimension (NetworkPolicy name). */
    val networkPolicy: String,
    /** Independent VPN-routing dimension (VpnPolicy name). */
    val vpnPolicy: String,
    val description: String,
    val enabled: Boolean,
    val baselineVersionCode: Long?,
    val baselineVersionName: String?,
    val baselineLastUpdateTime: Long?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Entity(
    tableName = "diagnostic_history",
    indices = [Index(value = ["checkedAtEpochMs"])],
)
data class DiagnosticHistoryEntity(
    @PrimaryKey val id: String,
    val checkedAtEpochMs: Long,
    val destination: String,
    val port: Int?,
    val networkLabel: String,
    val outcome: String,
    val reachable: Boolean,
    val reportJson: String,
)

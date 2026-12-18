package com.localflow.android.model

import com.localflow.android.common.Limits
import com.localflow.android.common.TextSanitizer
import kotlinx.serialization.Serializable

/** User's declaration on the VPN step. This is never used as proof of the real VPN state. */
@Serializable
enum class VpnUserChoice(val wire: String) {
    YES("YES"),
    NO("NO");

    val title: String
        get() = when (this) {
            YES -> "Yes, I have turned on my VPN"
            NO -> "I don't have a VPN"
        }

    val description: String
        get() = when (this) {
            YES -> "My VPN is already running. Check whether LocalFlow can detect it."
            NO -> "I want to use LocalFlow without a VPN connection."
        }

    companion object {
        fun fromWire(value: String?): VpnUserChoice? =
            entries.firstOrNull { it.wire == value || it.name == value }
    }
}

enum class OnboardingStep(val index: Int, val title: String) {
    WELCOME(0, "Welcome to LocalFlow"),
    VPN_CHOICE(1, "Choose your VPN situation"),
    NETWORK_OVERVIEW(2, "Understand your network"),
    SHARING_APP(3, "Select your sharing application"),
    SERVER_ADDRESS(4, "Where is your shared server?"),
    CONNECTIVITY_TEST(5, "Test your server connection"),
    RESULT(6, "Connection result"),
    FINISH(7, "You're ready to use LocalFlow");

    companion object {
        val LastIndex: Int = entries.last().index

        fun fromIndex(index: Int): OnboardingStep =
            entries.firstOrNull { it.index == index } ?: WELCOME

        fun clampIndex(index: Int): Int = index.coerceIn(0, LastIndex)
    }
}

enum class VpnDetectionStatus(val label: String) {
    CHECKING("CHECKING"),
    DETECTED("VPN DETECTED"),
    NOT_DETECTED("NO VPN DETECTED"),
    UNKNOWN("VPN STATUS UNKNOWN"),
}

/**
 * Pure mapping from real Android network observation to the onboarding VPN detection state.
 * Never infers VPN presence from the user's declaration or from installed packages.
 */
object VpnDetectionState {
    fun evaluate(
        snapshot: NetworkSnapshot,
        vpn: VpnObservation,
        isLoading: Boolean,
    ): VpnDetectionStatus {
        if (!snapshot.isObserved) {
            return when {
                snapshot.error != null -> VpnDetectionStatus.UNKNOWN
                isLoading -> VpnDetectionStatus.CHECKING
                else -> VpnDetectionStatus.CHECKING
            }
        }
        if (snapshot.error != null && snapshot.networks.isEmpty()) return VpnDetectionStatus.UNKNOWN
        return if (vpn.vpnTransportObserved) VpnDetectionStatus.DETECTED else VpnDetectionStatus.NOT_DETECTED
    }
}

@Serializable
enum class ServerProtocol(val label: String) {
    UNKNOWN("Not specified"),
    HTTP("HTTP"),
    HTTPS("HTTPS"),
    FTP("FTP"),
    SMB("SMB"),
    OTHER("Other");

    companion object {
        fun fromWire(value: String?): ServerProtocol =
            entries.firstOrNull { it.name == value || it.label == value } ?: UNKNOWN
    }
}

@Serializable
enum class HostKind {
    IPV4,
    IPV6,
    HOSTNAME,
}

sealed interface HostValidation {
    data class Valid(val kind: HostKind, val canonical: String) : HostValidation
    data class Invalid(val reason: String) : HostValidation
}

/**
 * Validates a user-entered server address without performing DNS resolution.
 * Accepts IPv4 literals (including loopback for same-device servers), IPv6 literals, and hostnames.
 */
object ServerHostValidator {
    const val MAX_HOST_LENGTH = 253

    fun validate(raw: String?): HostValidation {
        val input = raw?.trim().orEmpty()
        if (input.isEmpty()) {
            return HostValidation.Invalid("Enter an IPv4 address, IPv6 address, or hostname.")
        }
        if (input.length > MAX_HOST_LENGTH) {
            return HostValidation.Invalid("The server address is too long.")
        }
        if (input.contains("://")) {
            return HostValidation.Invalid("Enter only the host address, not a URL scheme.")
        }
        if (input.contains('/')) {
            return HostValidation.Invalid("Enter a single host address, not a subnet or path.")
        }
        if (input.contains(':')) {
            if (!isIpv6Literal(input)) {
                return HostValidation.Invalid("Enter a valid IPv6 address, such as fd00::100, or an IPv4/hostname.")
            }
            return HostValidation.Valid(HostKind.IPV6, input.lowercase())
        }
        val looksNumeric = input.all { it in '0'..'9' || it == '.' }
        if (looksNumeric) {
            val ipv4 = parseIpv4(input)
                ?: return HostValidation.Invalid("Enter a valid IPv4 address such as 192.168.1.100.")
            return HostValidation.Valid(HostKind.IPV4, ipv4)
        }
        val hostname = input.trimEnd('.').lowercase()
        if (hostname.isEmpty()) {
            return HostValidation.Invalid("Enter a valid hostname or IP address.")
        }
        val labels = hostname.split('.')
        if (labels.any { label ->
                label.isEmpty() ||
                    label.length > 63 ||
                    label.startsWith('-') ||
                    label.endsWith('-') ||
                    label.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' }
            }
        ) {
            return HostValidation.Invalid("Enter a valid hostname such as my-server.local, or an IP address.")
        }
        return HostValidation.Valid(HostKind.HOSTNAME, hostname)
    }

    fun normalizeOrNull(raw: String?): String? = (validate(raw) as? HostValidation.Valid)?.canonical

    fun isIpLiteral(host: String): Boolean = when (val result = validate(host)) {
        is HostValidation.Valid -> result.kind != HostKind.HOSTNAME
        is HostValidation.Invalid -> false
    }

    private fun parseIpv4(input: String): String? {
        val parts = input.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (index in parts.indices) {
            val part = parts[index]
            if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[index] = value
        }
        if (octets.all { it == 0 }) return null
        if (octets[0] in 224..239) return null
        if (octets.all { it == 255 }) return null
        return octets.joinToString(".")
    }

    /** Pure IPv6 literal syntax check (no DNS, no zone identifiers). */
    private fun isIpv6Literal(input: String): Boolean {
        if (!input.contains(':')) return false
        if (input.any { it !in "0123456789abcdefABCDEF:." }) return false
        val doubleColon = input.indexOf("::")
        if (doubleColon >= 0 && input.indexOf("::", doubleColon + 2) >= 0) return false
        val sections = if (doubleColon >= 0) {
            listOf(input.substring(0, doubleColon), input.substring(doubleColon + 2))
        } else {
            listOf(input)
        }
        val groups = sections.flatMap { section ->
            if (section.isEmpty()) emptyList() else section.split(':')
        }
        if (groups.any { it.isEmpty() }) return false
        var hasIpv4Tail = false
        if (groups.lastOrNull()?.contains('.') == true) {
            if (parseIpv4(groups.last()) == null) return false
            hasIpv4Tail = true
        }
        val hexGroups = if (hasIpv4Tail) groups.dropLast(1) else groups
        if (hexGroups.any { group -> group.length !in 1..4 || group.any { it !in "0123456789abcdefABCDEF" } }) {
            return false
        }
        val count = hexGroups.size + if (hasIpv4Tail) 2 else 0
        return if (doubleColon >= 0) count <= 7 else count == 8
    }
}

@Serializable
data class ServerTarget(
    val id: String,
    val displayName: String = "",
    val host: String,
    val port: Int,
    val protocol: ServerProtocol = ServerProtocol.UNKNOWN,
    val createdAtEpochMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
) {
    val endpointLabel: String get() = "$host:$port"
    val displayLabel: String get() = displayName.ifBlank { endpointLabel }
}

data class ServerTargetDraft(
    val displayName: String = "",
    val host: String = "",
    val portText: String = "",
    val protocol: ServerProtocol = ServerProtocol.UNKNOWN,
)

data class ServerTargetValidation(
    val hostError: String? = null,
    val portError: String? = null,
    val nameError: String? = null,
    val normalizedHost: String? = null,
    val normalizedPort: Int? = null,
    val normalizedName: String = "",
    val hostKind: HostKind? = null,
) {
    val isValid: Boolean
        get() = hostError == null &&
            portError == null &&
            nameError == null &&
            normalizedHost != null &&
            normalizedPort != null
}

object ServerTargetValidator {
    fun validate(draft: ServerTargetDraft): ServerTargetValidation {
        val rawName = draft.displayName.trim()
        val nameError = if (rawName.length > Limits.MAX_NAME_LENGTH) {
            "The display name must be ${Limits.MAX_NAME_LENGTH} characters or fewer."
        } else {
            null
        }
        val hostResult = ServerHostValidator.validate(draft.host)
        val hostError: String?
        val normalizedHost: String?
        val hostKind: HostKind?
        when (hostResult) {
            is HostValidation.Valid -> {
                hostError = null
                normalizedHost = hostResult.canonical
                hostKind = hostResult.kind
            }
            is HostValidation.Invalid -> {
                hostError = hostResult.reason
                normalizedHost = null
                hostKind = null
            }
        }
        val portRaw = draft.portText.trim()
        val portError: String?
        val port: Int?
        when {
            portRaw.isEmpty() -> {
                portError = "Enter the server port (for example 8096)."
                port = null
            }
            portRaw.any { it !in '0'..'9' } || portRaw.length > 5 -> {
                portError = "Port must be a number between 1 and 65535."
                port = null
            }
            else -> {
                val parsed = portRaw.toIntOrNull()
                if (parsed == null || parsed !in 1..65535) {
                    portError = "Port must be between 1 and 65535."
                    port = null
                } else {
                    portError = null
                    port = parsed
                }
            }
        }
        return ServerTargetValidation(
            hostError = hostError,
            portError = portError,
            nameError = nameError,
            normalizedHost = normalizedHost,
            normalizedPort = port,
            normalizedName = if (nameError == null) TextSanitizer.truncate(rawName, Limits.MAX_NAME_LENGTH) else rawName,
            hostKind = hostKind,
        )
    }
}

data class OnboardingState(
    val isLoaded: Boolean = false,
    val completed: Boolean = false,
    val skipped: Boolean = false,
    val currentStep: Int = 0,
    val completedSteps: Set<Int> = emptySet(),
    val vpnChoice: VpnUserChoice? = null,
    val selectedAppPackage: String? = null,
    val selectedAppLabel: String? = null,
    val serverTargets: List<ServerTarget> = emptyList(),
    val activeServerTargetId: String? = null,
    val lastTestReport: ServerConnectivityReport? = null,
    val lastUpdatedEpochMs: Long? = null,
) {
    val activeServerTarget: ServerTarget?
        get() = activeServerTargetId?.let { id -> serverTargets.firstOrNull { it.id == id } }
            ?: serverTargets.lastOrNull()

    val hasEnteredApp: Boolean get() = completed || skipped

    val isConfigured: Boolean
        get() = vpnChoice != null ||
            selectedAppPackage != null ||
            activeServerTarget != null ||
            lastTestReport != null
}

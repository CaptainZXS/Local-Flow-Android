package com.localflow.android.common

/**
 * Strict IPv4 literal validation and normalization matching LocalFlow Windows `config.NormalizeIP`:
 * trims whitespace, rejects empty input, CIDR, IPv6, leading-zero/ambiguous numeric forms, invalid
 * octets/extra parts, `0.0.0.0`, loopback (127/8), multicast (224/4) and `255.255.255.255`.
 *
 * Subnet broadcast addresses such as `192.168.0.255`, link-local addresses and all other unicast
 * IPv4 addresses are accepted, exactly like the Windows implementation. No DNS resolution is ever
 * performed and no `InetAddress` parsing is used, avoiding octal/hex surprises.
 */
object IpV4 {
    const val MAX_LENGTH = 15

    sealed interface Result {
        data class Valid(val canonical: String) : Result
        data class Invalid(val reason: String) : Result
    }

    sealed interface PortResult {
        data class Valid(val port: Int?) : PortResult
        data class Invalid(val reason: String) : PortResult
    }

    /** Returns the canonical dotted-quad form, or null when the input is not an allowed IPv4 host. */
    fun normalizeOrNull(input: String?): String? = (validate(input) as? Result.Valid)?.canonical

    fun isValid(input: String?): Boolean = validate(input) is Result.Valid

    fun validate(input: String?): Result {
        val trimmed = input?.trim().orEmpty()
        if (trimmed.isEmpty()) return Result.Invalid("Enter an IPv4 address.")
        if (trimmed.contains('/')) {
            return Result.Invalid("Subnets and CIDR ranges are not supported. Enter a single IPv4 host address.")
        }
        if (trimmed.contains(':')) {
            return Result.Invalid("IPv6 addresses are not supported. Enter an IPv4 address.")
        }
        if (trimmed.length > MAX_LENGTH) {
            return Result.Invalid("Enter a valid IPv4 address such as 192.168.0.104.")
        }
        val parts = trimmed.split('.')
        if (parts.size != 4) {
            return Result.Invalid("Enter a valid IPv4 address with four decimal octets, such as 192.168.0.104.")
        }
        val octets = IntArray(4)
        for (index in parts.indices) {
            val part = parts[index]
            if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' }) {
                return Result.Invalid("Enter a valid IPv4 address such as 192.168.0.104.")
            }
            if (part.length > 1 && part[0] == '0') {
                return Result.Invalid("Leading zeros are not allowed in IPv4 addresses.")
            }
            val value = part.toIntOrNull()
                ?: return Result.Invalid("Enter a valid IPv4 address such as 192.168.0.104.")
            if (value !in 0..255) {
                return Result.Invalid("Each IPv4 octet must be between 0 and 255.")
            }
            octets[index] = value
        }
        val first = octets[0]
        if (octets.all { it == 0 }) {
            return Result.Invalid("0.0.0.0 is not a valid local destination.")
        }
        if (first == 127) {
            return Result.Invalid("Loopback addresses (127.0.0.0/8) are not valid local network destinations.")
        }
        if (first in 224..239) {
            return Result.Invalid("Multicast addresses (224.0.0.0/4) are not supported as host rules.")
        }
        if (octets.all { it == 255 }) {
            return Result.Invalid("255.255.255.255 is the limited broadcast address and is not valid.")
        }
        return Result.Valid(octets.joinToString("."))
    }

    /** Parses a canonical dotted-quad into 4 bytes without ever touching DNS. */
    fun parseBytes(canonical: String): ByteArray? {
        val normalized = normalizeOrNull(canonical) ?: return null
        val parts = normalized.split('.')
        return ByteArray(4) { index -> parts[index].toInt().toByte() }
    }

    /**
     * Validates an optional TCP port. Blank/absent/0 normalizes to null (no port). Values 1..65535 are valid.
     */
    fun validateOptionalPort(raw: String?): PortResult {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "0") return PortResult.Valid(null)
        if (trimmed.any { it !in '0'..'9' } || trimmed.length > 5) {
            return PortResult.Invalid("Enter a port between 1 and 65535, or leave blank.")
        }
        val port = trimmed.toIntOrNull()
            ?: return PortResult.Invalid("Enter a port between 1 and 65535, or leave blank.")
        if (port !in 1..65535) {
            return PortResult.Invalid("Port must be between 1 and 65535, or leave blank.")
        }
        return PortResult.Valid(port)
    }

    /** Normalizes a stored nullable port value, returning null for out-of-range/absent values. */
    fun sanitizeStoredPort(port: Int?): Int? = port?.takeIf { it in 1..65535 }
}

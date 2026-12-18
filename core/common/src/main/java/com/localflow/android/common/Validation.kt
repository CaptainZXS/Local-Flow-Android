package com.localflow.android.common

import java.security.SecureRandom

/** Product limits shared between forms, repositories, and the bundle importer. */
object Limits {
    const val MAX_NAME_LENGTH = 120
    const val MAX_DESCRIPTION_LENGTH = 500
    const val MAX_APP_RULE_COUNT = 256
    const val MAX_RAW_BUNDLE_IP_RULES = 2048
    const val MAX_RAW_BUNDLE_APP_RULES = 4096
    const val MAX_IMPORT_BYTES = 2 * 1024 * 1024
    const val DIAGNOSTIC_HISTORY_LIMIT = 50
    const val LOG_FILE_MAX_BYTES = 2 * 1024 * 1024
    const val LOG_RING_LIMIT = 300
    const val ACTIVITY_RING_LIMIT = 150
    const val DEFAULT_DIAGNOSTIC_TIMEOUT_MS = 2000
    const val MIN_DIAGNOSTIC_TIMEOUT_MS = 500
    const val MAX_DIAGNOSTIC_TIMEOUT_MS = 10000
    const val MIN_FOREGROUND_POLL_SECONDS = 5
    const val MAX_FOREGROUND_POLL_SECONDS = 3600
    const val DEFAULT_FOREGROUND_POLL_SECONDS = 30
    val ALLOWED_BACKGROUND_CHECK_MINUTES = listOf(0, 15, 30, 60, 360)
    const val DEFAULT_BACKGROUND_CHECK_MINUTES = 30
    val ALLOWED_LOG_LEVELS = listOf("debug", "info", "warn", "error")
}

/** 16 lowercase hex characters from 8 secure random bytes, matching LocalFlow Windows ID shape. */
object RuleIds {
    private val random = SecureRandom()

    fun newId(): String {
        val bytes = ByteArray(8)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun isValidShape(id: String): Boolean = id.length == 16 && id.all { it in '0'..'9' || it in 'a'..'f' }
}

object TextSanitizer {
    fun cleanName(raw: String?, fallback: String): String {
        val trimmed = raw?.trim().orEmpty()
        val base = if (trimmed.isEmpty()) fallback else trimmed
        return truncate(base, Limits.MAX_NAME_LENGTH)
    }

    fun cleanDescription(raw: String?): String = truncate(raw?.trim().orEmpty(), Limits.MAX_DESCRIPTION_LENGTH)

    fun truncate(value: String, max: Int): String = if (value.length <= max) value else value.substring(0, max)
}

/**
 * Android package name syntax: dot-separated segments of letters/digits/underscore, at least one dot,
 * no segment starting with a digit, total length <= 255. Identity comparison is always exact.
 */
object PackageNames {
    private val segment = Regex("^[A-Za-z_][A-Za-z0-9_]*$")

    fun isValid(packageName: String): Boolean {
        if (packageName.isEmpty() || packageName.length > 255) return false
        val parts = packageName.split('.')
        if (parts.size < 2) return false
        return parts.all { it.isNotEmpty() && segment.matches(it) }
    }
}

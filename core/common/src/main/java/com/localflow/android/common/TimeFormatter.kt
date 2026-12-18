package com.localflow.android.common

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * Single time formatting/parsing utility. Wire/export timestamps are ISO-8601 UTC (`Instant.toString`),
 * Room stores epoch millis. Locale-independent numerical formatting is used for technical values.
 */
object TimeFormatter {
    private val isoFormatter: DateTimeFormatter = DateTimeFormatter.ISO_INSTANT
    private val timeOfDay: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
    private val dateTime: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun nowIso(nowMs: Long = System.currentTimeMillis()): String = toIso(nowMs)

    fun toIso(epochMs: Long): String = isoFormatter.format(Instant.ofEpochMilli(epochMs))

    /** Parses ISO-8601 (instant or local date-time without offset treated as UTC); returns null when malformed. */
    fun parseIsoToMillis(value: String?): Long? {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return try {
            Instant.parse(trimmed).toEpochMilli()
        } catch (_: DateTimeParseException) {
            try {
                LocalDateTime.parse(trimmed).toInstant(ZoneOffset.UTC).toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }

    fun formatTimeOfDay(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        timeOfDay.format(Instant.ofEpochMilli(epochMs).atZone(zone))

    fun formatDateTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        dateTime.format(Instant.ofEpochMilli(epochMs).atZone(zone))

    fun formatDuration(durationMs: Long?): String = when {
        durationMs == null -> "—"
        durationMs < 1000 -> "$durationMs ms"
        else -> String.format(Locale.US, "%.2f s", durationMs / 1000.0)
    }
}

package com.localflow.android.data.log

import android.content.Context
import android.util.Log
import com.localflow.android.common.EngineResult
import com.localflow.android.common.Limits
import com.localflow.android.common.LocalFlowError
import com.localflow.android.common.TextSanitizer
import com.localflow.android.common.TimeFormatter
import com.localflow.android.data.di.IoDispatcher
import com.localflow.android.model.LogEntry
import com.localflow.android.model.LogSeverity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Rotating local log file (2 MiB, one backup) plus a 300-entry in-memory ring.
 * No secrets, credentials, payloads, SSIDs/BSSIDs/MACs, or location are ever logged.
 */
@Singleton
class LogRepository @Inject constructor(
    @ApplicationContext context: Context,
    @IoDispatcher io: CoroutineDispatcher,
) {
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val logDir = File(context.filesDir, "logs")
    private val logFile = File(logDir, "localflow.log")
    private val backupFile = File(logDir, "localflow.log.1")

    private val ringLock = Any()
    private val fileLock = Any()
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    init {
        scope.launch { loadRecentTail() }
    }

    fun log(
        severity: LogSeverity,
        component: String,
        event: String,
        errorDetail: String? = null,
    ) {
        val safeDetail = errorDetail?.let { detail ->
            TextSanitizer.truncate(detail.replace('\n', ' ').replace('\r', ' '), 400)
        }
        val entry = LogEntry(
            timestampEpochMs = System.currentTimeMillis(),
            severity = severity,
            component = component,
            event = TextSanitizer.truncate(event.replace('\n', ' '), 400),
            errorDetail = safeDetail,
        )
        synchronized(ringLock) {
            val updated = _entries.value + entry
            _entries.value = if (updated.size > Limits.LOG_RING_LIMIT) updated.takeLast(Limits.LOG_RING_LIMIT) else updated
        }
        scope.launch {
            synchronized(fileLock) { appendToFile(entry) }
        }
    }

    fun recent(limit: Int = 50): List<LogEntry> = _entries.value.takeLast(limit)

    suspend fun clear(): EngineResult<Unit> {
        return try {
            synchronized(fileLock) {
                if (logFile.exists()) logFile.delete()
                if (backupFile.exists()) backupFile.delete()
            }
            synchronized(ringLock) { _entries.value = emptyList() }
            EngineResult.Success(Unit)
        } catch (error: Exception) {
            Log.w(TAG, "Could not clear LocalFlow log files", error)
            EngineResult.Failure(LocalFlowError.Storage("Could not clear LocalFlow logs.", error.message))
        }
    }

    suspend fun exportText(): String {
        return synchronized(fileLock) {
            val builder = StringBuilder()
            builder.append("# LocalFlow Android logs — local device only, no secrets recorded\n")
            if (backupFile.exists()) {
                runCatching { backupFile.readText(Charsets.UTF_8) }
                    .onSuccess { builder.append(it) }
                    .onFailure { Log.w(TAG, "Could not read rotated log file", it) }
            }
            if (logFile.exists()) {
                runCatching { logFile.readText(Charsets.UTF_8) }
                    .onSuccess { builder.append(it) }
                    .onFailure { Log.w(TAG, "Could not read log file", it) }
            }
            if (builder.length <= 70) {
                _entries.value.forEach { builder.append(it.toLine()).append('\n') }
            }
            builder.toString()
        }
    }

    private fun appendToFile(entry: LogEntry) {
        try {
            if (!logDir.exists()) logDir.mkdirs()
            val line = entry.toLine() + "\n"
            val lineBytes = line.toByteArray(Charsets.UTF_8).size
            if (logFile.exists() && logFile.length() + lineBytes > Limits.LOG_FILE_MAX_BYTES) {
                if (backupFile.exists()) backupFile.delete()
                logFile.renameTo(backupFile)
            }
            logFile.appendText(line, Charsets.UTF_8)
        } catch (error: Exception) {
            Log.w(TAG, "Could not write LocalFlow log entry", error)
        }
    }

    private fun loadRecentTail() {
        try {
            if (!logFile.exists()) return
            val maxRead = 256 * 1024
            val length = logFile.length()
            val start = maxOf(0L, length - maxRead)
            val text = RandomAccessFile(logFile, "r").use { file ->
                file.seek(start)
                val bytes = ByteArray((length - start).toInt().coerceAtLeast(0))
                file.readFully(bytes)
                String(bytes, Charsets.UTF_8)
            }
            val parsed = text.lineSequence()
                .drop(if (start > 0) 1 else 0)
                .mapNotNull(::parseLine)
                .toList()
                .takeLast(200)
            if (parsed.isNotEmpty()) {
                synchronized(ringLock) { _entries.value = parsed }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not load recent log tail", error)
        }
    }

    private fun parseLine(line: String): LogEntry? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        val timestampEnd = trimmed.indexOf(' ')
        if (timestampEnd <= 0) return null
        val timestamp = TimeFormatter.parseIsoToMillis(trimmed.substring(0, timestampEnd)) ?: return null
        val rest = trimmed.substring(timestampEnd + 1)
        val severityEnd = rest.indexOf(' ')
        if (severityEnd <= 0) return null
        val severity = LogSeverity.entries.firstOrNull { it.wire.equals(rest.substring(0, severityEnd), ignoreCase = true) }
            ?: return null
        val body = rest.substring(severityEnd + 1)
        val componentEnd = body.indexOf(" — ")
        if (componentEnd < 0) {
            return LogEntry(timestamp, severity, "LocalFlow", body)
        }
        val component = body.substring(0, componentEnd)
        val eventPart = body.substring(componentEnd + 3)
        val detailIndex = eventPart.indexOf(" | ")
        val event = if (detailIndex >= 0) eventPart.substring(0, detailIndex) else eventPart
        val detail = if (detailIndex >= 0) eventPart.substring(detailIndex + 3) else null
        return LogEntry(timestamp, severity, component, event, detail)
    }

    private companion object {
        const val TAG = "LocalFlowLog"
    }
}

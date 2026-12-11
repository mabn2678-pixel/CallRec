// app/src/main/java/com/mohammed/callrec/log/AppLogger.kt
package com.mohammed.callrec.log

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thread-safe local file logger for CallRec.
 *
 * Writes logs to `<filesDir>/logs/app.log` and automatically rotates the active log file
 * to `app.log.1` once it exceeds [MAX_LOG_SIZE_BYTES] (1 MB).
 */
object AppLogger {

    const val MAX_LOG_SIZE_BYTES: Long = 1024L * 1024L // 1 MB

    private const val LOGS_DIR_NAME = "logs"
    private const val ACTIVE_LOG_FILE_NAME = "app.log"
    private const val ROTATED_LOG_FILE_NAME = "app.log.1"
    private const val DATE_PATTERN = "yyyy-MM-dd HH:mm:ss.SSS"

    private val lock = Any()
    private val dateFormatter = SimpleDateFormat(DATE_PATTERN, Locale.US)

    @Volatile
    private var logsDir: File? = null

    fun init(context: Context) {
        val dir = File(context.applicationContext.filesDir, LOGS_DIR_NAME)
        initWithDirectory(dir)
    }

    internal fun initWithDirectory(directory: File) {
        synchronized(lock) {
            if (!directory.exists()) {
                directory.mkdirs()
            }
            logsDir = directory
        }
    }

    private val PHONE_CANDIDATE_REGEX = Regex("""(?<![\dA-Za-z.])\+?(?:\d[\s\-()]?){8,16}(?![\dA-Za-z.])""")
    private val ISO_DATE_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")

    /**
     * Masks any sequence containing 8 or more digits (plain or formatted phone numbers)
     * keeping only the last 3 digits (e.g. `01012345456` -> `***456`), while leaving
     * ISO dates (`2026-12-11`) untouched.
     */
    fun redact(msg: String): String {
        if (msg.isEmpty()) return msg
        return PHONE_CANDIDATE_REGEX.replace(msg) { match ->
            val raw = match.value
            val trimmed = raw.trim()
            if (ISO_DATE_REGEX.matches(trimmed)) {
                return@replace raw
            }
            val digits = raw.filter { it.isDigit() }
            if (digits.length < 8) {
                raw
            } else {
                val trailingWhitespace = raw.takeLastWhile { it.isWhitespace() }
                "***${digits.takeLast(3)}$trailingWhitespace"
            }
        }
    }

    fun i(tag: String, msg: String) {
        val safeMsg = redact(msg)
        writeLine(level = "I", tag = tag, msg = safeMsg, throwable = null)
        runCatching { Log.i(tag, safeMsg) }
    }

    fun w(tag: String, msg: String) {
        val safeMsg = redact(msg)
        writeLine(level = "W", tag = tag, msg = safeMsg, throwable = null)
        runCatching { Log.w(tag, safeMsg) }
    }

    fun e(tag: String, msg: String, throwable: Throwable? = null) {
        val safeMsg = redact(msg)
        writeLine(level = "E", tag = tag, msg = safeMsg, throwable = throwable)
        runCatching {
            if (throwable != null) {
                Log.e(tag, safeMsg, throwable)
            } else {
                Log.e(tag, safeMsg)
            }
        }
    }

    fun readAll(): String = synchronized(lock) {
        val dir = logsDir ?: return@synchronized ""
        val backupFile = File(dir, ROTATED_LOG_FILE_NAME)
        val activeFile = File(dir, ACTIVE_LOG_FILE_NAME)
        val builder = StringBuilder()

        if (backupFile.exists() && backupFile.length() > 0L) {
            runCatching {
                builder.append(backupFile.readText(StandardCharsets.UTF_8))
            }
        }
        if (activeFile.exists() && activeFile.length() > 0L) {
            runCatching {
                builder.append(activeFile.readText(StandardCharsets.UTF_8))
            }
        }
        builder.toString()
    }

    fun clear() = synchronized(lock) {
        val dir = logsDir ?: return@synchronized
        val activeFile = File(dir, ACTIVE_LOG_FILE_NAME)
        val backupFile = File(dir, ROTATED_LOG_FILE_NAME)

        if (backupFile.exists()) {
            runCatching { backupFile.delete() }
        }
        if (activeFile.exists()) {
            runCatching { activeFile.delete() }
        }
    }

    fun currentLogSizeBytes(): Long = synchronized(lock) {
        val dir = logsDir ?: return@synchronized 0L
        val activeFile = File(dir, ACTIVE_LOG_FILE_NAME)
        if (activeFile.exists()) activeFile.length() else 0L
    }

    fun hasRotatedBackup(): Boolean = synchronized(lock) {
        val dir = logsDir ?: return@synchronized false
        val backupFile = File(dir, ROTATED_LOG_FILE_NAME)
        backupFile.exists() && backupFile.length() > 0L
    }

    fun activeLogPath(): String = synchronized(lock) {
        val dir = logsDir ?: return@synchronized ""
        File(dir, ACTIVE_LOG_FILE_NAME).absolutePath
    }

    private fun writeLine(level: String, tag: String, msg: String, throwable: Throwable?) {
        synchronized(lock) {
            val dir = logsDir ?: return
            if (!dir.exists()) {
                dir.mkdirs()
            }

            val timestamp = dateFormatter.format(Date())
            val formattedEntry = buildString {
                append(timestamp)
                append(' ')
                append(level)
                append('/')
                append(tag)
                append(": ")
                append(msg)
                append('\n')
                if (throwable != null) {
                    append(formatStackTrace(throwable))
                    if (!endsWith('\n')) {
                        append('\n')
                    }
                }
            }

            val entryBytes = formattedEntry.toByteArray(StandardCharsets.UTF_8)
            val activeFile = File(dir, ACTIVE_LOG_FILE_NAME)

            rotateIfNeeded(dir = dir, activeFile = activeFile, incomingBytes = entryBytes.size)

            runCatching {
                FileOutputStream(activeFile, true).use { fos ->
                    fos.write(entryBytes)
                    fos.flush()
                }
            }
        }
    }

    private fun rotateIfNeeded(dir: File, activeFile: File, incomingBytes: Int) {
        if (!activeFile.exists()) return
        val projectedSize = activeFile.length() + incomingBytes
        if (projectedSize <= MAX_LOG_SIZE_BYTES) return

        val backupFile = File(dir, ROTATED_LOG_FILE_NAME)
        if (backupFile.exists()) {
            backupFile.delete()
        }
        val renamed = activeFile.renameTo(backupFile)
        if (!renamed) {
            runCatching {
                activeFile.copyTo(backupFile, overwrite = true)
                activeFile.delete()
            }
        }
    }

    private fun formatStackTrace(throwable: Throwable): String {
        val sw = StringWriter()
        PrintWriter(sw).use { pw ->
            throwable.printStackTrace(pw)
        }
        return redact(sw.toString())
    }
}

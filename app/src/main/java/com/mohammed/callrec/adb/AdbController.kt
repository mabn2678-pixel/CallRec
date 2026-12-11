// app/src/main/java/com/mohammed/callrec/adb/AdbController.kt
package com.mohammed.callrec.adb

import android.content.Context
import android.os.Build
import com.mohammed.callrec.BuildConfig
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.shell.ShellBinderBridge
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class AdbLinkState {
    IDLE,
    DISCOVERING,
    CONNECTING,
    LAUNCHING_SHELL,
    CONNECTED,
    PAIRING,
    FAILED,
    AUTO_PAUSED
}

data class ExecResult(
    val ok: Boolean,
    val exitCode: Int,
    val output: String,
    val error: String = ""
)

/**
 * Orchestrates local Wireless ADB pairing, strict-timeout discovery/TLS handshake/device check,
 * immediate-exit detached UID-2000 shell daemon launch, automatic manager reset on timeouts,
 * full `/data/local/tmp/callrec_shell.log` capture if Binder doesn't arrive within 6s,
 * and live step-by-step reporting in [recentAttempts].
 *
 * All UI entry points ([requestReconnect], [useManualPort], [clearManualPort], [pair]) are
 * strictly non-blocking and never acquire locks or perform I/O on the Main Thread.
 */
object AdbController {

    private const val TAG = "AdbController"
    private const val TARGET_PACKAGE = "com.mohammed.callrec"
    private const val SHELL_LOG_PATH = "/data/local/tmp/callrec_shell.log"

    // مهل زمنية صارمة لكل خطوة لمنع أي تعليق أو تجميد
    private const val MDNS_DISCOVERY_TIMEOUT_MS: Long = 3_000L
    private const val TCP_PROBE_TIMEOUT_MS: Int = 2_000
    private const val TLS_HANDSHAKE_TIMEOUT_MS: Long = 5_000L
    private const val EXEC_TIMEOUT_MS: Long = 4_000L
    private const val DEVICE_VERIFY_TIMEOUT_MS: Long = 4_000L
    private const val SPAWN_READ_TIMEOUT_MS: Long = 2_000L
    private const val SHELL_READY_TIMEOUT_MS: Long = 6_000L
    private const val SHELL_LOG_READ_TIMEOUT_MS: Long = 3_000L
    private const val PAIRING_ENDPOINT_WAIT_MS: Long = 5_000L
    private const val PAIRING_POLL_INTERVAL_MS: Long = 200L

    const val MAX_AUTO_FAILURES: Int = 3
    const val CONNECTED_MESSAGE: String = "خدمة الشيل شغالة وجاهزة — تقدر تقفل الواي فاي"

    private val DANGEROUS_APK_PATH_CHARS: Set<Char> = setOf(
        ';', '|', '&', '$', '`', '\n', '\r', '\'', '"', '\\', '(', ')', '<', '>'
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val blockingIoExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "callrec-adb-io").apply { isDaemon = true }
    }
    private val bridgeListenerAttached = AtomicBoolean(false)
    private val connectionRunning = AtomicBoolean(false)

    @Volatile
    private var activeConnectJob: Job? = null

    @Volatile
    private var nsdDiscovery: AdbNsdDiscovery? = null

    private val _state = MutableStateFlow(AdbLinkState.IDLE)
    val state: StateFlow<AdbLinkState> = _state.asStateFlow()

    private val _statusMessage = MutableStateFlow("في انتظار تشغيل خدمة الشيل")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _lastError = MutableStateFlow("")
    val lastError: StateFlow<String> = _lastError.asStateFlow()

    private val _autoFailureCount = MutableStateFlow(0)
    val autoFailureCount: StateFlow<Int> = _autoFailureCount.asStateFlow()

    private val attemptsLock = Any()
    private val attemptTimeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val _recentAttempts = MutableStateFlow<List<String>>(emptyList())
    val recentAttempts: StateFlow<List<String>> = _recentAttempts.asStateFlow()

    private fun recordAttempt(message: String) {
        val clean = message.trim()
        if (clean.isEmpty()) return
        synchronized(attemptsLock) {
            val stamp = attemptTimeFormat.format(Date())
            val entry = "[$stamp] $clean"
            _recentAttempts.value = (listOf(entry) + _recentAttempts.value).take(40)
        }
    }

    /**
     * Returns true whenever the UID-2000 shell Binder is alive — even if Wi-Fi and ADB are off.
     */
    fun healthy(): Boolean = ShellBinderBridge.isAlive()

    fun attachBridgeListener(context: Context) {
        val appContext = context.applicationContext
        if (!bridgeListenerAttached.compareAndSet(false, true)) return

        ShellBinderBridge.setStateListener { alive ->
            if (alive) {
                _autoFailureCount.value = 0
                _lastError.value = ""
                _state.value = AdbLinkState.CONNECTED
                _statusMessage.value = CONNECTED_MESSAGE
                recordAttempt("وصل Shell Binder بنجاح — فصل ADB وإيقاف mDNS")
                AdbNotifier.cancelDown(appContext)
                scope.launch(Dispatchers.IO) {
                    disconnectAdbOnly(appContext)
                }
                AdbLinkService.stop(appContext)
            } else {
                _state.value = AdbLinkState.FAILED
                _statusMessage.value = "انقطع الاتصال بخدمة الشيل"
                recordAttempt("انقطع الاتصال بخدمة الشيل (binderDied)")
            }
        }

        if (healthy()) {
            _state.value = AdbLinkState.CONNECTED
            _statusMessage.value = CONNECTED_MESSAGE
        }
    }

    fun discovery(context: Context): AdbNsdDiscovery {
        nsdDiscovery?.let { return it }
        return synchronized(this) {
            nsdDiscovery?.let { return it }
            AdbNsdDiscovery(context.applicationContext).also { nsdDiscovery = it }
        }
    }

    /**
     * Executes a shell command over the active local ADB connection by opening `"shell:"`
     * (avoiding `libadb-android`'s `BufferOverflowException` on long destination strings) and
     * writing `"$command; __ec=$?; echo \"${marker}:\${__ec}\"; exit\n"` to `openOutputStream()`.
     *
     * Enforces a strict wall-clock timeout (default 4 seconds): on timeout, closes the active
     * [AdbStream] immediately, resets [CallRecAdbManager], and returns a timeout error.
     */
    fun exec(
        context: Context,
        command: String,
        timeoutMs: Long = EXEC_TIMEOUT_MS
    ): ExecResult {
        val marker = "__CALLREC_END_${UUID.randomUUID().toString().replace("-", "").take(12)}__"
        val payload = "$command; __ec=\$?; echo \"${marker}:\${__ec}\"; exit\n"
        val markerLineRegex = Regex("""${Regex.escape(marker)}:(-?\d+)\s*$""")

        val manager = runCatching { CallRecAdbManager.getInstance(context) }.getOrElse { error ->
            val msg = "تعذر تهيئة CallRecAdbManager: ${error.message ?: error.javaClass.simpleName}"
            AppLogger.e(TAG, msg, error)
            return ExecResult(ok = false, exitCode = -1, output = "", error = msg)
        }

        val streamRef = AtomicReference<AdbStream?>(null)
        val collected = StringBuffer()

        val future = blockingIoExecutor.submit(Callable<ExecResult> {
            val stream = runCatching { manager.openStream("shell:") }.getOrElse { error ->
                val msg = "فشل فتح قناة shell: عبر ADB: ${error.message ?: error.javaClass.simpleName}"
                AppLogger.w(TAG, msg)
                return@Callable ExecResult(ok = false, exitCode = -1, output = "", error = msg)
            }
            streamRef.set(stream)

            var streamIoError: String? = null

            try {
                val output = stream.openOutputStream()
                output.write(payload.toByteArray(StandardCharsets.UTF_8))
                output.flush()

                val input = stream.openInputStream()
                val buffer = ByteArray(4096)
                while (!Thread.currentThread().isInterrupted) {
                    val readCount = try {
                        input.read(buffer)
                    } catch (ioe: IOException) {
                        // نمسك IOException داخل حلقة القراءة دون رمي النص المقروء بالفعل
                        streamIoError = ioe.message ?: ioe.javaClass.simpleName
                        break
                    }
                    if (readCount < 0) break
                    if (readCount > 0) {
                        val chunk = String(buffer, 0, readCount, StandardCharsets.UTF_8)
                        collected.append(chunk)
                        val normalized = collected.toString().replace("\r\n", "\n").replace("\r", "\n")
                        // نتوقف فور وصول السطر الفعلي الذي يبدأ بـ marker:exitCode (دون التأثر بـ echo الخاص بـ PTY)
                        val markerArrived = normalized.lines().any { line ->
                            val trimmed = line.trim()
                            trimmed.startsWith("$marker:") &&
                                trimmed.removePrefix("$marker:").trim().toIntOrNull() != null
                        } || normalized.lines().any { line ->
                            !line.contains("echo ") && markerLineRegex.containsMatchIn(line)
                        }
                        if (markerArrived) {
                            break
                        }
                    }
                }
            } catch (ioe: IOException) {
                streamIoError = ioe.message ?: ioe.javaClass.simpleName
            } finally {
                runCatching { streamRef.getAndSet(null)?.close() }
            }

            val rawText = collected.toString().replace("\r\n", "\n").replace("\r", "\n")
            val lines = rawText.lines()
            var markerLineIndex = -1
            var matchedExitCode: Int? = null
            var inlinePrefixBeforeMarker = ""

            for (idx in lines.indices.reversed()) {
                val line = lines[idx]
                val trimmed = line.trim()
                if (trimmed.startsWith("$marker:")) {
                    val parsed = trimmed.removePrefix("$marker:").trim().toIntOrNull()
                    if (parsed != null) {
                        markerLineIndex = idx
                        matchedExitCode = parsed
                        break
                    }
                }
                if (!line.contains("echo ")) {
                    val match = markerLineRegex.find(line)
                    if (match != null) {
                        val parsed = match.groupValues[1].toIntOrNull()
                        if (parsed != null) {
                            markerLineIndex = idx
                            matchedExitCode = parsed
                            inlinePrefixBeforeMarker = line.substring(0, match.range.first)
                            break
                        }
                    }
                }
            }

            if (markerLineIndex < 0 || matchedExitCode == null) {
                val err = buildString {
                    append("لم تصل علامة نهاية الأمر كاملة من ADB")
                    if (!streamIoError.isNullOrBlank()) {
                        append(" (IOException: $streamIoError)")
                    }
                }
                return@Callable ExecResult(ok = false, exitCode = -1, output = rawText.trim(), error = err)
            }

            val outputLines = buildList {
                for (i in 0 until markerLineIndex) {
                    val line = lines[i]
                    // إزالة سطر echo التفاعلي للـ PTY الذي يكرر الأمر المكتوب والعلامة
                    if (line.contains(marker)) continue
                    add(line)
                }
                if (inlinePrefixBeforeMarker.isNotEmpty() && !inlinePrefixBeforeMarker.contains(marker)) {
                    add(inlinePrefixBeforeMarker)
                }
            }
            val cleanOutput = outputLines.joinToString("\n").trim()

            if (matchedExitCode == 0) {
                ExecResult(ok = true, exitCode = 0, output = cleanOutput)
            } else {
                ExecResult(
                    ok = false,
                    exitCode = matchedExitCode,
                    output = cleanOutput,
                    error = "فشل الأمر برمز خروج $matchedExitCode"
                )
            }
        })

        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            runCatching { streamRef.getAndSet(null)?.close() }
            future.cancel(true)
            // فصل وإعادة إنشاء مدير ADB عند انتهاء المهلة حتى لا يعلق الاتصال للأبد
            CallRecAdbManager.reset()
            val partial = collected.toString().trim()
            val msg = "انتهت مهلة تنفيذ أمر ADB (${timeoutMs / 1000} ثوانٍ) — تم إعادة تهيئة اتصال ADB"
            AppLogger.w(TAG, msg)
            ExecResult(ok = false, exitCode = -1, output = partial, error = msg)
        } catch (error: Throwable) {
            runCatching { streamRef.getAndSet(null)?.close() }
            future.cancel(true)
            val root = error.cause ?: error
            val msg = "خطأ أثناء تنفيذ أمر ADB: ${root.message ?: root.javaClass.simpleName}"
            AppLogger.w(TAG, msg)
            ExecResult(ok = false, exitCode = -1, output = collected.toString().trim(), error = msg)
        }
    }

    /**
     * Spawns `ShellRecorderMain` via an interactive `"shell:"` stream (avoiding `libadb-android`
     * `BufferOverflowException`) by writing the detached launch script to `openOutputStream()`,
     * reading until standalone `SPAWNED` arrives within [SPAWN_READ_TIMEOUT_MS] (2s), and
     * immediately closing the [AdbStream].
     */
    internal fun isSafeApkPath(apkPath: String): Boolean {
        if (!apkPath.startsWith("/data/app/") || !apkPath.endsWith(".apk")) return false
        if (apkPath.contains("..")) return false
        return apkPath.none { ch -> ch in DANGEROUS_APK_PATH_CHARS }
    }

    private fun spawnShellDetached(context: Context, apkPath: String): String {
        if (!isSafeApkPath(apkPath)) {
            AppLogger.e(TAG, "تم رفض مسار APK غير آمن قبل تشغيل app_process")
            return "ERR:UNSAFE_APK_PATH"
        }
        val manager = CallRecAdbManager.getInstance(context)
        val spawnScript = buildString {
            append("CLASSPATH=\"")
            append(apkPath)
            append("\" nohup setsid app_process /system/bin --nice-name=callrec_shell ")
            append("com.mohammed.callrec.shell.ShellRecorderMain </dev/null >")
            append(SHELL_LOG_PATH)
            append(" 2>&1 &\n")
            append("echo SPAWNED\n")
            append("exit\n")
        }

        val streamRef = AtomicReference<AdbStream?>(null)
        val collected = StringBuffer()

        val future = blockingIoExecutor.submit(Callable<String> {
            val stream = manager.openStream("shell:")
            streamRef.set(stream)
            try {
                val output = stream.openOutputStream()
                output.write(spawnScript.toByteArray(StandardCharsets.UTF_8))
                output.flush()

                val input = stream.openInputStream()
                val buffer = ByteArray(1024)
                while (!Thread.currentThread().isInterrupted) {
                    val readCount = try {
                        input.read(buffer)
                    } catch (_: IOException) {
                        break
                    }
                    if (readCount < 0) break
                    if (readCount > 0) {
                        collected.append(String(buffer, 0, readCount, StandardCharsets.UTF_8))
                        val normalized = collected.toString().replace("\r\n", "\n").replace("\r", "\n")
                        // مطابقة سطر SPAWNED الفعلي الناتج عن التنفيذ وليس سطر echo SPAWNED المعاد من الـ PTY
                        if (normalized.lines().any { it.trim() == "SPAWNED" }) {
                            break
                        }
                    }
                }
            } finally {
                runCatching { streamRef.getAndSet(null)?.close() }
            }
            collected.toString().replace("\r\n", "\n").replace("\r", "\n").trim()
        })

        return try {
            val reply = future.get(SPAWN_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            runCatching { streamRef.getAndSet(null)?.close() }
            if (reply.lines().any { it.trim() == "SPAWNED" }) "SPAWNED" else reply.ifBlank { "OK" }
        } catch (_: TimeoutException) {
            runCatching { streamRef.getAndSet(null)?.close() }
            future.cancel(true)
            "TIMEOUT_2S"
        } catch (error: Throwable) {
            runCatching { streamRef.getAndSet(null)?.close() }
            future.cancel(true)
            val root = error.cause ?: error
            "ERR:${root.message ?: root.javaClass.simpleName}"
        }
    }

    /**
     * Verifies that the connected ADB endpoint belongs to THIS exact device by matching both
     * [Build.FINGERPRINT] and `pm path com.mohammed.callrec` within strict timeouts.
     */
    fun isThisDevice(context: Context): Boolean {
        val fpResult = exec(context, "getprop ro.build.fingerprint", timeoutMs = 2_000L)
        if (!fpResult.ok) {
            AppLogger.w(TAG, "فشل التحقق من بصمة الجهاز عبر ADB: ${fpResult.error}")
            return false
        }
        val remoteFingerprint = fpResult.output.lines().lastOrNull()?.trim().orEmpty()
        if (remoteFingerprint != Build.FINGERPRINT) {
            AppLogger.w(TAG, "عدم تطابق بصمة الجهاز مع ADB — تم رفض الاتصال لحماية الخصوصية")
            return false
        }

        val pmResult = exec(context, "pm path $TARGET_PACKAGE", timeoutMs = 2_000L)
        if (!pmResult.ok || !pmResult.output.contains("package:")) {
            AppLogger.w(TAG, "لم يتم العثور على حزمة $TARGET_PACKAGE عبر pm path")
            return false
        }

        return true
    }

    /**
     * Ensures the standalone UID-2000 shell daemon (`ShellRecorderMain`) is running and bound via
     * [ShellBinderBridge] within [SHELL_READY_TIMEOUT_MS] (6s), disconnecting ADB immediately on success.
     *
     * If the Binder does not arrive within 6 seconds, reads the full content of
     * `/data/local/tmp/callrec_shell.log` (3s timeout), logs all of it in [AppLogger], and
     * surfaces the last non-blank line in [recentAttempts].
     */
    fun ensureShell(context: Context): Boolean {
        val appContext = context.applicationContext
        attachBridgeListener(appContext)

        if (ShellBinderBridge.isAlive()) {
            _autoFailureCount.value = 0
            _lastError.value = ""
            _state.value = AdbLinkState.CONNECTED
            _statusMessage.value = CONNECTED_MESSAGE
            recordAttempt("خدمة الشيل حيّة بالفعل — جاهز للتسجيل")
            AdbNotifier.cancelDown(appContext)
            disconnectAdbOnly(appContext)
            return true
        }

        _state.value = AdbLinkState.LAUNCHING_SHELL
        _statusMessage.value = "جاري تشغيل خدمة الشيل المستقلة..."
        recordAttempt("(هـ) إطلاق ShellRecorderMain (مهلة إرسال 2 ثانية + انتظار بايندر 6 ثوانٍ)...")

        val apkPath = resolveApkPath(appContext)
        if (apkPath.isNullOrBlank() || !isSafeApkPath(apkPath)) {
            val msg = "تم رفض مسار حزمة التطبيق غير الصالح أو غير الآمن قبل تشغيل خدمة الشيل"
            _lastError.value = msg
            _state.value = AdbLinkState.FAILED
            recordAttempt("فشل إطلاق الشيل: $msg")
            AppLogger.e(TAG, msg)
            return false
        }

        AppLogger.i(TAG, "إطلاق ShellRecorderMain بشكل منفصل عبر app_process (مسار APK محدد)")
        val spawnStatus = spawnShellDetached(appContext, apkPath)
        when (spawnStatus) {
            "SPAWNED" -> {
                recordAttempt("تم إطلاق ShellRecorderMain (SPAWNED) وإغلاق قناة الشيل — انتظار البايندر (6 ثوانٍ)...")
                AppLogger.i(TAG, "استجابة أمر الإطلاق: SPAWNED — إغلاق القناة وانتظار ShellBinderBridge (6 ثوانٍ)")
            }
            "TIMEOUT_2S" -> {
                recordAttempt("انتهت مهلة قراءة أمر الإطلاق (2 ثانية) — تم إغلاق القناة ومتابعة انتظار البايندر (6 ثوانٍ)...")
                AppLogger.w(TAG, "انتهت مهلة قراءة أمر الإطلاق (2 ثانية) — تم إغلاق القناة ومتابعة انتظار ShellBinderBridge")
            }
            else -> {
                recordAttempt("استجابة إطلاق الشيل ($spawnStatus) — انتظار البايندر (6 ثوانٍ)...")
                AppLogger.i(TAG, "استجابة أمر إطلاق الشيل: $spawnStatus")
            }
        }

        val arrived = ShellBinderBridge.awaitReady(SHELL_READY_TIMEOUT_MS)
        if (arrived) {
            _autoFailureCount.value = 0
            _lastError.value = ""
            _state.value = AdbLinkState.CONNECTED
            _statusMessage.value = CONNECTED_MESSAGE
            recordAttempt("نجح ربط ShellBinderBridge — تم فصل ADB وإيقاف mDNS")
            AdbNotifier.cancelDown(appContext)
            disconnectAdbOnly(appContext)
            AppLogger.i(TAG, "وصل Shell Binder بنجاح — تم فصل ADB وإيقاف NSD تلقائياً")
            return true
        }

        // إذا لم يصل الـ IBinder خلال 6 ثوانٍ: اقرأ محتوى /data/local/tmp/callrec_shell.log بمهلة 3 ثوانٍ
        recordAttempt("لم يصل البايندر خلال 6 ثوانٍ — قراءة $SHELL_LOG_PATH...")
        val shellLogResult = exec(
            context = appContext,
            command = "cat $SHELL_LOG_PATH 2>&1 || echo '(ملف سجل الشيل غير موجود)'",
            timeoutMs = SHELL_LOG_READ_TIMEOUT_MS
        )

        val fullShellLog = shellLogResult.output.trim()
            .takeIf { it.isNotBlank() }
            ?: shellLogResult.error.takeIf { it.isNotBlank() }
            ?: "(ملف سجل الشيل فارغ أو تعذرت قراءته)"

        // طباعة كامل محتوى callrec_shell.log في AppLogger
        AppLogger.e(
            TAG,
            "لم يصل Shell Binder خلال 6 ثوانٍ.\n=== محتوى $SHELL_LOG_PATH ===\n$fullShellLog\n=== نهاية سجل الشيل ==="
        )

        val lastShellLine = fullShellLog
            .lines()
            .lastOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()
            .ifBlank { "(فارغ)" }

        val diagnosticError = "لم يصل Shell Binder خلال 6 ثوانٍ.\nمحتوى $SHELL_LOG_PATH:\n$fullShellLog"
        _lastError.value = diagnosticError
        _state.value = AdbLinkState.FAILED
        _statusMessage.value = "لم يصل Shell Binder خلال 6 ثوانٍ"
        recordAttempt("آخر سطر من callrec_shell.log: $lastShellLine")
        return false
    }

    /**
     * Full local connection flow with live step-by-step reporting in [recentAttempts] and strict
     * per-step timeouts:
     * (أ) mDNS discovery (3s max) — skipped when manual port is set
     * (ب) TCP probe on manual/discovered endpoint (2s max)
     * (ج) ADB TLS handshake `mgr.connect()` (5s max, disconnects & resets manager on timeout)
     * (د) Device verification `isThisDevice` (4s max)
     * (هـ) Immediate-exit spawn of `ShellRecorderMain` (2s max read) + await `ShellBinderBridge` (6s max)
     */
    suspend fun ensureReady(context: Context, isManual: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        attachBridgeListener(appContext)

        if (healthy()) {
            _state.value = AdbLinkState.CONNECTED
            _statusMessage.value = CONNECTED_MESSAGE
            recordAttempt("خدمة الشيل متصلة وجاهزة بالفعل")
            disconnectAdbOnly(appContext)
            return@withContext true
        }

        if (!isManual && _autoFailureCount.value >= MAX_AUTO_FAILURES) {
            _state.value = AdbLinkState.AUTO_PAUSED
            _statusMessage.value = "توقفت المحاولات التلقائية بعد $MAX_AUTO_FAILURES محاولات — اضغط «اتصل دلوقتي»"
            AppLogger.w(TAG, "تم إيقاف المحاولات التلقائية لمنع الإزعاج (وصلت للحد $MAX_AUTO_FAILURES)")
            return@withContext false
        }

        if (!connectionRunning.compareAndSet(false, true)) {
            if (!isManual) {
                return@withContext false
            }
            recordAttempt("إلغاء المحاولة السابقة وإعادة تهيئة اتصال ADB...")
            activeConnectJob?.cancel()
            CallRecAdbManager.reset()
            val waitDeadline = System.currentTimeMillis() + 1_000L
            while (System.currentTimeMillis() < waitDeadline) {
                if (connectionRunning.compareAndSet(false, true)) break
                delay(100L)
            }
            if (!connectionRunning.get()) {
                connectionRunning.set(true)
            }
        }

        try {
            if (healthy()) {
                _state.value = AdbLinkState.CONNECTED
                _statusMessage.value = CONNECTED_MESSAGE
                disconnectAdbOnly(appContext)
                return@withContext true
            }

            _state.value = AdbLinkState.DISCOVERING
            _statusMessage.value = "جاري البحث عن منفذ Wireless Debugging المحلي..."

            val endpointsToTry = resolveEndpointsWithLiveSteps(appContext)
            if (endpointsToTry.isEmpty()) {
                recordFailure(
                    isManual = isManual,
                    reason = "لم يتم العثور على منفذ Wireless Debugging مفتوح محلياً. تأكد من تفعيل تصحيح الأخطاء اللاسلكي أو أدخل المنفذ يدوياً."
                )
                return@withContext false
            }

            _state.value = AdbLinkState.CONNECTING
            var connectedEndpoint: Endpoint? = null
            var lastConnectErr = ""

            for (ep in endpointsToTry) {
                if (!LocalHosts.isLocalAllowed(appContext, ep.host)) continue

                // (ب) فحص TCP (مهلة 2 ثانية)
                recordAttempt("(ب) فحص TCP على ${ep.asAddress()} (مهلة 2 ثانية)...")
                val tcpReachable = runBlockingTimed(TCP_PROBE_TIMEOUT_MS.toLong()) {
                    PortScanner.isTcpPortOpen(ep.host, ep.port, TCP_PROBE_TIMEOUT_MS - 150)
                } == true

                if (!tcpReachable) {
                    lastConnectErr = "المنفذ ${ep.asAddress()} غير مستجيب لـ TCP"
                    recordAttempt("فشل فحص TCP على ${ep.asAddress()} (مغلق أو انتهت المهلة)")
                    continue
                }
                recordAttempt("نجح فحص TCP على ${ep.asAddress()}")

                // (ج) مصافحة ADB TLS (مهلة صارمة 5 ثوانٍ مع إعادة إنشاء المدير عند انتهاء المهلة)
                _statusMessage.value = "جاري مصافحة ADB TLS على ${ep.asAddress()}..."
                recordAttempt("(ج) بدء مصافحة ADB TLS على ${ep.asAddress()} (مهلة 5 ثوانٍ)...")
                AppLogger.i(TAG, "محاولة مصافحة ADB TLS محلياً على ${ep.asAddress()}")

                // إعادة إنشاء مدير نظيف قبل كل مصافحة جديدة لضمان عدم وجود حالة عالقة
                CallRecAdbManager.reset()
                val manager = runCatching { CallRecAdbManager.getInstance(appContext) }.getOrElse { error ->
                    lastConnectErr = "تعذر تهيئة عميل ADB: ${error.message ?: error.javaClass.simpleName}"
                    recordAttempt(lastConnectErr)
                    continue
                }

                val tlsResult = runBlockingTimedWithError(TLS_HANDSHAKE_TIMEOUT_MS) {
                    manager.connect(ep.host, ep.port)
                }

                if (tlsResult.timedOut) {
                    lastConnectErr = "انتهت مهلة مصافحة ADB TLS (5 ثوانٍ) على ${ep.asAddress()} — تم إعادة إنشاء المدير"
                    recordAttempt("انتهت مهلة مصافحة ADB TLS (5 ثوانٍ) على ${ep.asAddress()}")
                    AppLogger.w(TAG, lastConnectErr)
                    CallRecAdbManager.reset()
                    continue
                }

                if (tlsResult.error != null) {
                    val errText = tlsResult.error.message ?: tlsResult.error.javaClass.simpleName
                    lastConnectErr = "خطأ مصافحة TLS على ${ep.asAddress()}: $errText"
                    recordAttempt("فشلت مصافحة ADB TLS على ${ep.asAddress()}: $errText")
                    AppLogger.w(TAG, lastConnectErr)
                    CallRecAdbManager.reset()
                    continue
                }

                if (tlsResult.value == true) {
                    recordAttempt("نجحت مصافحة ADB TLS على ${ep.asAddress()}")
                    connectedEndpoint = ep
                    break
                } else {
                    lastConnectErr = "رفض خادم ADB الاتصال على ${ep.asAddress()} (قد يحتاج إعادة اقتران)"
                    recordAttempt("فشلت مصافحة ADB TLS على ${ep.asAddress()}: لم يُقبل الاتصال")
                    CallRecAdbManager.reset()
                }
            }

            if (connectedEndpoint == null) {
                nsdDiscovery?.forgetConnectEndpoint()
                recordFailure(
                    isManual = isManual,
                    reason = lastConnectErr.ifBlank {
                        "تعذر الاتصال بأي منفذ ADB محلي — تأكد من إتمام الاقتران وتفعيل Wireless Debugging."
                    }
                )
                return@withContext false
            }

            // (د) التحقق من الجهاز isThisDevice (مهلة 4 ثوانٍ)
            _statusMessage.value = "جاري التحقق من هوية الجهاز..."
            recordAttempt("(د) التحقق من الجهاز isThisDevice (مهلة 4 ثوانٍ)...")
            val verifiedResult = runBlockingTimedWithError(DEVICE_VERIFY_TIMEOUT_MS) {
                isThisDevice(appContext)
            }
            if (verifiedResult.timedOut || verifiedResult.value != true) {
                val reason = if (verifiedResult.timedOut) {
                    CallRecAdbManager.reset()
                    "انتهت مهلة التحقق من الجهاز isThisDevice (4 ثوانٍ)"
                } else {
                    "فشل التحقق من هوية الجهاز المحلي عبر ADB (isThisDevice)"
                }
                recordAttempt("فشل التحقق من الجهاز: $reason")
                disconnectAdbOnly(appContext)
                recordFailure(isManual = isManual, reason = reason)
                return@withContext false
            }
            recordAttempt("نجح التحقق من هوية الجهاز المحلي")

            AppSettings.adbLastHost = connectedEndpoint.host
            AppSettings.adbLastPort = connectedEndpoint.port

            // (هـ) إطلاق ShellRecorderMain (2 ثانية) وانتظار ShellBinderBridge (6 ثوانٍ)
            val shellReady = ensureShell(appContext)
            if (!shellReady) {
                disconnectAdbOnly(appContext)
                recordFailure(isManual = isManual, reason = _lastError.value.ifBlank { "فشل تشغيل خدمة الشيل" })
                return@withContext false
            }

            true
        } finally {
            connectionRunning.set(false)
        }
    }

    /**
     * Disconnects and resets the temporary ADB client and stops [AdbNsdDiscovery] without ever
     * blocking the caller, while keeping the UID-2000 shell daemon running untouched.
     */
    fun disconnectAdbOnly(context: Context) {
        runCatching { nsdDiscovery?.stopAll() }
        CallRecAdbManager.reset()
        AppLogger.i(TAG, "تم إغلاق وإعادة تهيئة اتصال ADB وإيقاف NSD مع بقاء خدمة الشيل نشطة")
    }

    /**
     * Strictly non-blocking UI trigger ("اتصل دلوقتي").
     * Dispatches immediately to [Dispatchers.IO] without touching any lock on the Main Thread.
     */
    fun requestReconnect(context: Context) {
        val appContext = context.applicationContext
        _autoFailureCount.value = 0
        _lastError.value = ""
        activeConnectJob?.cancel()
        activeConnectJob = scope.launch(Dispatchers.IO) {
            recordAttempt("بدء محاولة اتصال يدوية (اتصل دلوقتي)")
            AppLogger.i(TAG, "طلب اتصال يدوي من المستخدم — تصفير عداد المحاولات")
            ensureReady(appContext, isManual = true)
        }
    }

    /**
     * Strictly non-blocking manual port setter + immediate reconnect on [Dispatchers.IO].
     */
    fun useManualPort(context: Context, port: Int) {
        val appContext = context.applicationContext
        val sanitized = port.coerceIn(0, 65535)
        _autoFailureCount.value = 0
        _lastError.value = ""
        activeConnectJob?.cancel()
        activeConnectJob = scope.launch(Dispatchers.IO) {
            AppSettings.init(appContext)
            AppSettings.adbManualPort = sanitized
            recordAttempt("تطبيق منفذ الاتصال اليدوي: $sanitized")
            AppLogger.i(TAG, "حفظ منفذ ADB يدوي ($sanitized) وإعادة المحاولة")
            ensureReady(appContext, isManual = true)
        }
    }

    /**
     * Backward-compatible alias for [useManualPort].
     */
    fun setManualPortAndReconnect(context: Context, port: Int) {
        useManualPort(context, port)
    }

    /**
     * Strictly non-blocking manual port clear on [Dispatchers.IO].
     */
    fun clearManualPort(context: Context) {
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            AppSettings.init(appContext)
            AppSettings.adbManualPort = 0
            recordAttempt("تم مسح منفذ الاتصال اليدوي")
            AppLogger.i(TAG, "تم مسح منفذ ADB اليدوي")
        }
    }

    fun pair(
        context: Context,
        code: String,
        onFinished: (() -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        val sanitizedCode = code.trim()
        if (!Regex("^\\d{6}$").matches(sanitizedCode)) {
            scope.launch(Dispatchers.IO) {
                AppLogger.w(TAG, "رفض محاولة الاقتران: الكود ليس 6 أرقام")
                recordAttempt("رفض الاقتران: الكود يجب أن يتكون من 6 أرقام")
                AdbNotifier.showPairResult(
                    context = appContext,
                    success = false,
                    message = "كود الاقتران يجب أن يتكون من 6 أرقام."
                )
                onFinished?.invoke()
            }
            return
        }

        scope.launch(Dispatchers.IO) {
            try {
                _state.value = AdbLinkState.PAIRING
                _statusMessage.value = "جاري الاقتران المحلي بـ Wireless Debugging..."
                recordAttempt("بدء الاقتران بكود الـ 6 أرقام — البحث عن منفذ الاقتران عبر mDNS...")

                val nsd = discovery(appContext)
                nsd.ensureRunning()

                val endpoint = awaitPairingEndpoint(nsd)
                if (endpoint == null || !endpoint.usable) {
                    val msg = "لم يتم العثور على منفذ الاقتران تلقائياً. تأكد من بقاء نافذة «إقران الجهاز برمز إقران» مفتوحة ثم أعد المحاولة."
                    _lastError.value = msg
                    _state.value = AdbLinkState.FAILED
                    recordAttempt("فشل الاقتران: لم يُكتشف منفذ الاقتران عبر mDNS")
                    AppLogger.w(TAG, msg)
                    AdbNotifier.showPairResult(appContext, success = false, message = msg)
                    return@launch
                }

                recordAttempt("إرسال كود الاقتران إلى ${endpoint.asAddress()}...")
                AppLogger.i(TAG, "بدء اقتران Wireless ADB على ${endpoint.asAddress()}")
                CallRecAdbManager.reset()
                val manager = CallRecAdbManager.getInstance(appContext)

                val pairOutcome = runBlockingTimedWithError(5_000L) {
                    manager.pair(endpoint.host, endpoint.port, sanitizedCode)
                }

                if (pairOutcome.timedOut || pairOutcome.error != null) {
                    CallRecAdbManager.reset()
                    val errMsg = if (pairOutcome.timedOut) {
                        "انتهت مهلة الاقتران (5 ثوانٍ) على ${endpoint.asAddress()}"
                    } else {
                        "فشل الاقتران: ${pairOutcome.error?.message ?: pairOutcome.error?.javaClass?.simpleName}"
                    }
                    _lastError.value = errMsg
                    _state.value = AdbLinkState.FAILED
                    recordAttempt(errMsg)
                    AppLogger.e(TAG, errMsg, pairOutcome.error)
                    AdbNotifier.showPairResult(appContext, success = false, message = errMsg)
                    return@launch
                }

                if (pairOutcome.value == true) {
                    AppSettings.adbPaired = true
                    AppSettings.adbLastHost = endpoint.host
                    _autoFailureCount.value = 0
                    _lastError.value = ""
                    recordAttempt("نجح الاقتران على ${endpoint.asAddress()} — بدء الاتصال التلقائي...")
                    AppLogger.i(TAG, "نجح اقتران Wireless ADB — جاري تشغيل خدمة الشيل تلقائياً")
                    AdbNotifier.showPairResult(
                        context = appContext,
                        success = true,
                        message = "تم الاقتران بنجاح مع الجهاز المحلي. جاري تشغيل خدمة التسجيل الآن."
                    )
                    // إطلاق الاتصال بعد الاقتران في Job منفصل وقابل للإلغاء إذا ضغط المستخدم "اتصل دلوقتي"
                    activeConnectJob?.cancel()
                    activeConnectJob = scope.launch(Dispatchers.IO) {
                        ensureReady(appContext, isManual = true)
                    }
                } else {
                    CallRecAdbManager.reset()
                    val msg = "لم يُقبل كود الاقتران. تأكد من إدخال الكود الصحيح أثناء فتح نافذة الاقتران."
                    _lastError.value = msg
                    _state.value = AdbLinkState.FAILED
                    recordAttempt("فشل الاقتران على ${endpoint.asAddress()}: لم يُقبل الكود")
                    AppLogger.w(TAG, "رفض خادم ADB كود الاقتران على ${endpoint.asAddress()}")
                    AdbNotifier.showPairResult(appContext, success = false, message = msg)
                }
            } finally {
                onFinished?.invoke()
            }
        }
    }

    /**
     * Generates a comprehensive Arabic diagnostic report without exposing any keys, certificates,
     * or pairing codes. Safe to invoke on [Dispatchers.IO].
     */
    fun diagnostics(context: Context): String {
        val appContext = context.applicationContext
        val nsd = nsdDiscovery
        val localHosts = LocalHosts.ordered(appContext)
        val binderAlive = healthy()
        val attemptsSnapshot = _recentAttempts.value.take(15)

        return buildString {
            appendLine("=== تقرير تشخيص CallRec ===")
            appendLine("الإصدار: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("الجهاز: ${Build.MANUFACTURER} ${Build.MODEL} — Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("حالة خدمة الشيل (Binder): ${if (binderAlive) "متصلة وجاهزة" else "غير متصلة"}")
            appendLine("وصف خدمة الشيل: ${ShellBinderBridge.describe()}")
            appendLine("آخر حدث للبايندر: ${ShellBinderBridge.lastEvent.value}")
            appendLine("حالة مدير ADB: ${_state.value} — ${_statusMessage.value}")
            appendLine("الاقتران المحفوظ: ${if (AppSettings.adbPaired) "مقترن" else "غير مقترن"}")
            appendLine("آخر عنوان/منفذ: ${AppSettings.adbLastHost.ifBlank { "غير محدد" }}:${AppSettings.adbLastPort}")
            appendLine("المنفذ اليدوي: ${if (AppSettings.adbManualPort > 0) AppSettings.adbManualPort else "غير محدد"}")
            appendLine("العناوين المحلية المتاحة: ${localHosts.joinToString(", ")}")
            appendLine("نقطة اتصال NSD: ${nsd?.connectEndpoint?.value?.asAddress() ?: "غير مكتشفة"}")
            appendLine("نقطة إقران NSD: ${nsd?.pairingEndpoint?.value?.asAddress() ?: "غير مكتشفة"}")
            appendLine("عداد إخفاقات المحاولات التلقائية: ${_autoFailureCount.value} / $MAX_AUTO_FAILURES")
            if (_lastError.value.isNotBlank()) {
                appendLine("آخر خطأ / سجل الشيل:")
                appendLine(_lastError.value)
            }
            if (attemptsSnapshot.isNotEmpty()) {
                appendLine("--- آخر المحاولات ---")
                attemptsSnapshot.forEach { appendLine(it) }
            }
        }.trim()
    }

    private suspend fun resolveEndpointsWithLiveSteps(context: Context): List<Endpoint> {
        val candidates = LinkedHashSet<Endpoint>()
        val hosts = LocalHosts.ordered(context)

        // 1) إذا أدخل المستخدم منفذاً يدوياً: نستخدمه مباشرة ولا نشغّل mDNS ولا PortScanner
        val manualPort = AppSettings.adbManualPort
        if (manualPort in 1..65535) {
            recordAttempt("(أ) استخدام المنفذ اليدوي $manualPort مباشرة (تجاوز mDNS و PortScanner)")
            hosts.forEach { host -> candidates.add(Endpoint(host, manualPort)) }
            return candidates.filter { it.usable }
        }

        // 2) (أ) البحث بـ mDNS (مهلة قصوى 3 ثوانٍ)
        recordAttempt("(أ) بدء البحث بـ mDNS (مهلة 3 ثوانٍ)...")
        val nsd = discovery(context)
        nsd.ensureRunning()

        var discovered = nsd.connectEndpoint.value
        if (discovered == null) {
            discovered = withTimeoutOrNull(MDNS_DISCOVERY_TIMEOUT_MS) {
                while (true) {
                    val current = nsd.connectEndpoint.value
                    if (current != null && current.usable) return@withTimeoutOrNull current
                    delay(150L)
                }
                @Suppress("UNREACHABLE_CODE")
                null
            }
        }

        if (discovered != null && discovered.usable) {
            recordAttempt("اكتشف mDNS نقطة الاتصال: ${discovered.asAddress()}")
            candidates.add(discovered)
            // لا نشغّل PortScanner أبداً إذا وجد mDNS منفذاً
            return candidates.filter { it.usable }
        }

        recordAttempt("انتهت مهلة mDNS (3 ثوانٍ) دون اكتشاف منفذ اتصال")

        // 3) آخر مضيف ومنفذ ناجح (إن وُجد)
        val lastHost = AppSettings.adbLastHost
        val lastPort = AppSettings.adbLastPort
        if (lastHost.isNotBlank() && lastPort in 1..65535 && LocalHosts.isLocalAllowed(context, lastHost)) {
            recordAttempt("إضافة آخر منفذ ناجح محفوظ: $lastHost:$lastPort")
            candidates.add(Endpoint(lastHost, lastPort))
        }

        // 4) PortScanner الاحتياطي فقط عندما لا يوجد منفذ يدوي ولم يجد mDNS منفذاً (مهلة قصوى 5 ثوانٍ)
        recordAttempt("بدء فحص المنافذ الاحتياطي PortScanner (حد أقصى 5 ثوانٍ)...")
        val scanned = PortScanner.scan(
            hosts = hosts,
            maxDurationMs = PortScanner.MAX_SCAN_DURATION_MS
        )
        recordAttempt("انتهى PortScanner — المنافذ المفتوحة: ${scanned.size}")
        candidates.addAll(scanned)

        return candidates.filter { it.usable }
    }

    private fun resolveApkPath(context: Context): String? {
        val localSource = context.applicationInfo.sourceDir?.takeIf { it.isNotBlank() }
        val pmResult = exec(context, "pm path $TARGET_PACKAGE", timeoutMs = 2_500L)
        if (pmResult.ok) {
            val paths = pmResult.output.lines()
                .map { it.trim() }
                .filter { it.startsWith("package:") }
                .map { it.removePrefix("package:").trim() }
                .filter { it.isNotEmpty() }
            val baseApk = paths.firstOrNull { it.endsWith("base.apk") } ?: paths.firstOrNull()
            if (!baseApk.isNullOrBlank()) {
                return baseApk
            }
        }
        return localSource
    }

    private fun recordFailure(isManual: Boolean, reason: String) {
        _lastError.value = reason
        if (!isManual) {
            val next = _autoFailureCount.value + 1
            _autoFailureCount.value = next
            if (next >= MAX_AUTO_FAILURES) {
                _state.value = AdbLinkState.AUTO_PAUSED
                _statusMessage.value = "توقفت المحاولات التلقائية بعد $MAX_AUTO_FAILURES محاولات — اضغط «اتصل دلوقتي»"
            } else {
                _state.value = AdbLinkState.FAILED
                _statusMessage.value = "فشل الاتصال ($next/$MAX_AUTO_FAILURES)"
            }
        } else {
            _state.value = AdbLinkState.FAILED
            _statusMessage.value = "فشل الاتصال اليدوي"
        }
        recordAttempt("انتهت المحاولة بالفشل: ${reason.lines().firstOrNull().orEmpty()}")
        AppLogger.w(TAG, "إخفاق الاتصال بـ ADB (manual=$isManual, count=${_autoFailureCount.value}): $reason")
    }

    private suspend fun awaitPairingEndpoint(nsd: AdbNsdDiscovery): Endpoint? {
        return withTimeoutOrNull(PAIRING_ENDPOINT_WAIT_MS) {
            while (true) {
                val current = nsd.pairingEndpoint.value
                if (current != null && current.usable) {
                    return@withTimeoutOrNull current
                }
                delay(PAIRING_POLL_INTERVAL_MS)
            }
            @Suppress("UNREACHABLE_CODE")
            null
        } ?: nsd.pairingEndpoint.value
    }

    private data class TimedOutcome<T>(
        val value: T? = null,
        val timedOut: Boolean = false,
        val error: Throwable? = null
    )

    private fun <T> runBlockingTimed(timeoutMs: Long, block: () -> T): T? {
        val outcome = runBlockingTimedWithError(timeoutMs, block)
        return if (!outcome.timedOut && outcome.error == null) outcome.value else null
    }

    private fun <T> runBlockingTimedWithError(timeoutMs: Long, block: () -> T): TimedOutcome<T> {
        val future = blockingIoExecutor.submit(Callable { block() })
        return try {
            val value = future.get(timeoutMs, TimeUnit.MILLISECONDS)
            TimedOutcome(value = value)
        } catch (_: TimeoutException) {
            future.cancel(true)
            TimedOutcome(timedOut = true)
        } catch (error: Throwable) {
            val cause = error.cause ?: error
            TimedOutcome(error = cause)
        }
    }
}

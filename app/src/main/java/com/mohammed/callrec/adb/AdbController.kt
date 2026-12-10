// app/src/main/java/com/mohammed/callrec/adb/AdbController.kt
package com.mohammed.callrec.adb

import android.content.Context
import android.os.Build
import com.mohammed.callrec.BuildConfig
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.shell.ShellBinderBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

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
 * Orchestrates local Wireless ADB pairing, device verification, detached shell daemon startup,
 * immediate ADB/NSD teardown once Binder connects, and anti-spam retry capping.
 */
object AdbController {

    private const val TAG = "AdbController"
    private const val TARGET_PACKAGE = "com.mohammed.callrec"
    private const val SHELL_LOG_PATH = "/data/local/tmp/callrec_shell.log"
    private const val SHELL_READY_TIMEOUT_MS: Long = 9_000L
    private const val PAIRING_ENDPOINT_WAIT_MS: Long = 5_000L
    private const val PAIRING_POLL_INTERVAL_MS: Long = 200L

    const val MAX_AUTO_FAILURES: Int = 3
    const val CONNECTED_MESSAGE: String = "خدمة الشيل شغالة وجاهزة — تقدر تقفل الواي فاي"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connectMutex = Mutex()
    private val bridgeListenerAttached = AtomicBoolean(false)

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
            _recentAttempts.value = (listOf(entry) + _recentAttempts.value).take(25)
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
                recordAttempt("تم ربط خدمة الشيل بنجاح — فصل ADB تلقائياً")
                AdbNotifier.cancelDown(appContext)
                disconnectAdbOnly(appContext)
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
     * Executes a shell command over the active local ADB connection with a dynamic per-call
     * end marker (`$command; __ec=$?; echo "${marker}:${__ec}"`).
     *
     * Catches [IOException] inside the read loop without discarding text already read, and accepts
     * the result ONLY if the full marker arrived on the last non-blank line with exit code 0.
     */
    fun exec(context: Context, command: String): ExecResult {
        val marker = "__CALLREC_END_${UUID.randomUUID().toString().replace("-", "").take(12)}__"
        val wrapped = "$command; __ec=\$?; echo \"${marker}:\${__ec}\""

        val manager = runCatching { CallRecAdbManager.getInstance(context) }.getOrElse { error ->
            val msg = "تعذر تهيئة CallRecAdbManager: ${error.message ?: error.javaClass.simpleName}"
            AppLogger.e(TAG, msg, error)
            return ExecResult(ok = false, exitCode = -1, output = "", error = msg)
        }

        val stream = runCatching { manager.openStream("shell:$wrapped") }.getOrElse { error ->
            val msg = "فشل فتح قناة shell عبر ADB: ${error.message ?: error.javaClass.simpleName}"
            AppLogger.w(TAG, msg)
            return ExecResult(ok = false, exitCode = -1, output = "", error = msg)
        }

        val collected = StringBuilder()
        var streamIoError: String? = null

        try {
            val input = stream.openInputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val readCount = try {
                    input.read(buffer)
                } catch (ioe: IOException) {
                    // نمسك IOException داخل حلقة القراءة دون رمي النص المقروء بالفعل
                    streamIoError = ioe.message ?: ioe.javaClass.simpleName
                    break
                }
                if (readCount < 0) break
                if (readCount > 0) {
                    collected.append(String(buffer, 0, readCount, StandardCharsets.UTF_8))
                }
            }
        } finally {
            runCatching { stream.close() }
        }

        val rawText = collected.toString().replace("\r\n", "\n").replace("\r", "\n")
        val nonBlankLines = rawText.lines().dropLastWhile { it.isBlank() }
        val lastLine = nonBlankLines.lastOrNull()?.trim().orEmpty()
        val expectedPrefix = "$marker:"

        if (!lastLine.startsWith(expectedPrefix)) {
            val err = buildString {
                append("لم تصل علامة نهاية الأمر كاملة من ADB")
                if (!streamIoError.isNullOrBlank()) {
                    append(" (IOException: $streamIoError)")
                }
            }
            return ExecResult(ok = false, exitCode = -1, output = rawText.trim(), error = err)
        }

        val exitCode = lastLine.removePrefix(expectedPrefix).trim().toIntOrNull() ?: -1
        val cleanOutput = nonBlankLines.dropLast(1).joinToString("\n").trim()

        return if (exitCode == 0) {
            ExecResult(ok = true, exitCode = 0, output = cleanOutput)
        } else {
            ExecResult(
                ok = false,
                exitCode = exitCode,
                output = cleanOutput,
                error = "فشل الأمر برمز خروج $exitCode"
            )
        }
    }

    /**
     * Verifies that the connected ADB endpoint belongs to THIS exact device by matching both
     * [Build.FINGERPRINT] and `pm path com.mohammed.callrec`.
     */
    fun isThisDevice(context: Context): Boolean {
        val fpResult = exec(context, "getprop ro.build.fingerprint")
        if (!fpResult.ok) {
            AppLogger.w(TAG, "فشل التحقق من بصمة الجهاز عبر ADB: ${fpResult.error}")
            return false
        }
        val remoteFingerprint = fpResult.output.lines().lastOrNull()?.trim().orEmpty()
        if (remoteFingerprint != Build.FINGERPRINT) {
            AppLogger.w(TAG, "عدم تطابق بصمة الجهاز مع ADB — تم رفض الاتصال لحماية الخصوصية")
            return false
        }

        val pmResult = exec(context, "pm path $TARGET_PACKAGE")
        if (!pmResult.ok || !pmResult.output.contains("package:")) {
            AppLogger.w(TAG, "لم يتم العثور على حزمة $TARGET_PACKAGE عبر pm path")
            return false
        }

        return true
    }

    /**
     * Ensures the standalone UID-2000 shell daemon (`ShellRecorderMain`) is running and bound via
     * [ShellBinderBridge], then disconnects ADB and stops mDNS immediately.
     */
    fun ensureShell(context: Context): Boolean {
        val appContext = context.applicationContext
        attachBridgeListener(appContext)

        if (ShellBinderBridge.isAlive()) {
            _autoFailureCount.value = 0
            _lastError.value = ""
            _state.value = AdbLinkState.CONNECTED
            _statusMessage.value = CONNECTED_MESSAGE
            AdbNotifier.cancelDown(appContext)
            disconnectAdbOnly(appContext)
            return true
        }

        _state.value = AdbLinkState.LAUNCHING_SHELL
        _statusMessage.value = "جاري تشغيل خدمة الشيل المستقلة..."

        val apkPath = resolveApkPath(appContext)
        if (apkPath.isNullOrBlank()) {
            val msg = "تعذر تحديد مسار حزمة التطبيق لتشغيل خدمة الشيل"
            _lastError.value = msg
            _state.value = AdbLinkState.FAILED
            AppLogger.e(TAG, msg)
            return false
        }

        val escapedApk = apkPath.replace("\"", "\\\"")
        val launchCommand =
            "apk=\"$escapedApk\"; " +
                "nohup setsid sh -c 'CLASSPATH=\"\$apk\" app_process /system/bin --nice-name=callrec_shell " +
                "com.mohammed.callrec.shell.ShellRecorderMain </dev/null >/data/local/tmp/callrec_shell.log 2>&1' " +
                "</dev/null >/dev/null 2>&1 &"

        AppLogger.i(TAG, "إطلاق ShellRecorderMain بشكل منفصل عبر app_process")
        val launchResult = exec(appContext, launchCommand)
        if (!launchResult.ok) {
            AppLogger.w(TAG, "تحذير عند إرسال أمر تشغيل الشيل: ${launchResult.error}")
        }

        val arrived = ShellBinderBridge.awaitReady(SHELL_READY_TIMEOUT_MS)
        if (arrived) {
            _autoFailureCount.value = 0
            _lastError.value = ""
            _state.value = AdbLinkState.CONNECTED
            _statusMessage.value = CONNECTED_MESSAGE
            AdbNotifier.cancelDown(appContext)
            disconnectAdbOnly(appContext)
            AppLogger.i(TAG, "وصل Shell Binder بنجاح — تم فصل ADB وإيقاف NSD تلقائياً")
            return true
        }

        // إذا لم يصل البايندر: اقرأ آخر 12 سطراً من سجل الشيل عبر exec وسجّلها في lastError
        val tailResult = exec(appContext, "tail -n 12 $SHELL_LOG_PATH 2>/dev/null || echo '(سجل الشيل فارغ)'")
        val tailOutput = tailResult.output.ifBlank { tailResult.error.ifBlank { "لم يصل البايندر خلال 9 ثوانٍ" } }
        val diagnosticError = "لم يصل Shell Binder خلال 9 ثوانٍ.\nآخر 12 سطراً من سجل الشيل:\n$tailOutput"
        _lastError.value = diagnosticError
        _state.value = AdbLinkState.FAILED
        _statusMessage.value = "فشل ربط خدمة الشيل"
        AppLogger.e(TAG, diagnosticError)
        return false
    }

    /**
     * Full local connection flow: skips immediately if [healthy], enforces [MAX_AUTO_FAILURES] for
     * background/automatic attempts, connects locally, verifies [isThisDevice], and launches shell.
     */
    suspend fun ensureReady(context: Context, isManual: Boolean = false): Boolean {
        val appContext = context.applicationContext
        attachBridgeListener(appContext)

        if (healthy()) {
            _state.value = AdbLinkState.CONNECTED
            _statusMessage.value = CONNECTED_MESSAGE
            disconnectAdbOnly(appContext)
            return true
        }

        if (!isManual && _autoFailureCount.value >= MAX_AUTO_FAILURES) {
            _state.value = AdbLinkState.AUTO_PAUSED
            _statusMessage.value = "توقفت المحاولات التلقائية بعد $MAX_AUTO_FAILURES محاولات — اضغط «اتصل دلوقتي»"
            AppLogger.w(TAG, "تم إيقاف المحاولات التلقائية لمنع الإزعاج (وصلت للحد $MAX_AUTO_FAILURES)")
            return false
        }

        return connectMutex.withLock {
            if (healthy()) {
                _state.value = AdbLinkState.CONNECTED
                _statusMessage.value = CONNECTED_MESSAGE
                disconnectAdbOnly(appContext)
                return@withLock true
            }

            _state.value = AdbLinkState.DISCOVERING
            _statusMessage.value = "جاري البحث عن منفذ Wireless Debugging المحلي..."

            val nsd = discovery(appContext)
            nsd.ensureRunning()

            val endpointsToTry = buildCandidateEndpoints(appContext, nsd)
            if (endpointsToTry.isEmpty()) {
                recordFailure(
                    isManual = isManual,
                    reason = "لم يتم العثور على منفذ Wireless Debugging مفتوح محلياً. تأكد من تفعيل تصحيح الأخطاء اللاسلكي."
                )
                return@withLock false
            }

            val manager = runCatching { CallRecAdbManager.getInstance(appContext) }.getOrElse { error ->
                recordFailure(
                    isManual = isManual,
                    reason = "تعذر تهيئة عميل ADB: ${error.message ?: error.javaClass.simpleName}"
                )
                return@withLock false
            }

            _state.value = AdbLinkState.CONNECTING
            var connectedEndpoint: Endpoint? = null
            var lastConnectErr = ""

            for (ep in endpointsToTry) {
                if (!LocalHosts.isLocalAllowed(appContext, ep.host)) continue
                AppLogger.i(TAG, "محاولة الاتصال بـ Wireless ADB محلياً على ${ep.asAddress()}")
                val ok = runCatching {
                    manager.connect(ep.host, ep.port)
                }.getOrElse { error ->
                    lastConnectErr = error.message ?: error.javaClass.simpleName
                    AppLogger.w(TAG, "فشل الاتصال على ${ep.asAddress()}: $lastConnectErr")
                    false
                }
                if (ok) {
                    connectedEndpoint = ep
                    break
                }
            }

            if (connectedEndpoint == null) {
                nsd.forgetConnectEndpoint()
                recordFailure(
                    isManual = isManual,
                    reason = if (lastConnectErr.isNotBlank()) {
                        "تعذر الاتصال بـ Wireless ADB: $lastConnectErr"
                    } else {
                        "تعذر الاتصال بأي منفذ ADB محلي — تأكد من إتمام الاقتران وتفعيل Wireless Debugging."
                    }
                )
                return@withLock false
            }

            if (!isThisDevice(appContext)) {
                disconnectAdbOnly(appContext)
                recordFailure(
                    isManual = isManual,
                    reason = "فشل التحقق من هوية الجهاز المحلي عبر ADB (isThisDevice)"
                )
                return@withLock false
            }

            AppSettings.adbLastHost = connectedEndpoint.host
            AppSettings.adbLastPort = connectedEndpoint.port

            val shellReady = ensureShell(appContext)
            if (!shellReady) {
                disconnectAdbOnly(appContext)
                recordFailure(isManual = isManual, reason = _lastError.value.ifBlank { "فشل تشغيل خدمة الشيل" })
                return@withLock false
            }

            true
        }
    }

    /**
     * Disconnects the temporary ADB socket and stops [AdbNsdDiscovery] while keeping the UID-2000
     * shell daemon running untouched.
     */
    fun disconnectAdbOnly(context: Context) {
        val appContext = context.applicationContext
        runCatching { nsdDiscovery?.stopAll() }
        runCatching {
            val manager = CallRecAdbManager.getInstance(appContext)
            manager.disconnect()
        }.onFailure { error ->
            AppLogger.w(TAG, "ملاحظة أثناء فصل ADB المؤقت: ${error.javaClass.simpleName}")
        }
        AppLogger.i(TAG, "تم إغلاق اتصال ADB وإيقاف NSD مع بقاء خدمة الشيل نشطة")
    }

    /**
     * Triggered explicitly by the user ("اتصل دلوقتي") — resets auto-failure counter and reconnects.
     */
    fun requestReconnect(context: Context) {
        val appContext = context.applicationContext
        _autoFailureCount.value = 0
        _lastError.value = ""
        recordAttempt("طلب اتصال يدوي (اتصل دلوقتي)")
        AppLogger.i(TAG, "طلب اتصال يدوي من المستخدم — تصفير عداد المحاولات")
        AdbLinkService.start(appContext, manual = true)
    }

    /**
     * Saves a manual Wireless Debugging port entered by the user, resets failure counter, and connects.
     */
    fun setManualPortAndReconnect(context: Context, port: Int) {
        val appContext = context.applicationContext
        AppSettings.adbManualPort = port.coerceIn(0, 65535)
        _autoFailureCount.value = 0
        _lastError.value = ""
        recordAttempt("تطبيق منفذ اتصال يدوي: $port")
        AppLogger.i(TAG, "حفظ منفذ ADB يدوي ($port) وإعادة المحاولة")
        AdbLinkService.start(appContext, manual = true)
    }

    fun pair(
        context: Context,
        code: String,
        onFinished: (() -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        val sanitizedCode = code.trim()
        if (!Regex("^\\d{6}$").matches(sanitizedCode)) {
            AppLogger.w(TAG, "رفض محاولة الاقتران: الكود ليس 6 أرقام")
            AdbNotifier.showPairResult(
                context = appContext,
                success = false,
                message = "كود الاقتران يجب أن يتكون من 6 أرقام."
            )
            onFinished?.invoke()
            return
        }

        scope.launch {
            try {
                _state.value = AdbLinkState.PAIRING
                _statusMessage.value = "جاري الاقتران المحلي بـ Wireless Debugging..."
                val nsd = discovery(appContext)
                nsd.ensureRunning()

                val endpoint = awaitPairingEndpoint(nsd)
                if (endpoint == null || !endpoint.usable) {
                    val msg = "لم يتم العثور على منفذ الاقتران تلقائياً. تأكد من بقاء نافذة «إقران الجهاز برمز إقران» مفتوحة ثم أعد المحاولة."
                    _lastError.value = msg
                    _state.value = AdbLinkState.FAILED
                    AppLogger.w(TAG, msg)
                    AdbNotifier.showPairResult(appContext, success = false, message = msg)
                    return@launch
                }

                AppLogger.i(TAG, "بدء اقتران Wireless ADB على ${endpoint.asAddress()}")
                val manager = CallRecAdbManager.getInstance(appContext)
                val paired = runCatching {
                    manager.pair(endpoint.host, endpoint.port, sanitizedCode)
                }.getOrElse { error ->
                    val errMsg = "فشل الاقتران: ${error.message ?: error.javaClass.simpleName}"
                    _lastError.value = errMsg
                    _state.value = AdbLinkState.FAILED
                    AppLogger.e(TAG, "فشل اقتران Wireless ADB على ${endpoint.asAddress()}", error)
                    AdbNotifier.showPairResult(appContext, success = false, message = errMsg)
                    return@launch
                }

                if (paired) {
                    AppSettings.adbPaired = true
                    AppSettings.adbLastHost = endpoint.host
                    _autoFailureCount.value = 0
                    _lastError.value = ""
                    recordAttempt("نجح الاقتران على ${endpoint.asAddress()}")
                    AppLogger.i(TAG, "نجح اقتران Wireless ADB — جاري تشغيل خدمة الشيل تلقائياً")
                    AdbNotifier.showPairResult(
                        context = appContext,
                        success = true,
                        message = "تم الاقتران بنجاح مع الجهاز المحلي. جاري تشغيل خدمة التسجيل الآن."
                    )
                    ensureReady(appContext, isManual = true)
                } else {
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
     * or pairing codes.
     */
    fun diagnostics(context: Context): String {
        val appContext = context.applicationContext
        val nsd = nsdDiscovery
        val localHosts = LocalHosts.ordered(appContext)
        val binderAlive = healthy()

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
                appendLine("آخر خطأ: ${_lastError.value}")
            }
        }.trim()
    }

    private fun resolveApkPath(context: Context): String? {
        val pmResult = exec(context, "pm path $TARGET_PACKAGE")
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
        return context.applicationInfo.sourceDir?.takeIf { it.isNotBlank() }
    }

    private suspend fun buildCandidateEndpoints(
        context: Context,
        nsd: AdbNsdDiscovery
    ): List<Endpoint> {
        val candidates = LinkedHashSet<Endpoint>()
        val hosts = LocalHosts.ordered(context)

        // 1) المنفذ اليدوي إن أدخله المستخدم
        val manualPort = AppSettings.adbManualPort
        if (manualPort in 1..65535) {
            hosts.forEach { host -> candidates.add(Endpoint(host, manualPort)) }
        }

        // 2) نقطة الاتصال المكتشفة عبر NsdManager (مع انتظار قصير إن لم تصل بعد)
        var discovered = nsd.connectEndpoint.value
        if (discovered == null) {
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline && discovered == null) {
                delay(150L)
                discovered = nsd.connectEndpoint.value
            }
        }
        if (discovered != null && discovered.usable) {
            candidates.add(discovered)
        }

        // 3) آخر مضيف ومنفذ ناجح
        val lastHost = AppSettings.adbLastHost
        val lastPort = AppSettings.adbLastPort
        if (lastHost.isNotBlank() && lastPort in 1..65535 && LocalHosts.isLocalAllowed(context, lastHost)) {
            candidates.add(Endpoint(lastHost, lastPort))
        }

        // 4) الفحص الاحتياطي السريع للمنافذ المحلية فقط إذا لم نجد منفذاً عبر mDNS
        if (candidates.isEmpty()) {
            AppLogger.i(TAG, "لم يُكتشف منفذ عبر mDNS — تشغيل PortScanner الاحتياطي محلياً")
            candidates.addAll(PortScanner.scan(hosts))
        }

        return candidates.filter { it.usable }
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
        recordAttempt("فشل الاتصال: $reason")
        AppLogger.w(TAG, "إخفاق الاتصال بـ ADB (manual=$isManual, count=${_autoFailureCount.value}): $reason")
    }

    private suspend fun awaitPairingEndpoint(nsd: AdbNsdDiscovery): Endpoint? {
        val deadline = System.currentTimeMillis() + PAIRING_ENDPOINT_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            val current = nsd.pairingEndpoint.value
            if (current != null && current.usable) {
                return current
            }
            delay(PAIRING_POLL_INTERVAL_MS)
        }
        return nsd.pairingEndpoint.value
    }
}

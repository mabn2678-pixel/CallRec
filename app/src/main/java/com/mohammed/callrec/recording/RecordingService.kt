// app/src/main/java/com/mohammed/callrec/recording/RecordingService.kt
package com.mohammed.callrec.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.CallLog
import android.telephony.PhoneNumberUtils
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mohammed.callrec.MainActivity
import com.mohammed.callrec.R
import com.mohammed.callrec.capture.CaptureBackend
import com.mohammed.callrec.crypto.RecordingCipher
import com.mohammed.callrec.data.RecordingEntity
import com.mohammed.callrec.data.RecordingRepository
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.media.M4aTrimmer
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.settings.LocaleHelper
import com.mohammed.callrec.telephony.CallDirection
import com.mohammed.callrec.telephony.CallEventStore
import com.mohammed.callrec.telephony.CallInfoResolver
import com.mohammed.callrec.telephony.CallLogEntry
import com.mohammed.callrec.telephony.CallLogReader
import com.mohammed.callrec.telephony.CallState
import com.mohammed.callrec.telephony.LastNumberStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Foreground microphone service managing the full local call-recording lifecycle and the
 * interactive silent ongoing call notification (visible during both ringing and active calls):
 * 1. Displays an immediate `IMPORTANCE_DEFAULT` silent notification (sound=null, vibration off)
 *    with a live one-tap Start / Stop Recording action button so One UI shows it expanded right
 *    away in the notification shade.
 * 2. Tracks per-call [manuallyStoppedThisCall] so tapping Stop during ringing cancels pending
 *    auto-start on answer and resets automatically on `IDLE`.
 * 3. Captures audio via UID-2000 [CaptureBackend] (`ShellBinderBridge` / `IRecorderUserService`),
 *    trims outgoing ringtone silence with zero re-encoding via [M4aTrimmer], encrypts via
 *    [RecordingCipher] (AndroidKeyStore AES-256-GCM), and persists metadata in Room.
 */
class RecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()
    private val activeFinalizeJobs = AtomicInteger(0)

    @Volatile
    private var callState: CallState = CallState.IDLE

    @Volatile
    private var isInForeground: Boolean = false

    @Volatile
    private var isRecordingActive: Boolean = false

    @Volatile
    private var manuallyStoppedThisCall: Boolean = false

    @Volatile
    private var activeFile: File? = null

    @Volatile
    private var activePfd: ParcelFileDescriptor? = null

    @Volatile
    private var activeCallStartMs: Long = 0L

    @Volatile
    private var activeRecordingStartMs: Long = 0L

    @Volatile
    private var recordingStartWallMs: Long = 0L

    @Volatile
    private var activePhoneNumber: String = ""

    @Volatile
    private var activeContactName: String? = null

    @Volatile
    private var activeDirection: CallDirection = CallDirection.UNKNOWN

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppSettings.init(applicationContext)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppSettings.init(applicationContext)
        when (intent?.action) {
            ACTION_CALL_RINGING -> {
                val phone = intent.getStringExtra(EXTRA_PHONE_NUMBER).orEmpty().trim()
                val startMs = intent.getLongExtra(EXTRA_STARTED_AT_MS, System.currentTimeMillis())

                callState = CallState.RINGING
                manuallyStoppedThisCall = false
                isRecordingActive = activeFile != null || CaptureBackend.isCapturing()
                activeDirection = CallDirection.INCOMING
                activeCallStartMs = startMs
                if (phone.isNotEmpty()) {
                    if (phone != activePhoneNumber) {
                        activeContactName = null
                    }
                    activePhoneNumber = phone
                } else {
                    activePhoneNumber = ""
                    activeContactName = null
                }

                promoteOrUpdateNotification(requireForeground = true)
                if (activePhoneNumber.isNotEmpty()) {
                    resolveContactNameAsync(activePhoneNumber)
                }
            }

            ACTION_CALL_OFFHOOK, ACTION_START -> {
                val isExplicitStart = intent.action == ACTION_START
                val phone = intent.getStringExtra(EXTRA_PHONE_NUMBER).orEmpty().trim()
                val dirName = intent.getStringExtra(EXTRA_DIRECTION)
                val direction = runCatching {
                    if (dirName != null) CallDirection.valueOf(dirName) else CallDirection.UNKNOWN
                }.getOrDefault(CallDirection.UNKNOWN)
                val startMs = intent.getLongExtra(EXTRA_STARTED_AT_MS, System.currentTimeMillis())

                val isNewCall = callState == CallState.IDLE
                if (isNewCall) {
                    manuallyStoppedThisCall = false
                    activeContactName = null
                    activePhoneNumber = ""
                }

                callState = CallState.OFFHOOK
                if (direction != CallDirection.UNKNOWN) {
                    activeDirection = direction
                }
                if (phone.isNotEmpty() && phone != activePhoneNumber) {
                    activePhoneNumber = phone
                    activeContactName = null
                }
                if (isNewCall || activeCallStartMs == 0L) {
                    activeCallStartMs = startMs
                }

                val alreadyRecording = isRecordingActive || activeFile != null || CaptureBackend.isCapturing()
                val shouldStartNow = if (isExplicitStart) {
                    manuallyStoppedThisCall = false
                    !alreadyRecording
                } else {
                    shouldAutoStartOnOffhook(
                        autoRecordEnabled = AppSettings.autoRecord,
                        manuallyStoppedThisCall = manuallyStoppedThisCall,
                        isAlreadyRecording = alreadyRecording
                    )
                }

                if (shouldStartNow) {
                    isRecordingActive = true
                    recordingStartWallMs = System.currentTimeMillis()
                }

                promoteOrUpdateNotification(requireForeground = true)
                if (activePhoneNumber.isNotEmpty() && activeContactName == null) {
                    resolveContactNameAsync(activePhoneNumber)
                }

                if (shouldStartNow) {
                    val numberForCapture = activePhoneNumber
                    val dirForCapture = activeDirection
                    serviceScope.launch {
                        handleStartCapture(
                            phoneNumber = numberForCapture,
                            direction = dirForCapture,
                            startedAtMs = startMs
                        )
                    }
                } else if (!alreadyRecording && !isExplicitStart) {
                    if (manuallyStoppedThisCall) {
                        CallEventStore.add("تخطي التسجيل التلقائي — تم الإيقاف يدوياً أثناء الرنين")
                        AppLogger.i(TAG, "تجاهل بدء التسجيل التلقائي عند الرد لأن المستخدم أوقفه من الإشعار")
                    } else if (!AppSettings.autoRecord) {
                        CallEventStore.add("التسجيل التلقائي متوقف — جاهز للبدء من الإشعار")
                        AppLogger.i(TAG, "تجاهل بدء التسجيل التلقائي: autoRecord=false (الإشعار نشط للتحكم اليدوي)")
                    }
                }
            }

            ACTION_CALL_UPDATE_NUMBER -> {
                val phone = intent.getStringExtra(EXTRA_PHONE_NUMBER).orEmpty().trim()
                if (callState != CallState.IDLE && phone.isNotEmpty() && phone != activePhoneNumber) {
                    activePhoneNumber = phone
                    activeContactName = null
                    promoteOrUpdateNotification(requireForeground = !isInForeground)
                    resolveContactNameAsync(phone)
                }
            }

            ACTION_NOTIFICATION_START_RECORDING -> {
                if (callState == CallState.IDLE) {
                    val snap = LastNumberStore.snapshot()
                    if (snap.lastState != CallState.IDLE) {
                        callState = snap.lastState
                        activeDirection = snap.direction
                        if (activePhoneNumber.isBlank() && snap.number.isNotBlank()) {
                            activePhoneNumber = snap.number
                        }
                        if (activeCallStartMs == 0L) {
                            activeCallStartMs = snap.startedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                        }
                    } else {
                        AppLogger.i(TAG, "تم تجاهل زر بدء التسجيل لأن المكالمة انتهت بالفعل")
                        stopForegroundAndSelf()
                        return START_NOT_STICKY
                    }
                }

                manuallyStoppedThisCall = false
                val nowMs = System.currentTimeMillis()
                if (!isRecordingActive) {
                    isRecordingActive = true
                    recordingStartWallMs = nowMs
                }
                promoteOrUpdateNotification(requireForeground = !isInForeground)

                val numberForCapture = activePhoneNumber.ifBlank { LastNumberStore.snapshot().number }
                val dirForCapture = activeDirection
                serviceScope.launch {
                    handleStartCapture(
                        phoneNumber = numberForCapture,
                        direction = dirForCapture,
                        startedAtMs = nowMs
                    )
                }
            }

            ACTION_NOTIFICATION_STOP_RECORDING -> {
                manuallyStoppedThisCall = true
                val hadRecording = isRecordingActive || activeFile != null || CaptureBackend.isCapturing()
                isRecordingActive = false
                recordingStartWallMs = 0L

                if (callState != CallState.IDLE) {
                    promoteOrUpdateNotification(requireForeground = !isInForeground)
                }

                if (hadRecording) {
                    serviceScope.launch {
                        handleStopCapture(isCallEnded = false)
                    }
                } else {
                    CallEventStore.add("تم إيقاف/إلغاء التسجيل التلقائي لهذه المكالمة من الإشعار")
                    AppLogger.i(TAG, "تم تعيين manuallyStoppedThisCall=true من الإشعار أثناء الرنين")
                }
            }

            ACTION_CALL_ENDED, ACTION_STOP -> {
                callState = CallState.IDLE
                manuallyStoppedThisCall = false
                isRecordingActive = false
                recordingStartWallMs = 0L

                serviceScope.launch {
                    handleStopCapture(isCallEnded = true)
                }
            }

            else -> {
                if (callState == CallState.IDLE && activeFile == null) {
                    stopForegroundAndSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        closeActiveDescriptorSafely()
        isInForeground = false
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun handleStartCapture(
        phoneNumber: String,
        direction: CallDirection,
        startedAtMs: Long
    ) = sessionMutex.withLock {
        if (manuallyStoppedThisCall || callState == CallState.IDLE) {
            isRecordingActive = false
            recordingStartWallMs = 0L
            if (callState != CallState.IDLE) {
                promoteOrUpdateNotification(requireForeground = false)
            }
            return@withLock
        }

        if (CaptureBackend.isCapturing() || activeFile != null) {
            isRecordingActive = true
            if (recordingStartWallMs == 0L) {
                recordingStartWallMs = System.currentTimeMillis()
            }
            promoteOrUpdateNotification(requireForeground = false)
            AppLogger.i(TAG, "التسجيل نشط بالفعل — تجاهل طلب بدء مكرر")
            return@withLock
        }

        val recordingsDir = File(filesDir, RECORDINGS_DIR_NAME).apply { mkdirs() }
        val targetFile = File(recordingsDir, "call-$startedAtMs.m4a")

        val pfd = runCatching {
            ParcelFileDescriptor.open(
                targetFile,
                ParcelFileDescriptor.MODE_READ_WRITE or
                    ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE
            )
        }.getOrElse { error ->
            AppLogger.e(TAG, "تعذر فتح ParcelFileDescriptor لملف التسجيل ${targetFile.name}", error)
            CallEventStore.add("تعذر إنشاء ملف التسجيل")
            isRecordingActive = false
            recordingStartWallMs = 0L
            if (callState != CallState.IDLE) {
                promoteOrUpdateNotification(requireForeground = false)
            } else {
                maybeStopForegroundAndSelf()
            }
            return@withLock
        }

        val prepared = CaptureBackend.prepare(applicationContext)
        if (!prepared) {
            runCatching { pfd.close() }
            runCatching { targetFile.delete() }
            CallEventStore.add("فشل تجهيز التسجيل — خدمة الشيل غير جاهزة")
            AppLogger.w(TAG, "فشل CaptureBackend.prepare قبل بدء التسجيل")
            isRecordingActive = false
            recordingStartWallMs = 0L
            if (callState != CallState.IDLE) {
                promoteOrUpdateNotification(requireForeground = false)
            } else {
                maybeStopForegroundAndSelf()
            }
            return@withLock
        }

        // تحقق ثانٍ بعد عودة prepare() في حال ضغط المستخدم إيقاف أو انتهت المكالمة أثناء التجهيز
        if (manuallyStoppedThisCall || callState == CallState.IDLE) {
            runCatching { pfd.close() }
            runCatching { targetFile.delete() }
            isRecordingActive = false
            recordingStartWallMs = 0L
            if (callState != CallState.IDLE) {
                promoteOrUpdateNotification(requireForeground = false)
            } else {
                maybeStopForegroundAndSelf()
            }
            return@withLock
        }

        val sampleRate = AppSettings.sampleRate
        val started = CaptureBackend.start(
            context = applicationContext,
            descriptor = pfd,
            seconds = MAX_RECORD_SECONDS,
            sampleRate = sampleRate,
            container = CONTAINER_M4A
        )

        if (started) {
            activeFile = targetFile
            activePfd = pfd
            activeRecordingStartMs = startedAtMs
            recordingStartWallMs = System.currentTimeMillis()
            if (phoneNumber.isNotBlank()) {
                activePhoneNumber = phoneNumber
            }
            if (direction != CallDirection.UNKNOWN) {
                activeDirection = direction
            }
            isRecordingActive = true
            promoteOrUpdateNotification(requireForeground = false)
            CallEventStore.add("بدأ تسجيل المكالمة (${activeDirection.arabicLabel})")
            AppLogger.i(
                TAG,
                "بدأ تسجيل المكالمة في ${targetFile.name} (rate=$sampleRate, maxSeconds=$MAX_RECORD_SECONDS, container=$CONTAINER_M4A)"
            )
        } else {
            runCatching { pfd.close() }
            runCatching { targetFile.delete() }
            isRecordingActive = false
            recordingStartWallMs = 0L
            CallEventStore.add("فشل بدء التسجيل في خدمة الشيل")
            AppLogger.w(TAG, "فشل CaptureBackend.start لملف ${targetFile.name}")
            if (callState != CallState.IDLE) {
                promoteOrUpdateNotification(requireForeground = false)
            } else {
                maybeStopForegroundAndSelf()
            }
        }
    }

    private suspend fun handleStopCapture(isCallEnded: Boolean) {
        data class StopSnapshot(
            val file: File?,
            val startMs: Long,
            val stopMs: Long,
            val initialPhone: String,
            val initialDirection: CallDirection,
            val bytesWritten: Int
        )

        val snapshot = sessionMutex.withLock {
            val file = activeFile
            val startMs = activeRecordingStartMs.takeIf { it > 0L }
                ?: activeCallStartMs.takeIf { it > 0L }
                ?: System.currentTimeMillis()
            val initialPhone = activePhoneNumber.ifBlank { LastNumberStore.snapshot().number }
            val initialDirection = activeDirection
            val stopMs = System.currentTimeMillis()

            val hadCapture = file != null || CaptureBackend.isCapturing()
            val bytesWritten = if (hadCapture) {
                CaptureBackend.stop(applicationContext)
            } else {
                0
            }
            closeActiveDescriptorSafely()
            activeFile = null
            activeRecordingStartMs = 0L
            isRecordingActive = false
            recordingStartWallMs = 0L

            if (isCallEnded && callState == CallState.IDLE) {
                activePhoneNumber = ""
                activeContactName = null
                activeDirection = CallDirection.UNKNOWN
                activeCallStartMs = 0L
                manuallyStoppedThisCall = false
            }

            StopSnapshot(
                file = file,
                startMs = startMs,
                stopMs = stopMs,
                initialPhone = initialPhone,
                initialDirection = initialDirection,
                bytesWritten = bytesWritten
            )
        }

        val file = snapshot.file
        if (file == null || !file.exists()) {
            if (!isCallEnded && callState != CallState.IDLE) {
                promoteOrUpdateNotification(requireForeground = false)
            } else {
                maybeStopForegroundAndSelf()
            }
            return
        }

        if (!isCallEnded && callState != CallState.IDLE) {
            CallEventStore.add("تم إيقاف التسجيل يدوياً من الإشعار — جاري الحفظ")
            promoteOrUpdateNotification(requireForeground = false)
        }

        activeFinalizeJobs.incrementAndGet()
        try {
            processFinishedRecording(
                file = file,
                startMs = snapshot.startMs,
                stopMs = snapshot.stopMs,
                initialPhone = snapshot.initialPhone,
                initialDirection = snapshot.initialDirection,
                bytesWritten = snapshot.bytesWritten,
                isMidCallManualStop = !isCallEnded
            )
        } catch (error: Exception) {
            AppLogger.e(TAG, "خطأ غير متوقع أثناء معالجة التسجيل ${file.name}", error)
            CallEventStore.add("تعذر إتمام معالجة التسجيل")
        } finally {
            activeFinalizeJobs.decrementAndGet()
            maybeStopForegroundAndSelf()
        }
    }

    private suspend fun processFinishedRecording(
        file: File,
        startMs: Long,
        stopMs: Long,
        initialPhone: String,
        initialDirection: CallDirection,
        bytesWritten: Int,
        isMidCallManualStop: Boolean
    ) {
        val rawSize = file.length()
        if (rawSize <= 0L) {
            AppLogger.w(TAG, "الملف ${file.name} فارغ (0 بايت) — سيتم حذفه وعدم حفظه")
            runCatching { file.delete() }
            return
        }

        // عند الإيقاف اليدوي أثناء استمرار المكالمة، لا ننتظر سجل المكالمات لأنه لا يُكتب إلا بعد انتهاء المكالمة
        val callLogEntry = if (isMidCallManualStop) {
            null
        } else {
            CallLogReader.readLatestCallAfter(
                context = applicationContext,
                callStartEpochMs = startMs
            )
        }

        // 1) إذا كانت المكالمة لم يُرد عليها أو مرفوضة (duration == 0): نحذف الملف ولا نحفظه في القاعدة
        if (callLogEntry != null && callLogEntry.durationSeconds == 0L) {
            val deleted = runCatching { file.delete() }.getOrDefault(false)
            AppLogger.i(
                TAG,
                "مكالمة غير مجابة أو مرفوضة (durationSeconds=0) — تم حذف ${file.name} (deleted=$deleted) وعدم الحفظ في القاعدة"
            )
            CallEventStore.add("تم تجاهل مكالمة لم يُرد عليها")
            return
        }

        val resolvedDirection = resolveDirection(initialDirection, callLogEntry)
        val resolvedNumber = callLogEntry?.number?.takeIf { it.isNotBlank() }
            ?: initialPhone.takeIf { it.isNotBlank() }

        // 2) إذا كانت صادرة وردّ عليها: قص وقت الرنين من بداية الملف مع هامش ثانيتين
        val measuredBeforeTrimMs = M4aTrimmer.readDurationMs(file)
        if (
            !isMidCallManualStop &&
            resolvedDirection == CallDirection.OUTGOING &&
            callLogEntry != null &&
            callLogEntry.durationSeconds > 0L
        ) {
            val fileDurationSec = if (measuredBeforeTrimMs > 0L) {
                measuredBeforeTrimMs / 1_000.0
            } else {
                ((stopMs - startMs).coerceAtLeast(0L)) / 1_000.0
            }
            val ringTrimMs = computeOutgoingRingTrimMs(
                fileDurationSec = fileDurationSec,
                callDurationSec = callLogEntry.durationSeconds
            )
            if (ringTrimMs > 0L) {
                val trimmed = M4aTrimmer.trimStart(file, ringTrimMs)
                AppLogger.i(
                    TAG,
                    "قص رنين المكالمة الصادرة: مدة الملف=${"%.1f".format(fileDurationSec)}ث، مدة التحدث=${callLogEntry.durationSeconds}ث، القص=${ringTrimMs}ms، النجاح=$trimmed"
                )
            }
        } else if (!isMidCallManualStop && callLogEntry == null) {
            AppLogger.i(TAG, "تعذرت قراءة سجل المكالمات — الاحتفاظ بملف التسجيل كاملاً كما هو")
        }

        val finalDurationMs = M4aTrimmer.readDurationMs(file)
        val finalDurationSec = when {
            finalDurationMs > 0L -> (finalDurationMs / 1_000.0).roundToInt().coerceAtLeast(1)
            callLogEntry != null && callLogEntry.durationSeconds > 0L -> callLogEntry.durationSeconds.toInt()
            else -> ((stopMs - startMs) / 1_000L).toInt().coerceAtLeast(1)
        }

        // 3) تشفير الملف بمفتاح AES-256-GCM وحذف النسخة غير المشفرة
        val encryptedFile = RecordingCipher.encryptFile(file)
        val contactName = CallInfoResolver.resolveContactName(applicationContext, resolvedNumber)

        val entity = RecordingEntity(
            filePath = encryptedFile.absolutePath,
            phoneNumber = resolvedNumber,
            contactName = contactName,
            direction = resolvedDirection.name,
            startedAtMs = startMs,
            durationSec = finalDurationSec,
            sizeBytes = encryptedFile.length(),
            starred = false,
            notes = ""
        )

        val insertedId = RecordingRepository.getInstance(applicationContext).insert(entity)
        AppLogger.i(
            TAG,
            "تم تشفير وحفظ التسجيل #$insertedId (${encryptedFile.name} | الحجم=${encryptedFile.length()} B | بايتات الشيل=$bytesWritten | المدة=${finalDurationSec}ث | الاتجاه=${resolvedDirection.arabicLabel})"
        )
        CallEventStore.add("تم حفظ وتشفير التسجيل (${finalDurationSec}ث • ${resolvedDirection.arabicLabel})")
    }

    private fun resolveDirection(
        initialDirection: CallDirection,
        callLogEntry: CallLogEntry?
    ): CallDirection {
        if (initialDirection != CallDirection.UNKNOWN) return initialDirection
        return when (callLogEntry?.type) {
            CallLog.Calls.INCOMING_TYPE -> CallDirection.INCOMING
            CallLog.Calls.OUTGOING_TYPE -> CallDirection.OUTGOING
            else -> CallDirection.UNKNOWN
        }
    }

    private fun closeActiveDescriptorSafely() {
        val pfd = activePfd
        activePfd = null
        if (pfd != null) {
            runCatching { pfd.close() }
        }
    }

    private fun resolveContactNameAsync(phoneNumber: String) {
        val target = phoneNumber.trim()
        if (target.isEmpty()) return
        serviceScope.launch {
            val resolved = CallInfoResolver.resolveContactName(applicationContext, target)
            if (!resolved.isNullOrBlank() && activePhoneNumber == target && callState != CallState.IDLE) {
                activeContactName = resolved
                promoteOrUpdateNotification(requireForeground = false)
            }
        }
    }

    private fun localizedContext(): Context = LocaleHelper.wrapContext(this)

    private fun formatPhoneNumber(raw: String): String {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return ""
        return runCatching {
            PhoneNumberUtils.formatNumber(cleaned, Locale.getDefault().country)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: cleaned
    }

    private fun resolveNotificationTitle(ctx: Context): String {
        val contact = activeContactName?.trim()
        if (!contact.isNullOrEmpty()) return contact

        val formatted = formatPhoneNumber(activePhoneNumber)
        if (formatted.isNotEmpty()) return formatted

        return when (activeDirection) {
            CallDirection.INCOMING -> ctx.getString(R.string.notif_call_title_incoming)
            CallDirection.OUTGOING -> ctx.getString(R.string.notif_call_title_outgoing)
            CallDirection.UNKNOWN -> ctx.getString(R.string.notif_call_title_active)
        }
    }

    private fun resolveNotificationStatusText(ctx: Context): String {
        return when {
            isRecordingActive -> ctx.getString(R.string.notif_call_status_recording)
            callState == CallState.RINGING && manuallyStoppedThisCall ->
                ctx.getString(R.string.notif_call_status_ringing_stopped)
            callState == CallState.RINGING ->
                ctx.getString(R.string.notif_call_status_ringing_ready)
            else -> ctx.getString(R.string.notif_call_status_active_stopped)
        }
    }

    private fun buildCallNotification(): Notification {
        val ctx = localizedContext()
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            REQ_CODE_OPEN_APP,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val showStopButton = shouldShowStopAction(
            isRecording = isRecordingActive,
            callState = callState,
            autoRecordEnabled = AppSettings.autoRecord,
            manuallyStoppedThisCall = manuallyStoppedThisCall
        )

        val actionIntent = Intent(this, RecordingService::class.java).apply {
            action = if (showStopButton) {
                ACTION_NOTIFICATION_STOP_RECORDING
            } else {
                ACTION_NOTIFICATION_START_RECORDING
            }
        }
        val pendingAction = PendingIntent.getService(
            this,
            if (showStopButton) REQ_CODE_STOP_RECORDING else REQ_CODE_START_RECORDING,
            actionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val actionLabel = ctx.getString(
            if (showStopButton) R.string.notif_action_stop_recording else R.string.notif_action_start_recording
        )
        val actionIcon = if (showStopButton) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_btn_speak_now
        }

        val smallIcon = if (isRecordingActive) {
            android.R.drawable.ic_btn_speak_now
        } else {
            android.R.drawable.stat_sys_phone_call
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle(resolveNotificationTitle(ctx))
            .setContentText(resolveNotificationStatusText(ctx))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setSound(null)
            .setVibrate(null)
            .setContentIntent(pendingOpen)
            .addAction(actionIcon, actionLabel, pendingAction)

        if (isRecordingActive && recordingStartWallMs > 0L) {
            builder
                .setUsesChronometer(true)
                .setWhen(recordingStartWallMs)
                .setShowWhen(true)
        } else {
            builder
                .setUsesChronometer(false)
                .setShowWhen(false)
        }

        return builder.build()
    }

    private fun promoteOrUpdateNotification(requireForeground: Boolean) {
        ensureChannel()
        val notification = buildCallNotification()
        if (requireForeground || !isInForeground) {
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
                isInForeground = true
            }.onFailure { error ->
                AppLogger.w(TAG, "تعذر ترقية الإشعار بنوع MICROPHONE — محاولة الترقية العامة: ${error.javaClass.simpleName}")
                runCatching {
                    ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, 0)
                    isInForeground = true
                }.onFailure { fallbackError ->
                    AppLogger.e(TAG, "تعذر تشغيل إشعار المكالمة في المقدمة", fallbackError)
                }
            }
        } else {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            runCatching {
                manager?.notify(NOTIFICATION_ID, notification)
            }.onFailure { error ->
                AppLogger.w(TAG, "تعذر تحديث إشعار المكالمة: ${error.javaClass.simpleName}")
            }
        }
    }

    private fun maybeStopForegroundAndSelf() {
        if (callState == CallState.IDLE && activeFile == null && !isRecordingActive && activeFinalizeJobs.get() == 0) {
            stopForegroundAndSelf()
        }
    }

    private fun stopForegroundAndSelf() {
        isInForeground = false
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching {
            manager?.cancel(NOTIFICATION_ID)
        }
        stopSelf()
    }

    private fun ensureChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        // حذف القناة القديمة ذات IMPORTANCE_LOW حتى تطبّق Samsung One UI القناة الجديدة IMPORTANCE_DEFAULT فوراً
        runCatching {
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        }
        val ctx = localizedContext()
        val channel = NotificationChannel(
            CHANNEL_ID,
            ctx.getString(R.string.notif_call_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = ctx.getString(R.string.notif_call_channel_desc)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "RecordingService"
        private const val LEGACY_CHANNEL_ID = "callrec_recording_fg"
        private const val CHANNEL_ID = "callrec_call_controls_v2"
        private const val NOTIFICATION_ID = 4201
        private const val RECORDINGS_DIR_NAME = "recordings"
        private const val MAX_RECORD_SECONDS = 7_200
        private const val CONTAINER_M4A = "M4A"
        private const val RING_SAFETY_MARGIN_SEC = 2.0
        private const val MIN_TRIM_THRESHOLD_SEC = 1.0

        private const val REQ_CODE_OPEN_APP = 100
        private const val REQ_CODE_START_RECORDING = 101
        private const val REQ_CODE_STOP_RECORDING = 102

        const val ACTION_START = "com.mohammed.callrec.recording.ACTION_START"
        const val ACTION_STOP = "com.mohammed.callrec.recording.ACTION_STOP"
        const val ACTION_CALL_RINGING = "com.mohammed.callrec.recording.ACTION_CALL_RINGING"
        const val ACTION_CALL_OFFHOOK = "com.mohammed.callrec.recording.ACTION_CALL_OFFHOOK"
        const val ACTION_CALL_UPDATE_NUMBER = "com.mohammed.callrec.recording.ACTION_CALL_UPDATE_NUMBER"
        const val ACTION_CALL_ENDED = "com.mohammed.callrec.recording.ACTION_CALL_ENDED"
        const val ACTION_NOTIFICATION_START_RECORDING =
            "com.mohammed.callrec.recording.ACTION_NOTIFICATION_START_RECORDING"
        const val ACTION_NOTIFICATION_STOP_RECORDING =
            "com.mohammed.callrec.recording.ACTION_NOTIFICATION_STOP_RECORDING"

        private const val EXTRA_PHONE_NUMBER = "extra_phone_number"
        private const val EXTRA_DIRECTION = "extra_direction"
        private const val EXTRA_STARTED_AT_MS = "extra_started_at_ms"

        /**
         * Determines whether the notification action button should display "Stop Recording"
         * (true when actively recording OR when ringing with auto-record scheduled to start on answer)
         * or "Start Recording" (false).
         */
        internal fun shouldShowStopAction(
            isRecording: Boolean,
            callState: CallState,
            autoRecordEnabled: Boolean,
            manuallyStoppedThisCall: Boolean
        ): Boolean {
            if (isRecording) return true
            return callState == CallState.RINGING && autoRecordEnabled && !manuallyStoppedThisCall
        }

        /**
         * Determines whether entering `OFFHOOK` should automatically begin capture.
         * Respects per-call [manuallyStoppedThisCall] so stopping during ringing prevents
         * auto-record from overriding the user's decision on answer.
         */
        internal fun shouldAutoStartOnOffhook(
            autoRecordEnabled: Boolean,
            manuallyStoppedThisCall: Boolean,
            isAlreadyRecording: Boolean
        ): Boolean {
            return autoRecordEnabled && !manuallyStoppedThisCall && !isAlreadyRecording
        }

        /**
         * Computes the milliseconds of leading outgoing ringtone to trim:
         * `ringSeconds = fileDurationSec - callDurationSec - 2.0` (2-second safety margin).
         * Returns `0L` if `ringSeconds <= 1.0` second.
         */
        internal fun computeOutgoingRingTrimMs(
            fileDurationSec: Double,
            callDurationSec: Long
        ): Long {
            if (fileDurationSec <= 0.0 || callDurationSec <= 0L) return 0L
            val ringSeconds = fileDurationSec - callDurationSec.toDouble() - RING_SAFETY_MARGIN_SEC
            return if (ringSeconds > MIN_TRIM_THRESHOLD_SEC) {
                (ringSeconds * 1_000.0).toLong()
            } else {
                0L
            }
        }

        fun onCallRinging(
            context: Context,
            phoneNumber: String,
            startedAtMs: Long
        ) {
            val intent = Intent(context, RecordingService::class.java).apply {
                action = ACTION_CALL_RINGING
                putExtra(EXTRA_PHONE_NUMBER, phoneNumber)
                putExtra(EXTRA_STARTED_AT_MS, startedAtMs)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { error ->
                AppLogger.e(TAG, "تعذر عرض إشعار المكالمة أثناء الرنين", error)
            }
        }

        fun onCallOffhook(
            context: Context,
            phoneNumber: String,
            direction: CallDirection,
            startedAtMs: Long
        ) {
            val intent = Intent(context, RecordingService::class.java).apply {
                action = ACTION_CALL_OFFHOOK
                putExtra(EXTRA_PHONE_NUMBER, phoneNumber)
                putExtra(EXTRA_DIRECTION, direction.name)
                putExtra(EXTRA_STARTED_AT_MS, startedAtMs)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { error ->
                AppLogger.e(TAG, "تعذر بدء RecordingService عند نشاط المكالمة", error)
            }
        }

        fun updateCallNumber(context: Context, phoneNumber: String) {
            val cleaned = phoneNumber.trim()
            if (cleaned.isEmpty()) return
            val intent = Intent(context, RecordingService::class.java).apply {
                action = ACTION_CALL_UPDATE_NUMBER
                putExtra(EXTRA_PHONE_NUMBER, cleaned)
            }
            runCatching {
                context.startService(intent)
            }.onFailure { error ->
                AppLogger.w(TAG, "ملاحظة عند تحديث رقم المكالمة في الإشعار: ${error.javaClass.simpleName}")
            }
        }

        fun onCallEnded(context: Context) {
            val intent = Intent(context, RecordingService::class.java).apply {
                action = ACTION_CALL_ENDED
            }
            runCatching {
                context.startService(intent)
            }.onFailure { error ->
                AppLogger.w(TAG, "ملاحظة عند إرسال انتهاء المكالمة إلى RecordingService: ${error.javaClass.simpleName}")
            }
        }

        fun startRecording(
            context: Context,
            phoneNumber: String,
            direction: CallDirection,
            startedAtMs: Long
        ) {
            val intent = Intent(context, RecordingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PHONE_NUMBER, phoneNumber)
                putExtra(EXTRA_DIRECTION, direction.name)
                putExtra(EXTRA_STARTED_AT_MS, startedAtMs)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { error ->
                AppLogger.e(TAG, "تعذر بدء RecordingService في المقدمة", error)
            }
        }

        fun stopRecording(context: Context) {
            onCallEnded(context)
        }
    }
}

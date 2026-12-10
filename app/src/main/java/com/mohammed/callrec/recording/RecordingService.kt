// app/src/main/java/com/mohammed/callrec/recording/RecordingService.kt
package com.mohammed.callrec.recording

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mohammed.callrec.MainActivity
import com.mohammed.callrec.capture.CaptureBackend
import com.mohammed.callrec.crypto.RecordingCipher
import com.mohammed.callrec.data.RecordingEntity
import com.mohammed.callrec.data.RecordingRepository
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.media.M4aTrimmer
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.telephony.CallDirection
import com.mohammed.callrec.telephony.CallEventStore
import com.mohammed.callrec.telephony.CallInfoResolver
import com.mohammed.callrec.telephony.CallLogEntry
import com.mohammed.callrec.telephony.CallLogReader
import com.mohammed.callrec.telephony.LastNumberStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.math.roundToInt

/**
 * Foreground microphone service managing the full local call-recording lifecycle:
 * 1. Opens `filesDir/recordings/call-<timestamp>.m4a` and starts UID-2000 shell capture via [CaptureBackend].
 * 2. On call end, stops capture, queries [CallLogReader], discards unanswered calls (`duration == 0`),
 *    trims outgoing ringtone silence with zero re-encoding via [M4aTrimmer], encrypts via
 *    [RecordingCipher] (AndroidKeyStore AES-256-GCM), and persists metadata in Room via [RecordingRepository].
 */
class RecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()

    @Volatile
    private var activeFile: File? = null

    @Volatile
    private var activePfd: ParcelFileDescriptor? = null

    @Volatile
    private var activeCallStartMs: Long = 0L

    @Volatile
    private var activePhoneNumber: String = ""

    @Volatile
    private var activeDirection: CallDirection = CallDirection.UNKNOWN

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                promoteToForeground()
                val phone = intent.getStringExtra(EXTRA_PHONE_NUMBER).orEmpty()
                val dirName = intent.getStringExtra(EXTRA_DIRECTION)
                val direction = runCatching {
                    if (dirName != null) CallDirection.valueOf(dirName) else CallDirection.UNKNOWN
                }.getOrDefault(CallDirection.UNKNOWN)
                val startMs = intent.getLongExtra(EXTRA_STARTED_AT_MS, System.currentTimeMillis())

                serviceScope.launch {
                    handleStart(phone, direction, startMs)
                }
            }

            ACTION_STOP -> {
                serviceScope.launch {
                    handleStop()
                }
            }

            else -> {
                stopForegroundAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        closeActiveDescriptorSafely()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun handleStart(
        phoneNumber: String,
        direction: CallDirection,
        startedAtMs: Long
    ) = sessionMutex.withLock {
        if (CaptureBackend.isCapturing() || activeFile != null) {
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
            stopForegroundAndSelf()
            return@withLock
        }

        val prepared = CaptureBackend.prepare(applicationContext)
        if (!prepared) {
            runCatching { pfd.close() }
            runCatching { targetFile.delete() }
            CallEventStore.add("فشل تجهيز التسجيل — خدمة الشيل غير جاهزة")
            AppLogger.w(TAG, "فشل CaptureBackend.prepare قبل بدء التسجيل")
            stopForegroundAndSelf()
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
            activeCallStartMs = startedAtMs
            activePhoneNumber = phoneNumber
            activeDirection = direction
            CallEventStore.add("بدأ تسجيل المكالمة (${direction.arabicLabel})")
            AppLogger.i(
                TAG,
                "بدأ تسجيل المكالمة في ${targetFile.name} (rate=$sampleRate, maxSeconds=$MAX_RECORD_SECONDS, container=$CONTAINER_M4A)"
            )
        } else {
            runCatching { pfd.close() }
            runCatching { targetFile.delete() }
            CallEventStore.add("فشل بدء التسجيل في خدمة الشيل")
            AppLogger.w(TAG, "فشل CaptureBackend.start لملف ${targetFile.name}")
            stopForegroundAndSelf()
        }
    }

    private suspend fun handleStop() = sessionMutex.withLock {
        val file = activeFile
        val startMs = activeCallStartMs
        val initialPhone = activePhoneNumber.ifBlank { LastNumberStore.snapshot().number }
        val initialDirection = activeDirection
        val stopMs = System.currentTimeMillis()

        val bytesWritten = CaptureBackend.stop(applicationContext)
        closeActiveDescriptorSafely()
        activeFile = null

        if (file == null || !file.exists()) {
            AppLogger.i(TAG, "أمر إيقاف التسجيل دون ملف نشط على القرص")
            stopForegroundAndSelf()
            return@withLock
        }

        try {
            processFinishedRecording(
                file = file,
                startMs = startMs,
                stopMs = stopMs,
                initialPhone = initialPhone,
                initialDirection = initialDirection,
                bytesWritten = bytesWritten
            )
        } catch (error: Exception) {
            AppLogger.e(TAG, "خطأ غير متوقع أثناء معالجة التسجيل ${file.name}", error)
            CallEventStore.add("تعذر إتمام معالجة التسجيل")
        } finally {
            stopForegroundAndSelf()
        }
    }

    private suspend fun processFinishedRecording(
        file: File,
        startMs: Long,
        stopMs: Long,
        initialPhone: String,
        initialDirection: CallDirection,
        bytesWritten: Int
    ) {
        val rawSize = file.length()
        if (rawSize <= 0L) {
            AppLogger.w(TAG, "الملف ${file.name} فارغ (0 بايت) — سيتم حذفه وعدم حفظه")
            runCatching { file.delete() }
            return
        }

        val callLogEntry = CallLogReader.readLatestCallAfter(
            context = applicationContext,
            callStartEpochMs = startMs
        )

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
        } else if (callLogEntry == null) {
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
        val label = contactName ?: resolvedNumber ?: "مكالمة"
        AppLogger.i(
            TAG,
            "تم تشفير وحفظ التسجيل #$insertedId (${encryptedFile.name} | الحجم=${encryptedFile.length()} B | بايتات الشيل=$bytesWritten | المدة=${finalDurationSec}ث | الاتجاه=${resolvedDirection.arabicLabel})"
        )
        CallEventStore.add("تم حفظ وتشفير التسجيل (${finalDurationSec}ث • $label)")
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

    private fun promoteToForeground() {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, RecordingService::class.java).apply {
            action = ACTION_STOP
        }
        val pendingStop = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("جاري تسجيل المكالمة")
            .setContentText("يتم الحفظ والتشفير محلياً على جهازك فقط.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOngoing(true)
            .setContentIntent(pendingOpen)
            .addAction(
                android.R.drawable.ic_media_pause,
                "إيقاف",
                pendingStop
            )
            .build()

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
    }

    private fun stopForegroundAndSelf() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    private fun ensureChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "تسجيل المكالمات النشط",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "إشعار هادئ مستمر يظهر أثناء تسجيل المكالمة فقط."
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "RecordingService"
        private const val CHANNEL_ID = "callrec_recording_fg"
        private const val NOTIFICATION_ID = 4201
        private const val RECORDINGS_DIR_NAME = "recordings"
        private const val MAX_RECORD_SECONDS = 7_200
        private const val CONTAINER_M4A = "M4A"
        private const val RING_SAFETY_MARGIN_SEC = 2.0
        private const val MIN_TRIM_THRESHOLD_SEC = 1.0

        const val ACTION_START = "com.mohammed.callrec.recording.ACTION_START"
        const val ACTION_STOP = "com.mohammed.callrec.recording.ACTION_STOP"
        private const val EXTRA_PHONE_NUMBER = "extra_phone_number"
        private const val EXTRA_DIRECTION = "extra_direction"
        private const val EXTRA_STARTED_AT_MS = "extra_started_at_ms"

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
            val intent = Intent(context, RecordingService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.startService(intent)
            }.onFailure { error ->
                AppLogger.w(TAG, "ملاحظة عند إرسال أمر إيقاف RecordingService: ${error.javaClass.simpleName}")
            }
        }
    }
}

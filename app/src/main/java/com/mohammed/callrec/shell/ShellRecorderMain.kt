// app/src/main/java/com/mohammed/callrec/shell/ShellRecorderMain.kt
package com.mohammed.callrec.shell

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.system.Os
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.exitProcess

/**
 * Standalone UID-2000 shell daemon executed via `app_process` completely independently of ADB.
 *
 * Lifecycle & Reliability guarantees:
 * 1) Single-instance flock on `/data/local/tmp/callrec_shell.lock` — exits quietly if already running.
 * 2) Diagnostic file log at `/data/local/tmp/callrec_shell.log` capped at 128 KB with timestamp + PID.
 * 3) Acquires `ActivityThread.systemMain().getSystemContext()` via reflection for Android 13 `ShellContext`.
 * 4) Pushes [RecorderUserService] binder to `com.mohammed.callrec.shellprovider` via `IActivityManager`
 *    with API 31+ `AttributionSource` and API 30 fallback, cleaning up in `finally`.
 * 5) Sleeps at 0% CPU while the app is alive; links `DeathRecipient` to `callrec.app_token` and
 *    polls `pidof com.mohammed.callrec` every 1.5s only after app death to auto-rebind immediately.
 */
object ShellRecorderMain {

    private const val TARGET_PACKAGE = "com.mohammed.callrec"
    private const val TARGET_AUTHORITY = "com.mohammed.callrec.shellprovider"
    private const val SHELL_PACKAGE = "com.android.shell"
    private const val CALL_TAG = "callrec"

    private const val LOCK_FILE_PATH = "/data/local/tmp/callrec_shell.lock"
    private const val LOG_FILE_PATH = "/data/local/tmp/callrec_shell.log"
    private const val MAX_SHELL_LOG_BYTES = 128L * 1024L // 128 KB

    private const val APP_REBIRTH_POLL_INTERVAL_MS = 1_500L
    private val INITIAL_PUSH_DELAYS_MS = longArrayOf(0L, 500L, 1_000L, 2_000L, 3_500L, 5_000L)

    private val logLock = Any()
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    // Keep strong references for the entire lifetime of the process so GC never releases the flock.
    @Volatile
    private var lockFileHandle: RandomAccessFile? = null

    @Volatile
    private var activeFileLock: FileLock? = null

    @Volatile
    private var activeAppToken: IBinder? = null

    @Volatile
    private var activeAppDeathRecipient: IBinder.DeathRecipient? = null

    private val rebirthWatcherRunning = AtomicBoolean(false)
    private val allowedAppUid = AtomicInteger(-1)

    private const val MODE_OWNER_RW = 0x180 // 0600

    @JvmStatic
    fun main(args: Array<String>) {
        if (!acquireSingleInstanceLock()) {
            log("Another CallRec shell daemon instance is already holding $LOCK_FILE_PATH — exiting quietly.")
            exitProcess(0)
        }

        log("Starting ShellRecorderMain uid=${Process.myUid()} pid=${Process.myPid()} sdk=${Build.VERSION.SDK_INT}")

        if (Looper.getMainLooper() == null) {
            @Suppress("DEPRECATION")
            Looper.prepareMainLooper()
        }

        val systemContext = obtainSystemContext()
        log("Obtained systemContext=${systemContext != null}")

        val resolvedUid = resolveTargetAppUid(systemContext)
        if (resolvedUid > 0) {
            allowedAppUid.set(resolvedUid)
            log("Resolved allowedAppUid=$resolvedUid for $TARGET_PACKAGE")
        } else {
            log("allowedAppUid pending ShellBinderProvider handshake")
        }

        val recorderService = RecorderUserService(
            appContext = systemContext,
            allowedUidProvider = { allowedAppUid.get() },
            logSink = ::log
        )

        val serviceBinder = recorderService.asBinder()
        startInitialPushThread(serviceBinder)

        println("READY")
        System.out.flush()
        log("Printed READY — entering Looper.loop()")

        Looper.loop()
    }

    private fun resolveTargetAppUid(systemContext: Context?): Int {
        if (systemContext != null) {
            val fromPm = runCatching {
                @Suppress("DEPRECATION")
                systemContext.packageManager.getPackageUid(TARGET_PACKAGE, 0)
            }.getOrDefault(-1)
            if (fromPm > 0) return fromPm
        }

        return runCatching {
            val process = ProcessBuilder("pm", "list", "packages", "-U", TARGET_PACKAGE)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            process.waitFor()
            val line = output.lines().firstOrNull { it.contains("package:$TARGET_PACKAGE") } ?: return@runCatching -1
            val uidMatch = Regex("uid:(\\d+)").find(line) ?: return@runCatching -1
            uidMatch.groupValues[1].toIntOrNull() ?: -1
        }.getOrDefault(-1)
    }

    private fun updateAllowedUidFromReply(reply: Bundle?) {
        val reportedUid = reply?.getInt(ShellBinderProvider.KEY_APP_UID, -1) ?: -1
        if (reportedUid > 0) {
            val previous = allowedAppUid.getAndSet(reportedUid)
            if (previous != reportedUid) {
                log("Updated allowedAppUid=$reportedUid from ShellBinderProvider reply")
            }
        }
    }

    private fun enforceOwnerOnlyPermissions(path: String) {
        runCatching { Os.chmod(path, MODE_OWNER_RW) }
    }

    private fun acquireSingleInstanceLock(): Boolean {
        return try {
            val raf = RandomAccessFile(LOCK_FILE_PATH, "rw")
            enforceOwnerOnlyPermissions(LOCK_FILE_PATH)
            val lock = raf.channel.tryLock()
            if (lock == null) {
                runCatching { raf.close() }
                false
            } else {
                lockFileHandle = raf
                activeFileLock = lock
                runCatching {
                    raf.setLength(0L)
                    raf.writeBytes("${Process.myPid()}\n")
                }
                enforceOwnerOnlyPermissions(LOCK_FILE_PATH)
                true
            }
        } catch (_: OverlappingFileLockException) {
            false
        } catch (t: Throwable) {
            log("Failed to acquire single-instance lock: ${t.javaClass.simpleName}: ${t.message}")
            false
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun obtainSystemContext(): Context? {
        return runCatching {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val systemMainMethod = activityThreadClass.getMethod("systemMain")
            val activityThread = systemMainMethod.invoke(null)
            val getSystemContextMethod = activityThreadClass.getMethod("getSystemContext")
            getSystemContextMethod.invoke(activityThread) as? Context
        }.onFailure { error ->
            log("obtainSystemContext failed: ${error.javaClass.simpleName}: ${error.message}")
        }.getOrNull()
    }

    private fun startInitialPushThread(serviceBinder: IBinder) {
        Thread(
            {
                var delivered = false
                for (attempt in INITIAL_PUSH_DELAYS_MS.indices) {
                    val waitMs = INITIAL_PUSH_DELAYS_MS[attempt]
                    if (waitMs > 0L) {
                        runCatching { Thread.sleep(waitMs) }
                    }
                    log("Initial binder push attempt ${attempt + 1}/${INITIAL_PUSH_DELAYS_MS.size}")
                    val reply = pushBinderOnce(serviceBinder)
                    val ok = reply?.getBoolean(ShellBinderProvider.KEY_OK, false) == true
                    if (ok) {
                        delivered = true
                        updateAllowedUidFromReply(reply)
                        log("Initial binder push succeeded on attempt ${attempt + 1}")
                        val appToken = reply?.getBinder(ShellBinderProvider.KEY_APP_TOKEN)
                        watchAppTokenDeath(appToken, serviceBinder)
                        break
                    }
                }
                if (!delivered) {
                    log("Initial 6 push attempts did not reach CallRec — starting app rebirth watcher")
                    startAppRebirthWatcher(serviceBinder)
                }
            },
            "CallRec-BinderPush"
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun watchAppTokenDeath(appToken: IBinder?, serviceBinder: IBinder) {
        unlinkPreviousAppToken()

        if (appToken == null || !appToken.isBinderAlive) {
            log("Missing or dead app_token in provider reply — falling back to rebirth watcher")
            startAppRebirthWatcher(serviceBinder)
            return
        }

        val recipient = IBinder.DeathRecipient {
            log("CallRec app died (app_token binderDied) — starting 1.5s pidof rebirth monitor")
            unlinkPreviousAppToken()
            startAppRebirthWatcher(serviceBinder)
        }

        val linked = runCatching {
            appToken.linkToDeath(recipient, 0)
            true
        }.getOrElse { error ->
            log("linkToDeath on app_token failed: ${error.javaClass.simpleName}: ${error.message}")
            false
        }

        if (linked) {
            activeAppToken = appToken
            activeAppDeathRecipient = recipient
            log("Linked DeathRecipient on app_token — sleeping at 0% CPU while CallRec is alive")
        } else {
            startAppRebirthWatcher(serviceBinder)
        }
    }

    private fun unlinkPreviousAppToken() {
        val token = activeAppToken
        val recipient = activeAppDeathRecipient
        if (token != null && recipient != null) {
            runCatching { token.unlinkToDeath(recipient, 0) }
        }
        activeAppToken = null
        activeAppDeathRecipient = null
    }

    private fun startAppRebirthWatcher(serviceBinder: IBinder) {
        if (!rebirthWatcherRunning.compareAndSet(false, true)) {
            return
        }

        Thread(
            {
                try {
                    log("Rebirth watcher active: checking `pidof $TARGET_PACKAGE` every ${APP_REBIRTH_POLL_INTERVAL_MS}ms")
                    while (true) {
                        val pid = findAppPid()
                        if (pid != null) {
                            log("Detected $TARGET_PACKAGE alive (pid=$pid) — pushing binder immediately")
                            // مهلة قصيرة جداً لإتاحة إكمال تهيئة ContentProvider عند التشغيل البارد
                            val reply = pushBinderOnce(serviceBinder)
                            val ok = reply?.getBoolean(ShellBinderProvider.KEY_OK, false) == true
                            if (ok) {
                                updateAllowedUidFromReply(reply)
                                log("Auto-rebind succeeded for $TARGET_PACKAGE (pid=$pid)")
                                val newToken = reply?.getBinder(ShellBinderProvider.KEY_APP_TOKEN)
                                rebirthWatcherRunning.set(false)
                                watchAppTokenDeath(newToken, serviceBinder)
                                return@Thread
                            }
                        }
                        runCatching { Thread.sleep(APP_REBIRTH_POLL_INTERVAL_MS) }
                    }
                } finally {
                    rebirthWatcherRunning.set(false)
                }
            },
            "CallRec-RebirthWatcher"
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun findAppPid(): String? {
        return runCatching {
            val process = ProcessBuilder("pidof", TARGET_PACKAGE)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }.trim()
            val exitCode = process.waitFor()
            if (exitCode == 0 && output.isNotEmpty()) output else null
        }.getOrNull()
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun pushBinderOnce(serviceBinder: IBinder): Bundle? {
        val callerToken: IBinder = Binder()
        var activityManager: Any? = null
        var acquiredProvider = false

        return try {
            val serviceManagerClass = Class.forName("android.os.ServiceManager")
            val getService = serviceManagerClass.getMethod("getService", String::class.java)
            val amBinder = getService.invoke(null, "activity") as? IBinder
                ?: run {
                    log("ServiceManager.getService(\"activity\") returned null")
                    return null
                }

            val amStubClass = Class.forName("android.app.IActivityManager\$Stub")
            val asInterface = amStubClass.getMethod("asInterface", IBinder::class.java)
            activityManager = asInterface.invoke(null, amBinder)
                ?: run {
                    log("IActivityManager.Stub.asInterface returned null")
                    return null
                }

            val holder = getContentProviderExternalReflect(activityManager, callerToken)
                ?: run {
                    log("getContentProviderExternal returned null for $TARGET_AUTHORITY")
                    return null
                }
            acquiredProvider = true

            val providerField = holder.javaClass.getField("provider")
            val provider = providerField.get(holder)
                ?: run {
                    log("ContentProviderHolder.provider is null for $TARGET_AUTHORITY")
                    return null
                }

            val extras = Bundle().apply {
                putBinder(ShellBinderProvider.KEY_BINDER, serviceBinder)
            }

            invokeProviderCall(provider, extras)
        } catch (t: Throwable) {
            val root = t.cause ?: t
            log("pushBinderOnce failed: ${root.javaClass.simpleName}: ${root.message}")
            null
        } finally {
            if (acquiredProvider && activityManager != null) {
                removeContentProviderExternalReflect(activityManager, callerToken)
            }
        }
    }

    private fun getContentProviderExternalReflect(
        activityManager: Any,
        token: IBinder
    ): Any? {
        val clazz = activityManager.javaClass
        // التوقيع القياسي على Android 11–13: getContentProviderExternal(String name, int userId, IBinder token, String tag)
        val fourArg = runCatching {
            clazz.getMethod(
                "getContentProviderExternal",
                String::class.java,
                Int::class.javaPrimitiveType,
                IBinder::class.java,
                String::class.java
            )
        }.getOrNull()

        if (fourArg != null) {
            return fourArg.invoke(activityManager, TARGET_AUTHORITY, 0, token, CALL_TAG)
        }

        // توقيع بديل في بعض إصدارات AOSP: (String name, int userId, IBinder token)
        val threeArg = clazz.getMethod(
            "getContentProviderExternal",
            String::class.java,
            Int::class.javaPrimitiveType,
            IBinder::class.java
        )
        return threeArg.invoke(activityManager, TARGET_AUTHORITY, 0, token)
    }

    private fun invokeProviderCall(provider: Any, extras: Bundle): Bundle? {
        val providerClass = provider.javaClass
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            invokeProviderCallApi31Plus(providerClass, provider, extras)
        } else {
            invokeProviderCallApi30(providerClass, provider, extras)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun invokeProviderCallApi31Plus(
        providerClass: Class<*>,
        provider: Any,
        extras: Bundle
    ): Bundle? {
        val attributionSource = AttributionSource.Builder(Os.getuid())
            .setPackageName(SHELL_PACKAGE)
            .build()

        val callMethod = providerClass.getMethod(
            "call",
            AttributionSource::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            Bundle::class.java
        )
        return callMethod.invoke(
            provider,
            attributionSource,
            TARGET_AUTHORITY,
            ShellBinderProvider.METHOD_SEND_BINDER,
            null,
            extras
        ) as? Bundle
    }

    private fun invokeProviderCallApi30(
        providerClass: Class<*>,
        provider: Any,
        extras: Bundle
    ): Bundle? {
        val callMethod = providerClass.getMethod(
            "call",
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            Bundle::class.java
        )
        return callMethod.invoke(
            provider,
            SHELL_PACKAGE,
            null,
            TARGET_AUTHORITY,
            ShellBinderProvider.METHOD_SEND_BINDER,
            null,
            extras
        ) as? Bundle
    }

    private fun removeContentProviderExternalReflect(
        activityManager: Any,
        token: IBinder
    ) {
        val clazz = activityManager.javaClass
        val removedAsUser = runCatching {
            val method = clazz.getMethod(
                "removeContentProviderExternalAsUser",
                String::class.java,
                IBinder::class.java,
                Int::class.javaPrimitiveType
            )
            method.invoke(activityManager, TARGET_AUTHORITY, token, 0)
            true
        }.getOrDefault(false)

        if (!removedAsUser) {
            runCatching {
                val method = clazz.getMethod(
                    "removeContentProviderExternal",
                    String::class.java,
                    IBinder::class.java
                )
                method.invoke(activityManager, TARGET_AUTHORITY, token)
            }
        }
    }

    private fun log(message: String) {
        synchronized(logLock) {
            val line = "${dateFormat.format(Date())} [pid=${Process.myPid()}] $message\n"
            val bytes = line.toByteArray(StandardCharsets.UTF_8)
            val file = File(LOG_FILE_PATH)

            runCatching {
                val parent = file.parentFile
                if (parent != null && !parent.exists()) {
                    parent.mkdirs()
                }
                if (file.exists() && file.length() + bytes.size > MAX_SHELL_LOG_BYTES) {
                    // تقليص نظيف عند تجاوز 128 KB للحفاظ على آخر السجلات بدون تضخم
                    val existing = file.readBytes()
                    val keepFrom = (existing.size - (MAX_SHELL_LOG_BYTES / 2).toInt()).coerceAtLeast(0)
                    FileOutputStream(file, false).use { fos ->
                        fos.write(existing, keepFrom, existing.size - keepFrom)
                        fos.write(bytes)
                        fos.flush()
                    }
                } else {
                    FileOutputStream(file, true).use { fos ->
                        fos.write(bytes)
                        fos.flush()
                    }
                }
                enforceOwnerOnlyPermissions(LOG_FILE_PATH)
            }
        }
    }
}

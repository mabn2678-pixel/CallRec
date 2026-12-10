// app/src/main/java/com/mohammed/callrec/shell/ShellBinderBridge.kt
package com.mohammed.callrec.shell

import android.os.Binder
import android.os.IBinder
import com.mohammed.callrec.IRecorderUserService
import com.mohammed.callrec.log.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * In-process bridge holding the live [IBinder] / [IRecorderUserService] proxy pushed by the
 * standalone UID-2000 shell daemon via [ShellBinderProvider].
 *
 * Uses [IBinder.linkToDeath] so shell daemon death is reflected immediately with zero polling.
 */
object ShellBinderBridge {

    private const val TAG = "ShellBinderBridge"

    private val lock = Any()

    @Volatile
    private var rawBinder: IBinder? = null

    @Volatile
    private var proxy: IRecorderUserService? = null

    private var activeDeathRecipient: IBinder.DeathRecipient? = null

    /**
     * Local token returned to the shell daemon so it can `linkToDeath` on our app process
     * and automatically re-push its binder if Samsung kills and restarts CallRec.
     */
    val appToken: Binder = Binder()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _lastEvent = MutableStateFlow("غير متصل بخدمة الشيل بعد")
    val lastEvent: StateFlow<String> = _lastEvent.asStateFlow()

    private val waitingLatches = mutableListOf<CountDownLatch>()

    @Volatile
    private var stateListener: ((Boolean) -> Unit)? = null

    fun onBinderReceived(binder: IBinder) {
        val listenerToNotify: ((Boolean) -> Unit)?
        val latchesToRelease: List<CountDownLatch>

        synchronized(lock) {
            unlinkPreviousLocked()

            val serviceProxy = IRecorderUserService.Stub.asInterface(binder)
            val recipient = IBinder.DeathRecipient {
                handleBinderDeath(binder)
            }

            val linked = runCatching {
                binder.linkToDeath(recipient, 0)
                true
            }.getOrElse { error ->
                AppLogger.e(TAG, "فشل ربط linkToDeath على binder الشيل", error)
                false
            }

            if (!linked || !binder.isBinderAlive) {
                rawBinder = null
                proxy = null
                activeDeathRecipient = null
                _connected.value = false
                _lastEvent.value = "الـ Binder المستلم غير حي"
                AppLogger.w(TAG, "تم رفض binder غير حي أثناء onBinderReceived")
                return
            }

            rawBinder = binder
            proxy = serviceProxy
            activeDeathRecipient = recipient
            _connected.value = true
            _lastEvent.value = "متصل بخدمة الشيل (UID 2000)"

            latchesToRelease = waitingLatches.toList()
            waitingLatches.clear()
            listenerToNotify = stateListener
        }

        latchesToRelease.forEach { it.countDown() }
        AppLogger.i(TAG, "تم استلام وربط Shell Binder بنجاح — ${describe()}")
        listenerToNotify?.invoke(true)
    }

    fun isAlive(): Boolean {
        val current = rawBinder ?: return false
        val alive = runCatching { current.isBinderAlive && current.pingBinder() }.getOrDefault(false)
        if (!alive && _connected.value) {
            handleBinderDeath(current)
        }
        return alive
    }

    fun service(): IRecorderUserService? {
        return if (isAlive()) proxy else null
    }

    fun awaitReady(timeoutMs: Long): Boolean {
        if (isAlive()) return true
        if (timeoutMs <= 0L) return false

        val latch = CountDownLatch(1)
        synchronized(lock) {
            if (isAlive()) return true
            waitingLatches.add(latch)
        }

        val completed = runCatching {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)

        synchronized(lock) {
            waitingLatches.remove(latch)
        }
        return completed && isAlive()
    }

    fun describe(): String {
        val currentService = service() ?: return "غير متصل بخدمة الشيل"
        return runCatching {
            currentService.describe().orEmpty().ifBlank { "متصل بخدمة الشيل" }
        }.getOrElse { error ->
            AppLogger.w(TAG, "تعذر قراءة describe() من خدمة الشيل: ${error.javaClass.simpleName}")
            "تعذر قراءة وصف خدمة الشيل"
        }
    }

    fun setStateListener(listener: ((Boolean) -> Unit)?) {
        stateListener = listener
    }

    internal fun resetForTesting() {
        synchronized(lock) {
            unlinkPreviousLocked()
            rawBinder = null
            proxy = null
            _connected.value = false
            _lastEvent.value = "غير متصل بخدمة الشيل بعد"
            waitingLatches.forEach { it.countDown() }
            waitingLatches.clear()
            stateListener = null
        }
    }

    private fun handleBinderDeath(deadBinder: IBinder) {
        val listenerToNotify: ((Boolean) -> Unit)?
        synchronized(lock) {
            if (rawBinder !== deadBinder) return
            unlinkPreviousLocked()
            rawBinder = null
            proxy = null
            _connected.value = false
            _lastEvent.value = "انقطع الاتصال بخدمة الشيل (binderDied)"
            listenerToNotify = stateListener
        }
        AppLogger.w(TAG, "ماتت خدمة الشيل (binderDied) — تم تحديث حالة الاتصال فوراً")
        listenerToNotify?.invoke(false)
    }

    private fun unlinkPreviousLocked() {
        val prevBinder = rawBinder
        val prevRecipient = activeDeathRecipient
        if (prevBinder != null && prevRecipient != null) {
            runCatching { prevBinder.unlinkToDeath(prevRecipient, 0) }
        }
        activeDeathRecipient = null
    }
}

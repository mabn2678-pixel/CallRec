// app/src/main/java/com/mohammed/callrec/status/StatusRepository.kt
package com.mohammed.callrec.status

import android.content.Context
import com.mohammed.callrec.adb.AdbController
import com.mohammed.callrec.permissions.getMissingPermissions
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.shell.ShellBinderBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single source of truth for [AppStatus] observed by Home, Diagnostics, and ADB views.
 *
 * Combines instant reactive signals from [ShellBinderBridge.connected] and [AdbController.state]
 * with a lightweight 2-second backup refresh ticker for permission/system changes.
 */
object StatusRepository {

    private const val BACKUP_REFRESH_INTERVAL_MS: Long = 2_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initialized = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    private val _state = MutableStateFlow(AppStatus())
    val state: StateFlow<AppStatus> = _state.asStateFlow()

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!initialized.compareAndSet(false, true)) {
            refresh(ctx)
            return
        }

        AppSettings.init(ctx)
        scope.launch {
            refreshNow(ctx)
        }

        // دمج فوري لحالة Shell Binder وحالة AdbController
        scope.launch {
            combine(
                ShellBinderBridge.connected,
                AdbController.state,
                AdbController.statusMessage
            ) { _, _, _ ->
                buildSnapshot(ctx)
            }.collect { snapshot ->
                _state.value = snapshot
            }
        }

        // تحديث دوري احتياطي كل ثانيتين لالتقاط أي تغيير في الصلاحيات أو حالة النظام
        scope.launch {
            while (true) {
                delay(BACKUP_REFRESH_INTERVAL_MS)
                refreshNow(ctx)
            }
        }
    }

    fun refresh(context: Context? = appContext) {
        val ctx = context?.applicationContext ?: appContext ?: return
        scope.launch {
            refreshNow(ctx)
        }
    }

    private fun refreshNow(context: Context) {
        _state.value = buildSnapshot(context)
    }

    private fun buildSnapshot(context: Context): AppStatus {
        val missing = runCatching {
            getMissingPermissions(context).map { it.label }
        }.getOrDefault(emptyList())

        val alive = ShellBinderBridge.isAlive()
        val shellDetail = if (alive) {
            ShellBinderBridge.describe()
        } else {
            ShellBinderBridge.lastEvent.value
        }

        val adbStateName = AdbController.state.value.name
        val adbDetail = AdbController.statusMessage.value
        val paired = runCatching { AppSettings.adbPaired }.getOrDefault(false)

        return AppStatus(
            missingLabels = missing,
            shellAlive = alive,
            shellDetail = shellDetail,
            adbState = adbStateName,
            adbDetail = adbDetail,
            adbPaired = paired
        )
    }
}

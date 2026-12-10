// app/src/main/java/com/mohammed/callrec/adb/AdbNsdDiscovery.kt
package com.mohammed.callrec.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.mohammed.callrec.log.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.Inet4Address

/**
 * Reliable mDNS/NSD discovery for Android Wireless Debugging connect & pairing services.
 *
 * Designed specifically to work around Samsung NsdManager stability issues:
 * 1) Serializes `resolveService` calls through an [ArrayDeque] queue to prevent `FAILURE_ALREADY_ACTIVE`.
 * 2) Runs a 3-second Watchdog per service type: if `onDiscoveryStarted` does not arrive, re-registers
 *    with exponential backoff (500 ms up to 5,000 ms).
 * 3) Tears down all listeners, watchdogs, and queued resolves cleanly on [stopAll].
 */
class AdbNsdDiscovery(context: Context) {

    private val appContext: Context = context.applicationContext
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()

    private val _connectEndpoint = MutableStateFlow<Endpoint?>(null)
    val connectEndpoint: StateFlow<Endpoint?> = _connectEndpoint.asStateFlow()

    private val _pairingEndpoint = MutableStateFlow<Endpoint?>(null)
    val pairingEndpoint: StateFlow<Endpoint?> = _pairingEndpoint.asStateFlow()

    private val _lastError = MutableStateFlow("")
    val lastError: StateFlow<String> = _lastError.asStateFlow()

    private data class PendingResolve(
        val logicalType: String,
        val serviceInfo: NsdServiceInfo
    )

    private class ChannelState(val serviceType: String) {
        var listener: NsdManager.DiscoveryListener? = null
        var started: Boolean = false
        var backoffMs: Long = INITIAL_BACKOFF_MS
        var watchdogJob: Job? = null
        var retryJob: Job? = null
    }

    private val connectChannel = ChannelState(TYPE_CONNECT)
    private val pairingChannel = ChannelState(TYPE_PAIRING)

    private val resolveQueue = ArrayDeque<PendingResolve>()
    private var isResolving: Boolean = false
    private var resolveTimeoutJob: Job? = null
    private var resolveGeneration: Long = 0L

    @Volatile
    private var isRunning: Boolean = false

    fun startAll() {
        synchronized(lock) {
            if (nsdManager == null) {
                val msg = "خدمة NsdManager غير متاحة على هذا الجهاز"
                _lastError.value = msg
                AppLogger.e(TAG, msg)
                return
            }
            if (isRunning) {
                AppLogger.i(TAG, "اكتشاف NSD يعمل بالفعل — إعادة التحقق من القنوات")
            } else {
                isRunning = true
                _lastError.value = ""
                AppLogger.i(TAG, "بدء اكتشاف خدمات Wireless ADB عبر NsdManager")
            }
            startChannelLocked(connectChannel)
            startChannelLocked(pairingChannel)
        }
    }

    fun ensureRunning() {
        synchronized(lock) {
            if (!isRunning) {
                startAll()
                return
            }
            if (connectChannel.listener == null && connectChannel.retryJob == null) {
                startChannelLocked(connectChannel)
            }
            if (pairingChannel.listener == null && pairingChannel.retryJob == null) {
                startChannelLocked(pairingChannel)
            }
        }
    }

    fun stopAll() {
        val listenersToStop = mutableListOf<NsdManager.DiscoveryListener>()
        synchronized(lock) {
            if (!isRunning &&
                connectChannel.listener == null &&
                pairingChannel.listener == null &&
                resolveQueue.isEmpty()
            ) {
                return
            }

            isRunning = false
            resolveGeneration++
            isResolving = false
            resolveTimeoutJob?.cancel()
            resolveTimeoutJob = null
            resolveQueue.clear()

            collectAndResetChannelLocked(connectChannel, listenersToStop)
            collectAndResetChannelLocked(pairingChannel, listenersToStop)
        }

        val manager = nsdManager
        if (manager != null) {
            listenersToStop.forEach { listener ->
                runCatching {
                    manager.stopServiceDiscovery(listener)
                }.onFailure { error ->
                    AppLogger.w(TAG, "تجاهل خطأ إيقاف مستمع NSD: ${error.javaClass.simpleName}")
                }
            }
        }
        AppLogger.i(TAG, "تم إيقاف اكتشاف NSD بالكامل وتنظيف طابور الحل")
    }

    fun forgetConnectEndpoint() {
        _connectEndpoint.value = null
        AppLogger.i(TAG, "تم مسح نقطة اتصال ADB المحفوظة مؤقتاً (connectEndpoint)")
    }

    private fun startChannelLocked(channel: ChannelState) {
        if (!isRunning) return
        val manager = nsdManager ?: return
        if (channel.listener != null) return

        channel.retryJob?.cancel()
        channel.retryJob = null
        channel.watchdogJob?.cancel()
        channel.started = false

        val listener = createDiscoveryListener(channel)
        channel.listener = listener

        val registered = runCatching {
            manager.discoverServices(
                channel.serviceType,
                NsdManager.PROTOCOL_DNS_SD,
                listener
            )
            true
        }.getOrElse { error ->
            channel.listener = null
            val msg = "فشل تسجيل اكتشاف ${channel.serviceType}: ${error.message ?: error.javaClass.simpleName}"
            _lastError.value = msg
            AppLogger.e(TAG, msg, error)
            scheduleRetryLocked(channel, reason = "exception_on_discover")
            false
        }

        if (registered) {
            channel.watchdogJob = scope.launch {
                delay(WATCHDOG_TIMEOUT_MS)
                onWatchdogExpired(channel, listener)
            }
        }
    }

    private fun onWatchdogExpired(
        channel: ChannelState,
        expectedListener: NsdManager.DiscoveryListener
    ) {
        var staleListener: NsdManager.DiscoveryListener? = null
        synchronized(lock) {
            if (!isRunning) return
            if (channel.listener !== expectedListener || channel.started) return

            staleListener = channel.listener
            channel.listener = null
            channel.started = false
            channel.watchdogJob = null

            val msg = "تأخر استجابة NsdManager لـ ${channel.serviceType} (${WATCHDOG_TIMEOUT_MS}ms) — إعادة المحاولة بعد ${channel.backoffMs}ms"
            _lastError.value = msg
            AppLogger.w(TAG, msg)
            scheduleRetryLocked(channel, reason = "watchdog_timeout")
        }

        staleListener?.let { listener ->
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
    }

    private fun scheduleRetryLocked(channel: ChannelState, reason: String) {
        if (!isRunning) return
        channel.retryJob?.cancel()
        val delayMs = channel.backoffMs
        channel.backoffMs = (channel.backoffMs * 2L).coerceAtMost(MAX_BACKOFF_MS)

        channel.retryJob = scope.launch {
            delay(delayMs)
            synchronized(lock) {
                channel.retryJob = null
                if (!isRunning) return@synchronized
                AppLogger.i(TAG, "إعادة تسجيل اكتشاف ${channel.serviceType} (السبب: $reason، الانتظار السابق: ${delayMs}ms)")
                startChannelLocked(channel)
            }
        }
    }

    private fun collectAndResetChannelLocked(
        channel: ChannelState,
        outListeners: MutableList<NsdManager.DiscoveryListener>
    ) {
        channel.watchdogJob?.cancel()
        channel.watchdogJob = null
        channel.retryJob?.cancel()
        channel.retryJob = null
        channel.started = false
        channel.backoffMs = INITIAL_BACKOFF_MS
        channel.listener?.let { outListeners.add(it) }
        channel.listener = null
    }

    private fun createDiscoveryListener(channel: ChannelState): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                var listenerToStop: NsdManager.DiscoveryListener? = null
                synchronized(lock) {
                    if (channel.listener !== this) return
                    listenerToStop = channel.listener
                    channel.listener = null
                    channel.started = false
                    channel.watchdogJob?.cancel()
                    channel.watchdogJob = null

                    val msg = "فشل بدء اكتشاف $serviceType (errorCode=$errorCode)"
                    _lastError.value = msg
                    AppLogger.w(TAG, msg)
                    scheduleRetryLocked(channel, reason = "start_failed_$errorCode")
                }
                listenerToStop?.let { runCatching { nsdManager?.stopServiceDiscovery(it) } }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                AppLogger.w(TAG, "فشل إيقاف اكتشاف $serviceType (errorCode=$errorCode)")
            }

            override fun onDiscoveryStarted(serviceType: String) {
                synchronized(lock) {
                    if (channel.listener !== this) return
                    channel.started = true
                    channel.backoffMs = INITIAL_BACKOFF_MS
                    channel.watchdogJob?.cancel()
                    channel.watchdogJob = null
                }
                AppLogger.i(TAG, "بدأ اكتشاف الخدمة بنجاح: $serviceType")
            }

            override fun onDiscoveryStopped(serviceType: String) {
                synchronized(lock) {
                    if (channel.listener !== this) return
                    channel.listener = null
                    channel.started = false
                    channel.watchdogJob?.cancel()
                    channel.watchdogJob = null

                    if (isRunning) {
                        AppLogger.w(TAG, "توقف اكتشاف $serviceType بشكل غير متوقع — جدولة إعادة التشغيل")
                        scheduleRetryLocked(channel, reason = "stopped_unexpectedly")
                    }
                }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!isRunning) return
                enqueueResolve(channel.serviceType, serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (!isRunning) return
                AppLogger.i(TAG, "اختفت خدمة NSD: ${serviceInfo.serviceName} (${channel.serviceType})")
                when (channel.serviceType) {
                    TYPE_CONNECT -> _connectEndpoint.value = null
                    TYPE_PAIRING -> _pairingEndpoint.value = null
                }
            }
        }
    }

    private fun enqueueResolve(logicalType: String, serviceInfo: NsdServiceInfo) {
        synchronized(lock) {
            if (!isRunning) return
            val alreadyQueued = resolveQueue.any {
                it.logicalType == logicalType && it.serviceInfo.serviceName == serviceInfo.serviceName
            }
            if (!alreadyQueued) {
                resolveQueue.addLast(PendingResolve(logicalType, serviceInfo))
            }
            if (!isResolving) {
                pumpResolveQueueLocked()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun pumpResolveQueueLocked() {
        if (!isRunning || isResolving) return
        val manager = nsdManager ?: return
        val next = resolveQueue.removeFirstOrNull() ?: return

        isResolving = true
        val currentGen = ++resolveGeneration

        resolveTimeoutJob?.cancel()
        resolveTimeoutJob = scope.launch {
            delay(RESOLVE_TIMEOUT_MS)
            synchronized(lock) {
                if (isResolving && resolveGeneration == currentGen) {
                    isResolving = false
                    AppLogger.w(TAG, "انتهت مهلة resolveService للخدمة ${next.serviceInfo.serviceName} — المتابعة للعنصر التالي")
                    pumpResolveQueueLocked()
                }
            }
        }

        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                synchronized(lock) {
                    if (resolveGeneration != currentGen) return
                    resolveTimeoutJob?.cancel()
                    resolveTimeoutJob = null
                    isResolving = false

                    val msg = "فشل حل الخدمة ${serviceInfo.serviceName} (${next.logicalType}) errorCode=$errorCode"
                    _lastError.value = msg
                    AppLogger.w(TAG, msg)
                    pumpResolveQueueLocked()
                }
            }

            override fun onServiceResolved(resolvedInfo: NsdServiceInfo) {
                val resolvedEndpoint = extractEndpoint(resolvedInfo)
                synchronized(lock) {
                    if (resolveGeneration != currentGen) return
                    resolveTimeoutJob?.cancel()
                    resolveTimeoutJob = null
                    isResolving = false

                    if (isRunning && resolvedEndpoint != null && resolvedEndpoint.usable) {
                        when (next.logicalType) {
                            TYPE_CONNECT -> {
                                _connectEndpoint.value = resolvedEndpoint
                                AppLogger.i(TAG, "تم اكتشاف نقطة اتصال ADB: ${resolvedEndpoint.asAddress()}")
                            }
                            TYPE_PAIRING -> {
                                _pairingEndpoint.value = resolvedEndpoint
                                AppLogger.i(TAG, "تم اكتشاف نقطة إقران ADB: ${resolvedEndpoint.asAddress()}")
                            }
                        }
                    } else if (resolvedEndpoint == null) {
                        AppLogger.w(TAG, "تم حل الخدمة ${resolvedInfo.serviceName} ولكن بدون عنوان IPv4 صالح")
                    }

                    pumpResolveQueueLocked()
                }
            }
        }

        val started = runCatching {
            manager.resolveService(next.serviceInfo, resolveListener)
            true
        }.getOrElse { error ->
            AppLogger.w(TAG, "استثناء أثناء resolveService: ${error.javaClass.simpleName}")
            false
        }

        if (!started) {
            resolveTimeoutJob?.cancel()
            resolveTimeoutJob = null
            isResolving = false
            pumpResolveQueueLocked()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractEndpoint(serviceInfo: NsdServiceInfo): Endpoint? {
        val port = serviceInfo.port
        if (port !in 1..65535) return null

        val hostObj = serviceInfo.host
        val hostAddress = when {
            hostObj is Inet4Address -> hostObj.hostAddress
            hostObj != null -> hostObj.hostAddress
            else -> null
        }?.trim().orEmpty()

        if (hostAddress.isBlank()) return null
        val endpoint = Endpoint(host = hostAddress, port = port)
        return if (endpoint.usable) endpoint else null
    }

    companion object {
        private const val TAG = "AdbNsdDiscovery"

        const val TYPE_CONNECT: String = "_adb-tls-connect._tcp"
        const val TYPE_PAIRING: String = "_adb-tls-pairing._tcp"

        private const val WATCHDOG_TIMEOUT_MS: Long = 3_000L
        private const val RESOLVE_TIMEOUT_MS: Long = 4_000L
        private const val INITIAL_BACKOFF_MS: Long = 500L
        private const val MAX_BACKOFF_MS: Long = 5_000L
    }
}

// app/src/main/java/com/mohammed/callrec/adb/PortScanner.kt
package com.mohammed.callrec.adb

import com.mohammed.callrec.log.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bounded parallel TCP port scanner over the Android Wireless Debugging port range (30000..47000).
 *
 * Strictly capped at [MAX_SCAN_DURATION_MS] (5 seconds) regardless of port count or host count,
 * and used ONLY as a fallback when no manual port is configured and mDNS did not discover an endpoint.
 */
object PortScanner {

    private const val TAG = "PortScanner"

    const val PORT_RANGE_START: Int = 30000
    const val PORT_RANGE_END: Int = 47000
    const val DEFAULT_TIMEOUT_MS: Int = 100
    const val DEFAULT_CONCURRENCY: Int = 96
    const val MAX_SCAN_DURATION_MS: Long = 5_000L

    suspend fun scan(
        hosts: List<String>,
        portRange: IntRange = PORT_RANGE_START..PORT_RANGE_END,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        concurrency: Int = DEFAULT_CONCURRENCY,
        maxDurationMs: Long = MAX_SCAN_DURATION_MS
    ): List<Endpoint> = withContext(Dispatchers.IO) {
        val validHosts = hosts.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (validHosts.isEmpty() || portRange.isEmpty()) {
            return@withContext emptyList()
        }

        val effectiveMaxDurationMs = maxDurationMs.coerceIn(200L, MAX_SCAN_DURATION_MS)
        val startTime = System.currentTimeMillis()
        val deadlineMs = startTime + effectiveMaxDurationMs
        val totalPorts = (portRange.last - portRange.first + 1)
        val workerCount = concurrency.coerceIn(1, minOf(256, totalPorts))
        val discovered = Collections.synchronizedList(mutableListOf<Endpoint>())

        AppLogger.i(
            TAG,
            "بدء الفحص الاحتياطي للمنافذ (${portRange.first}..${portRange.last}) على ${validHosts.size} مضيف محلي (حد أقصى=${effectiveMaxDurationMs}ms)"
        )

        withTimeoutOrNull(effectiveMaxDurationMs) {
            for (host in validHosts) {
                currentCoroutineContext().ensureActive()
                if (System.currentTimeMillis() >= deadlineMs) break

                val nextPort = AtomicInteger(portRange.first)
                val endPort = portRange.last

                coroutineScope {
                    repeat(workerCount) {
                        launch(Dispatchers.IO) {
                            while (System.currentTimeMillis() < deadlineMs) {
                                currentCoroutineContext().ensureActive()
                                val port = nextPort.getAndIncrement()
                                if (port > endPort) break

                                val remainingMs = (deadlineMs - System.currentTimeMillis()).toInt()
                                if (remainingMs <= 0) break
                                val probeTimeout = minOf(timeoutMs, remainingMs).coerceAtLeast(25)

                                if (isTcpPortOpen(host = host, port = port, timeoutMs = probeTimeout)) {
                                    val endpoint = Endpoint(host = host, port = port)
                                    if (endpoint.usable) {
                                        discovered.add(endpoint)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val sortedResult = synchronized(discovered) {
            discovered.toList()
        }
            .distinct()
            .sortedWith(compareBy<Endpoint>({ validHosts.indexOf(it.host) }, { it.port }))

        val elapsedMs = System.currentTimeMillis() - startTime
        AppLogger.i(
            TAG,
            "انتهى فحص المنافذ خلال ${elapsedMs}ms — تم العثور على ${sortedResult.size} منفذ مفتوح"
        )

        sortedResult
    }

    /**
     * Quick single-endpoint TCP reachability probe bounded by [timeoutMs].
     */
    fun isTcpPortOpen(host: String, port: Int, timeoutMs: Int = 2_000): Boolean {
        if (host.isBlank() || port !in 1..65535) return false
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs.coerceAtLeast(50))
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}

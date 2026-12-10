// app/src/main/java/com/mohammed/callrec/adb/PortScanner.kt
package com.mohammed.callrec.adb

import com.mohammed.callrec.log.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fast parallel TCP port scanner over the Android Wireless Debugging port range (30000..47000).
 * Used only as a local fallback when mDNS/NsdManager fails to resolve the connect port.
 */
object PortScanner {

    private const val TAG = "PortScanner"

    const val PORT_RANGE_START: Int = 30000
    const val PORT_RANGE_END: Int = 47000
    const val DEFAULT_TIMEOUT_MS: Int = 100
    const val DEFAULT_CONCURRENCY: Int = 96

    suspend fun scan(
        hosts: List<String>,
        portRange: IntRange = PORT_RANGE_START..PORT_RANGE_END,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        concurrency: Int = DEFAULT_CONCURRENCY
    ): List<Endpoint> = withContext(Dispatchers.IO) {
        val validHosts = hosts.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (validHosts.isEmpty() || portRange.isEmpty()) {
            return@withContext emptyList()
        }

        val startTime = System.currentTimeMillis()
        val totalPorts = (portRange.last - portRange.first + 1)
        val workerCount = concurrency.coerceIn(1, minOf(256, totalPorts))
        val discovered = Collections.synchronizedList(mutableListOf<Endpoint>())

        AppLogger.i(
            TAG,
            "بدء الفحص الاحتياطي للمنافذ (${portRange.first}..${portRange.last}) على ${validHosts.size} مضيف محلي (timeout=${timeoutMs}ms)"
        )

        for (host in validHosts) {
            currentCoroutineContext().ensureActive()
            val nextPort = AtomicInteger(portRange.first)
            val endPort = portRange.last

            coroutineScope {
                repeat(workerCount) {
                    launch(Dispatchers.IO) {
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val port = nextPort.getAndIncrement()
                            if (port > endPort) break

                            if (isTcpPortOpen(host = host, port = port, timeoutMs = timeoutMs)) {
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

        val sortedResult = discovered
            .distinct()
            .sortedWith(compareBy<Endpoint>({ validHosts.indexOf(it.host) }, { it.port }))

        val elapsedMs = System.currentTimeMillis() - startTime
        AppLogger.i(
            TAG,
            "انتهى فحص المنافذ خلال ${elapsedMs}ms — تم العثور على ${sortedResult.size} منفذ مفتوح"
        )

        sortedResult
    }

    private fun isTcpPortOpen(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}

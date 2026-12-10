// app/src/main/java/com/mohammed/callrec/adb/LocalHosts.kt
package com.mohammed.callrec.adb

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.mohammed.callrec.log.AppLogger
import java.net.Inet4Address

/**
 * Resolves strictly local device addresses (Wi-Fi IPv4 + loopback 127.0.0.1) for on-device Wireless ADB.
 * Never returns external or non-local host addresses.
 */
object LocalHosts {

    private const val TAG = "LocalHosts"

    const val LOOPBACK: String = "127.0.0.1"

    fun wifiAddresses(context: Context): List<String> {
        val connectivityManager =
            context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return emptyList()

        return runCatching {
            val orderedNetworks = LinkedHashSet<Network>()
            connectivityManager.activeNetwork?.let { orderedNetworks.add(it) }
            @Suppress("DEPRECATION")
            connectivityManager.allNetworks.forEach { orderedNetworks.add(it) }

            val addresses = LinkedHashSet<String>()
            for (network in orderedNetworks) {
                val capabilities = connectivityManager.getNetworkCapabilities(network) ?: continue
                if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue

                val linkProperties = connectivityManager.getLinkProperties(network) ?: continue
                for (linkAddress in linkProperties.linkAddresses) {
                    val inetAddress = linkAddress.address
                    if (inetAddress is Inet4Address &&
                        !inetAddress.isLoopbackAddress &&
                        !inetAddress.isLinkLocalAddress &&
                        !inetAddress.isAnyLocalAddress &&
                        inetAddress.isSiteLocalAddress
                    ) {
                        val hostAddress = inetAddress.hostAddress
                        if (!hostAddress.isNullOrBlank()) {
                            addresses.add(hostAddress)
                        }
                    }
                }
            }
            addresses.toList()
        }.getOrElse { error ->
            AppLogger.w(TAG, "تعذر قراءة عناوين الواي فاي المحلية: ${error.javaClass.simpleName}")
            emptyList()
        }
    }

    /**
     * Returns local Wi-Fi IPv4 addresses first, followed by [LOOPBACK] ("127.0.0.1") only.
     */
    fun ordered(context: Context): List<String> {
        val result = LinkedHashSet<String>()
        result.addAll(wifiAddresses(context))
        result.add(LOOPBACK)
        return result.toList()
    }

    fun isLocalAllowed(context: Context, host: String): Boolean {
        val normalized = host.trim()
        if (normalized == LOOPBACK) return true
        return normalized in wifiAddresses(context)
    }
}

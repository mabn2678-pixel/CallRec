// app/src/main/java/com/mohammed/callrec/adb/Endpoint.kt
package com.mohammed.callrec.adb

/**
 * Represents a local TCP endpoint (host + port) for Wireless ADB pairing or connection.
 */
data class Endpoint(
    val host: String,
    val port: Int
) {
    val usable: Boolean
        get() = port in 1..65535 && host.isNotBlank()

    fun asAddress(): String = "$host:$port"
}

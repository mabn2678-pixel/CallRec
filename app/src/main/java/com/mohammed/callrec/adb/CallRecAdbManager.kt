// app/src/main/java/com/mohammed/callrec/adb/CallRecAdbManager.kt
package com.mohammed.callrec.adb

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit

/**
 * Local Wireless ADB connection manager built on `libadb-android` [AbsAdbConnectionManager].
 * Uses [AdbIdentity] RSA-2048/X.509 credentials, enforces a strict 5-second timeout, and supports
 * non-blocking [reset] on timeout so a stuck socket can never block reconnects.
 */
class CallRecAdbManager private constructor(
    private val adbPrivateKey: PrivateKey,
    private val adbCertificate: X509Certificate
) : AbsAdbConnectionManager() {

    init {
        setApi(Build.VERSION.SDK_INT)
        setHostAddress(LocalHosts.LOOPBACK)
        setTimeout(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        setThrowOnUnauthorised(true)
    }

    override fun getPrivateKey(): PrivateKey = adbPrivateKey

    override fun getCertificate(): Certificate = adbCertificate

    override fun getDeviceName(): String = DEVICE_NAME

    companion object {
        const val DEVICE_NAME: String = "CallRec"
        private const val DEFAULT_TIMEOUT_SECONDS: Long = 5L

        @Volatile
        private var instance: CallRecAdbManager? = null

        fun getInstance(context: Context): CallRecAdbManager {
            instance?.let { return it }
            return synchronized(this) {
                instance?.let { return it }
                val (privateKey, certificate) = AdbIdentity.keys(context)
                CallRecAdbManager(
                    adbPrivateKey = privateKey,
                    adbCertificate = certificate
                ).also { created ->
                    instance = created
                }
            }
        }

        /**
         * Detaches the current singleton immediately and disconnects/closes it asynchronously on a
         * daemon thread so the next [getInstance] creates a clean manager without ever blocking.
         */
        fun reset() {
            val previous = synchronized(this) {
                val old = instance
                instance = null
                old
            }
            if (previous != null) {
                Thread(
                    {
                        runCatching { previous.disconnect() }
                        runCatching { previous.close() }
                    },
                    "callrec-adb-manager-reset"
                ).apply {
                    isDaemon = true
                    start()
                }
            }
        }
    }
}

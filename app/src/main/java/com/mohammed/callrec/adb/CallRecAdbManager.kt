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
 * Uses [AdbIdentity] RSA-2048/X.509 credentials and defaults to local loopback (`127.0.0.1`).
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
        private const val DEFAULT_TIMEOUT_SECONDS: Long = 15L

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
    }
}

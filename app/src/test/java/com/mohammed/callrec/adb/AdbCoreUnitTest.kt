// app/src/test/java/com/mohammed/callrec/adb/AdbCoreUnitTest.kt
package com.mohammed.callrec.adb

import com.mohammed.callrec.log.AppLogger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.Security
import java.security.interfaces.RSAPublicKey

class AdbCoreUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var adbDir: File
    private lateinit var logsDir: File

    @Before
    fun setUp() {
        adbDir = tempFolder.newFolder("adb")
        logsDir = tempFolder.newFolder("logs")
        AppLogger.initWithDirectory(logsDir)
        AppLogger.clear()
        AdbIdentity.clearCacheForTesting()
    }

    @After
    fun tearDown() {
        AdbIdentity.clearCacheForTesting()
        AppLogger.clear()
    }

    @Test
    fun `adb identity generates caches reloads rsa 2048 cert without modifying providers or logging secrets`() {
        val providersBefore = Security.getProviders().map { it.name }

        val firstPair = AdbIdentity.keysInDirectory(adbDir)
        val secondPair = AdbIdentity.keysInDirectory(adbDir)

        // Cached in memory
        assertSame(firstPair.first, secondPair.first)
        assertSame(firstPair.second, secondPair.second)

        // RSA 2048 & valid self-signed certificate
        val rsaPub = firstPair.second.publicKey as RSAPublicKey
        assertEquals(2048, rsaPub.modulus.bitLength())
        firstPair.second.verify(firstPair.second.publicKey)

        // PEM files persisted
        val keyFile = File(adbDir, "adbkey.pem")
        val certFile = File(adbDir, "adbcert.pem")
        assertTrue(keyFile.exists())
        assertTrue(certFile.exists())

        // Reloaded from disk matches byte-for-byte
        AdbIdentity.clearCacheForTesting()
        val reloaded = AdbIdentity.keysInDirectory(adbDir)
        assertArrayEquals(firstPair.first.encoded, reloaded.first.encoded)
        assertArrayEquals(firstPair.second.encoded, reloaded.second.encoded)

        // Security providers untouched
        val providersAfter = Security.getProviders().map { it.name }
        assertEquals(providersBefore, providersAfter)

        // Never leaks private key or cert into AppLogger
        val logs = AppLogger.readAll()
        assertFalse(logs.contains("BEGIN PRIVATE KEY"))
        assertFalse(logs.contains("BEGIN CERTIFICATE"))
        assertFalse(logs.contains("MII"))
    }

    @Test
    fun `endpoint usable checks host and port range`() {
        assertTrue(Endpoint("127.0.0.1", 5555).usable)
        assertTrue(Endpoint("192.168.1.10", 1).usable)
        assertTrue(Endpoint("192.168.1.10", 65535).usable)

        assertFalse(Endpoint("", 5555).usable)
        assertFalse(Endpoint("   ", 5555).usable)
        assertFalse(Endpoint("127.0.0.1", 0).usable)
        assertFalse(Endpoint("127.0.0.1", -1).usable)
        assertFalse(Endpoint("127.0.0.1", 65536).usable)
    }

    @Test
    fun `port scanner detects open local tcp port within range`() = runBlocking {
        ServerSocket(0, 5, InetAddress.getByName(LocalHosts.LOOPBACK)).use { server ->
            val openPort = server.localPort
            val start = (openPort - 5).coerceAtLeast(1)
            val end = (openPort + 5).coerceAtMost(65535)

            val found = PortScanner.scan(
                hosts = listOf(LocalHosts.LOOPBACK),
                portRange = start..end,
                timeoutMs = 150,
                concurrency = 16
            )

            assertTrue(
                "Expected PortScanner to detect open loopback port $openPort, found=$found",
                found.any { it.host == LocalHosts.LOOPBACK && it.port == openPort }
            )
        }
    }

    @Test
    fun `port scanner isTcpPortOpen validates open port and rejects out-of-range ports`() {
        assertFalse(PortScanner.isTcpPortOpen(LocalHosts.LOOPBACK, 0, timeoutMs = 100))
        assertFalse(PortScanner.isTcpPortOpen(LocalHosts.LOOPBACK, 70000, timeoutMs = 100))
        assertFalse(PortScanner.isTcpPortOpen("", 5555, timeoutMs = 100))

        ServerSocket(0, 5, InetAddress.getByName(LocalHosts.LOOPBACK)).use { server ->
            assertTrue(
                PortScanner.isTcpPortOpen(
                    host = LocalHosts.LOOPBACK,
                    port = server.localPort,
                    timeoutMs = 500
                )
            )
        }
    }

    @Test
    fun `port scanner respects hard maxDurationMs cap`() = runBlocking {
        val startMs = System.currentTimeMillis()
        PortScanner.scan(
            hosts = listOf(LocalHosts.LOOPBACK),
            portRange = 30000..64000,
            timeoutMs = 150,
            concurrency = 16,
            maxDurationMs = 350L
        )
        val elapsedMs = System.currentTimeMillis() - startMs
        assertTrue(
            "Expected PortScanner to stop promptly around maxDurationMs cap, took ${elapsedMs}ms",
            elapsedMs < 2_500L
        )
    }
}

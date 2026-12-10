// app/src/test/java/com/mohammed/callrec/log/LoggerUnitTest.kt
package com.mohammed.callrec.log

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class LoggerUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var logsDir: File

    @Before
    fun setUp() {
        logsDir = tempFolder.newFolder("logs")
        AppLogger.initWithDirectory(logsDir)
        AppLogger.clear()
    }

    @After
    fun tearDown() {
        CrashLogger.resetForTesting()
        AppLogger.clear()
    }

    @Test
    fun `app logger formats lines with timestamp level tag and message`() {
        AppLogger.i("InitTag", "hello info")
        AppLogger.w("WarnTag", "hello warn")
        AppLogger.e("ErrTag", "hello error", IllegalArgumentException("bad arg"))

        val content = AppLogger.readAll()
        val lineRegex = Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3} [IWE]/[^:]+: .+$""")
        val headerLines = content.lines().filter {
            it.contains("InitTag") || it.contains("WarnTag") || it.contains("ErrTag")
        }

        assertEquals(3, headerLines.size)
        headerLines.forEach { line ->
            assertTrue("Line did not match expected format: $line", lineRegex.matches(line))
        }
        assertTrue(content.contains("IllegalArgumentException: bad arg"))
    }

    @Test
    fun `app logger rotates active log to app log 1 when exceeding 1MB`() {
        val chunk = "A".repeat(32 * 1024) // 32 KB per entry
        repeat(35) { index ->
            AppLogger.i("RotationTest", "entry-$index-$chunk")
        }

        val activeFile = File(logsDir, "app.log")
        val rotatedFile = File(logsDir, "app.log.1")

        assertTrue("Active app.log should exist", activeFile.exists())
        assertTrue("Rotated app.log.1 should exist after exceeding 1 MB", rotatedFile.exists())
        assertTrue("Active app.log should remain <= 1 MB", activeFile.length() <= AppLogger.MAX_LOG_SIZE_BYTES)
        assertTrue("hasRotatedBackup should return true", AppLogger.hasRotatedBackup())

        AppLogger.clear()
        assertFalse(activeFile.exists())
        assertFalse(rotatedFile.exists())
        assertEquals("", AppLogger.readAll())
    }

    @Test
    fun `app logger is thread safe across concurrent writers`() {
        val threads = 8
        val messagesPerThread = 25
        val executor = Executors.newFixedThreadPool(threads)
        val latch = CountDownLatch(threads)

        repeat(threads) { t ->
            executor.execute {
                try {
                    repeat(messagesPerThread) { m ->
                        AppLogger.i("Thread$t", "msg-$m")
                    }
                } finally {
                    latch.countDown()
                }
            }
        }

        assertTrue(latch.await(10, TimeUnit.SECONDS))
        executor.shutdown()

        val lines = AppLogger.readAll().lines().filter { it.isNotBlank() }
        assertEquals(threads * messagesPerThread, lines.size)
    }

    @Test
    fun `crash logger logs stack trace and delegates to original uncaught handler`() {
        val originalCalled = AtomicBoolean(false)
        val originalHandler = Thread.UncaughtExceptionHandler { _, _ ->
            originalCalled.set(true)
        }
        val priorSystemHandler = Thread.getDefaultUncaughtExceptionHandler()
        try {
            Thread.setDefaultUncaughtExceptionHandler(originalHandler)
            CrashLogger.install()

            val installedHandler = Thread.getDefaultUncaughtExceptionHandler()
            val simulatedCrash = RuntimeException("simulated fatal crash")
            installedHandler?.uncaughtException(Thread.currentThread(), simulatedCrash)

            assertTrue("Original handler must be invoked", originalCalled.get())
            val logs = AppLogger.readAll()
            assertTrue(logs.contains("FATAL UNCAUGHT EXCEPTION"))
            assertTrue(logs.contains("RuntimeException: simulated fatal crash"))
        } finally {
            CrashLogger.resetForTesting()
            Thread.setDefaultUncaughtExceptionHandler(priorSystemHandler)
        }
    }
}

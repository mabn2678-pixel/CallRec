// app/src/test/java/com/mohammed/callrec/shell/ShellBinderBridgeUnitTest.kt
package com.mohammed.callrec.shell

import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import com.mohammed.callrec.IRecorderUserService
import com.mohammed.callrec.log.AppLogger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileDescriptor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ShellBinderBridgeUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setUp() {
        AppLogger.initWithDirectory(tempFolder.newFolder("logs"))
        AppLogger.clear()
        ShellBinderBridge.resetForTesting()
    }

    @After
    fun tearDown() {
        ShellBinderBridge.resetForTesting()
        AppLogger.clear()
    }

    @Test
    fun `shell binder bridge connects wakes awaitReady and reacts to DeathRecipient`() {
        val fakeService = FakeRecorderService()
        val fakeBinder = FakeIBinder(fakeService)
        val listenerEvents = mutableListOf<Boolean>()
        ShellBinderBridge.setStateListener { listenerEvents.add(it) }

        val awaitResult = AtomicBoolean(false)
        val waiterStarted = CountDownLatch(1)
        val waiterDone = CountDownLatch(1)

        val waiter = Thread {
            waiterStarted.countDown()
            awaitResult.set(ShellBinderBridge.awaitReady(2_000L))
            waiterDone.countDown()
        }
        waiter.start()
        assertTrue(waiterStarted.await(1, TimeUnit.SECONDS))

        // Push binder from simulated shell provider
        ShellBinderBridge.onBinderReceived(fakeBinder)

        assertTrue(waiterDone.await(2, TimeUnit.SECONDS))
        assertTrue("awaitReady should wake and return true", awaitResult.get())
        assertTrue(ShellBinderBridge.connected.value)
        assertTrue(ShellBinderBridge.isAlive())
        assertNotNull(ShellBinderBridge.service())
        assertEquals("FakeShellService(uid=2000)", ShellBinderBridge.describe())

        // Simulate shell process death
        fakeBinder.simulateDeath()

        assertFalse(ShellBinderBridge.connected.value)
        assertFalse(ShellBinderBridge.isAlive())
        assertNull(ShellBinderBridge.service())
        assertEquals(listOf(true, false), listenerEvents)
    }

    private class FakeRecorderService : IRecorderUserService {
        override fun asBinder(): IBinder = throw UnsupportedOperationException()
        override fun destroy() = Unit
        override fun getUid(): Int = 2000
        override fun describe(): String = "FakeShellService(uid=2000)"
        override fun startCapture(fd: android.os.ParcelFileDescriptor?, seconds: Int, sampleRate: Int) = Unit
        override fun stopCapture() = Unit
        override fun isCapturing(): Boolean = false
        override fun getPeakLevel(): Int = 0
        override fun getBytesWritten(): Int = 0
        override fun lastError(): String = ""
        override fun state(): String = "IDLE"
        override fun startCaptureFormat(
            fd: android.os.ParcelFileDescriptor?,
            seconds: Int,
            sampleRate: Int,
            container: String?
        ) = Unit
    }

    private class FakeIBinder(
        private val localService: IRecorderUserService
    ) : IBinder {
        private var alive = true
        private val recipients = mutableListOf<IBinder.DeathRecipient>()

        fun simulateDeath() {
            alive = false
            recipients.toList().forEach { it.binderDied() }
        }

        override fun getInterfaceDescriptor(): String = IRecorderUserService.DESCRIPTOR
        override fun pingBinder(): Boolean = alive
        override fun isBinderAlive(): Boolean = alive
        override fun queryLocalInterface(descriptor: String): IInterface? {
            return if (descriptor == IRecorderUserService.DESCRIPTOR) localService else null
        }

        override fun dump(fd: FileDescriptor, args: Array<out String>?) = Unit
        override fun dumpAsync(fd: FileDescriptor, args: Array<out String>?) = Unit
        override fun transact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = false

        override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) {
            recipients.add(recipient)
        }

        override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean {
            return recipients.remove(recipient)
        }
    }
}

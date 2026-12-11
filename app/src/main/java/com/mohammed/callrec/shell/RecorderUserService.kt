// app/src/main/java/com/mohammed/callrec/shell/RecorderUserService.kt
package com.mohammed.callrec.shell

import android.content.Context
import android.os.Binder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import com.mohammed.callrec.IRecorderUserService

/**
 * AIDL service implementation hosted inside the UID-2000 shell process (`ShellRecorderMain`).
 *
 * Security boundary: every AIDL entry point strictly enforces
 * `Binder.getCallingUid() == allowedAppUid` before touching [CallRecorder], rejecting any other
 * local process with [SecurityException].
 */
class RecorderUserService(
    appContext: Context?,
    private val allowedUidProvider: () -> Int,
    private val logSink: ((String) -> Unit)? = null,
    private val callingUidProvider: () -> Int = { Binder.getCallingUid() }
) : IRecorderUserService.Stub() {

    constructor() : this(
        appContext = null,
        allowedUidProvider = { Process.myUid() },
        logSink = null
    )

    constructor(appContext: Context) : this(
        appContext = appContext,
        allowedUidProvider = { appContext.applicationInfo?.uid ?: Process.myUid() },
        logSink = null
    )

    private val recorder = CallRecorder(
        baseContext = appContext,
        logSink = logSink
    )

    internal fun enforceAllowedCaller(methodName: String) {
        verifyCallerUid(
            callingUid = callingUidProvider(),
            allowedUid = allowedUidProvider(),
            methodName = methodName,
            logSink = logSink
        )
    }

    companion object {
        internal fun verifyCallerUid(
            callingUid: Int,
            allowedUid: Int,
            methodName: String,
            logSink: ((String) -> Unit)? = null
        ) {
            if (allowedUid <= 0 || callingUid != allowedUid) {
                logSink?.invoke(
                    "[RecorderUserService] Rejected unauthorized $methodName call (callingUid=$callingUid, expectedUid=$allowedUid)"
                )
                throw SecurityException(
                    "Unauthorized caller UID=$callingUid for $methodName"
                )
            }
        }
    }

    override fun destroy() {
        enforceAllowedCaller("destroy")
        logSink?.invoke("[RecorderUserService] destroy() invoked")
        recorder.release()
    }

    override fun getUid(): Int {
        enforceAllowedCaller("getUid")
        return Process.myUid()
    }

    override fun describe(): String {
        enforceAllowedCaller("describe")
        return "CallRecShellService(uid=${Process.myUid()}, pid=${Process.myPid()}, api=${Build.VERSION.SDK_INT}, state=${recorder.state}, strategy=${recorder.lastStrategy})"
    }

    override fun startCapture(fd: ParcelFileDescriptor?, seconds: Int, sampleRate: Int) {
        enforceAllowedCaller("startCapture")
        recorder.start(
            fd = fd,
            seconds = seconds,
            sampleRate = sampleRate,
            container = CallRecorder.CONTAINER_M4A
        )
    }

    override fun stopCapture() {
        enforceAllowedCaller("stopCapture")
        recorder.stop()
    }

    override fun isCapturing(): Boolean {
        enforceAllowedCaller("isCapturing")
        return recorder.isCapturing
    }

    override fun getPeakLevel(): Int {
        enforceAllowedCaller("getPeakLevel")
        return recorder.peakLevel
    }

    override fun getBytesWritten(): Int {
        enforceAllowedCaller("getBytesWritten")
        return recorder.bytesWritten
    }

    override fun lastError(): String {
        enforceAllowedCaller("lastError")
        return recorder.error
    }

    override fun state(): String {
        enforceAllowedCaller("state")
        return recorder.state
    }

    override fun startCaptureFormat(
        fd: ParcelFileDescriptor?,
        seconds: Int,
        sampleRate: Int,
        container: String?
    ) {
        enforceAllowedCaller("startCaptureFormat")
        recorder.start(
            fd = fd,
            seconds = seconds,
            sampleRate = sampleRate,
            container = container ?: CallRecorder.CONTAINER_M4A
        )
    }
}

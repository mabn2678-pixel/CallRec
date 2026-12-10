// app/src/main/java/com/mohammed/callrec/shell/RecorderUserService.kt
package com.mohammed.callrec.shell

import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import com.mohammed.callrec.IRecorderUserService

/**
 * AIDL service implementation hosted inside the UID-2000 shell process (`ShellRecorderMain`).
 * Translates incoming Binder calls from the CallRec app into [CallRecorder] operations.
 */
class RecorderUserService(
    appContext: Context?,
    private val logSink: ((String) -> Unit)? = null
) : IRecorderUserService.Stub() {

    constructor() : this(appContext = null, logSink = null)

    constructor(appContext: Context) : this(appContext = appContext, logSink = null)

    private val recorder = CallRecorder(
        baseContext = appContext,
        logSink = logSink
    )

    override fun destroy() {
        logSink?.invoke("[RecorderUserService] destroy() invoked")
        recorder.release()
    }

    override fun getUid(): Int = Process.myUid()

    override fun describe(): String {
        return "CallRecShellService(uid=${Process.myUid()}, pid=${Process.myPid()}, api=${Build.VERSION.SDK_INT}, state=${recorder.state}, strategy=${recorder.lastStrategy})"
    }

    override fun startCapture(fd: ParcelFileDescriptor?, seconds: Int, sampleRate: Int) {
        recorder.start(
            fd = fd,
            seconds = seconds,
            sampleRate = sampleRate,
            container = CallRecorder.CONTAINER_M4A
        )
    }

    override fun stopCapture() {
        recorder.stop()
    }

    override fun isCapturing(): Boolean = recorder.isCapturing

    override fun getPeakLevel(): Int = recorder.peakLevel

    override fun getBytesWritten(): Int = recorder.bytesWritten

    override fun lastError(): String = recorder.error

    override fun state(): String = recorder.state

    override fun startCaptureFormat(
        fd: ParcelFileDescriptor?,
        seconds: Int,
        sampleRate: Int,
        container: String?
    ) {
        recorder.start(
            fd = fd,
            seconds = seconds,
            sampleRate = sampleRate,
            container = container ?: CallRecorder.CONTAINER_M4A
        )
    }
}

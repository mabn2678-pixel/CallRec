// app/src/main/java/com/mohammed/callrec/shell/CallRecorder.kt
package com.mohammed.callrec.shell

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import androidx.annotation.RequiresApi
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * Wraps a base [Context] (typically `ActivityThread.systemMain().systemContext`) to present
 * `com.android.shell` package identity and a matching UID-2000 [AttributionSource] on Android 12/13+.
 */
private class ShellContext(base: Context) : ContextWrapper(base) {

    override fun getPackageName(): String = SHELL_PACKAGE

    override fun getOpPackageName(): String = SHELL_PACKAGE

    @RequiresApi(Build.VERSION_CODES.S)
    override fun getAttributionSource(): AttributionSource {
        return AttributionSource.Builder(Os.getuid())
            .setPackageName(SHELL_PACKAGE)
            .build()
    }

    companion object {
        private const val SHELL_PACKAGE = "com.android.shell"
    }
}

/**
 * Low-level VOICE_CALL audio capture engine running inside the shell (UID 2000) process.
 *
 * Opens [AudioRecord] with [MediaRecorder.AudioSource.VOICE_CALL] using 3 ordered strategies:
 *  A) `AudioRecord.Builder().setContext(ShellContext(base))` (Android 12/13+ AttributionSource fix)
 *  B) Reflection via `AudioAttributes.Builder.setInternalCapturePreset(VOICE_CALL)` + hidden [AudioRecord] ctor
 *  C) Standard `AudioRecord.Builder`
 *
 * Encodes PCM16 Mono directly into AAC/M4A via [MediaCodec] + [MediaMuxer] onto the caller-supplied
 * [ParcelFileDescriptor], or writes raw diagnostic WAV when `container == "wav"`.
 */
class CallRecorder(
    private val baseContext: Context?,
    private val logSink: ((String) -> Unit)? = null
) {

    private val lock = Any()
    private val capturingFlag = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private val releasedFlag = AtomicBoolean(false)

    private val peakLevelAtomic = AtomicInteger(0)
    private val bytesWrittenAtomic = AtomicInteger(0)
    private val errorAtomic = AtomicReference("")
    private val stateAtomic = AtomicReference(STATE_IDLE)
    private val strategyAtomic = AtomicReference("none")

    @Volatile
    private var captureThread: Thread? = null

    @Volatile
    private var activeAudioRecord: AudioRecord? = null

    val isCapturing: Boolean
        get() = capturingFlag.get()

    val peakLevel: Int
        get() = peakLevelAtomic.get()

    val bytesWritten: Int
        get() = bytesWrittenAtomic.get()

    val error: String
        get() = errorAtomic.get()

    val state: String
        get() = stateAtomic.get()

    val lastStrategy: String
        get() = strategyAtomic.get()

    fun start(
        fd: ParcelFileDescriptor?,
        seconds: Int,
        sampleRate: Int,
        container: String = CONTAINER_M4A
    ) {
        if (releasedFlag.get()) {
            setError("CallRecorder تم تحريره مسبقاً")
            return
        }
        if (fd == null) {
            setError("ParcelFileDescriptor فارغ")
            return
        }

        val duplicatedFd = runCatching { fd.dup() }.getOrElse { err ->
            setError("فشل نسخ FileDescriptor: ${err.message ?: err.javaClass.simpleName}")
            return
        }

        val normalizedRate = if (sampleRate in SUPPORTED_SAMPLE_RATES) sampleRate else DEFAULT_SAMPLE_RATE
        val normalizedContainer = if (container.equals(CONTAINER_WAV, ignoreCase = true)) {
            CONTAINER_WAV
        } else {
            CONTAINER_M4A
        }

        synchronized(lock) {
            if (capturingFlag.get()) {
                runCatching { duplicatedFd.close() }
                setError("يوجد تسجيل نشط بالفعل")
                return
            }

            errorAtomic.set("")
            peakLevelAtomic.set(0)
            bytesWrittenAtomic.set(0)
            stopRequested.set(false)
            stateAtomic.set(STATE_STARTING)
            capturingFlag.set(true)

            val worker = Thread(
                {
                    runCaptureLoop(
                        pfd = duplicatedFd,
                        maxSeconds = seconds.coerceAtLeast(0),
                        sampleRate = normalizedRate,
                        container = normalizedContainer
                    )
                },
                "CallRec-Capture"
            ).apply {
                isDaemon = true
            }
            captureThread = worker
            worker.start()
        }
    }

    fun stop() {
        val threadToJoin: Thread?
        synchronized(lock) {
            if (!capturingFlag.get() && captureThread == null) {
                return
            }
            stopRequested.set(true)
            stateAtomic.set(STATE_STOPPING)
            runCatching { activeAudioRecord?.stop() }
            threadToJoin = captureThread
        }

        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            runCatching { threadToJoin.join(STOP_JOIN_TIMEOUT_MS) }
        }
    }

    fun release() {
        stop()
        synchronized(lock) {
            releasedFlag.set(true)
            runCatching { activeAudioRecord?.release() }
            activeAudioRecord = null
            stateAtomic.set(STATE_RELEASED)
        }
    }

    private fun runCaptureLoop(
        pfd: ParcelFileDescriptor,
        maxSeconds: Int,
        sampleRate: Int,
        container: String
    ) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }

        var audioRecord: AudioRecord? = null
        try {
            val minBufBytes = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBufBytes <= 0) {
                throw IllegalStateException("AudioRecord.getMinBufferSize returned $minBufBytes for $sampleRate Hz")
            }
            val bufferSizeBytes = maxOf(minBufBytes * 4, sampleRate * 2 / 4) // >= ~250ms buffer

            val (openedRecord, usedStrategy) = openVoiceCallAudioRecord(sampleRate, bufferSizeBytes)
            audioRecord = openedRecord
            activeAudioRecord = openedRecord
            strategyAtomic.set(usedStrategy)
            log("AudioRecord opened via strategy=$usedStrategy rate=$sampleRate buf=$bufferSizeBytes container=$container")

            openedRecord.startRecording()
            if (openedRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("AudioRecord failed to enter RECORDSTATE_RECORDING")
            }

            stateAtomic.set(STATE_CAPTURING)
            val maxBytesToRead: Long = if (maxSeconds > 0) {
                maxSeconds.toLong() * sampleRate.toLong() * BYTES_PER_SAMPLE
            } else {
                Long.MAX_VALUE
            }

            if (container == CONTAINER_WAV) {
                recordToWav(openedRecord, pfd, sampleRate, maxBytesToRead)
            } else {
                recordToM4aAac(openedRecord, pfd, sampleRate, maxBytesToRead)
            }

            if (stateAtomic.get() != STATE_ERROR) {
                stateAtomic.set(STATE_IDLE)
            }
        } catch (t: Throwable) {
            setError("${t.javaClass.simpleName}: ${t.message ?: "capture failed"}")
            log("Capture failed: ${errorAtomic.get()}")
        } finally {
            runCatching { audioRecord?.stop() }
            runCatching { audioRecord?.release() }
            activeAudioRecord = null
            runCatching { pfd.close() }
            capturingFlag.set(false)
            synchronized(lock) {
                if (captureThread === Thread.currentThread()) {
                    captureThread = null
                }
            }
            log("Capture finished state=${stateAtomic.get()} bytes=${bytesWrittenAtomic.get()}")
        }
    }

    private fun openVoiceCallAudioRecord(
        sampleRate: Int,
        bufferSizeBytes: Int
    ): Pair<AudioRecord, String> {
        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()

        val errors = mutableListOf<String>()

        // الاستراتيجية أ: AudioRecord.Builder().setContext(ShellContext(base)) على Android 12/13+
        val ctx = baseContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ctx != null) {
            val attemptA = runCatching {
                buildWithShellContext(ctx, audioFormat, bufferSizeBytes)
            }
            attemptA.getOrNull()?.let { record ->
                if (record.state == AudioRecord.STATE_INITIALIZED) {
                    return record to "A:ShellContextBuilder"
                }
                record.release()
                errors.add("A:STATE_UNINITIALIZED")
            } ?: errors.add("A:${attemptA.exceptionOrNull()?.javaClass?.simpleName}:${attemptA.exceptionOrNull()?.message}")
        } else {
            errors.add("A:skipped(api=${Build.VERSION.SDK_INT},ctx=${baseContext != null})")
        }

        // الاستراتيجية ب: Reflection عبر AudioAttributes.Builder.setInternalCapturePreset(VOICE_CALL) + منشئ AudioRecord المخفي
        val attemptB = runCatching {
            buildWithInternalCapturePresetReflection(audioFormat, bufferSizeBytes)
        }
        attemptB.getOrNull()?.let { record ->
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                return record to "B:InternalCapturePresetReflection"
            }
            record.release()
            errors.add("B:STATE_UNINITIALIZED")
        } ?: errors.add("B:${attemptB.exceptionOrNull()?.javaClass?.simpleName}:${attemptB.exceptionOrNull()?.message}")

        // الاستراتيجية ج: AudioRecord.Builder العادي
        val attemptC = runCatching {
            buildWithStandardBuilder(audioFormat, bufferSizeBytes)
        }
        attemptC.getOrNull()?.let { record ->
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                return record to "C:StandardBuilder"
            }
            record.release()
            errors.add("C:STATE_UNINITIALIZED")
        } ?: errors.add("C:${attemptC.exceptionOrNull()?.javaClass?.simpleName}:${attemptC.exceptionOrNull()?.message}")

        throw IllegalStateException("فشل فتح AudioRecord (VOICE_CALL) بكل الاستراتيجيات: ${errors.joinToString(" | ")}")
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(Build.VERSION_CODES.S)
    private fun buildWithShellContext(
        base: Context,
        audioFormat: AudioFormat,
        bufferSizeBytes: Int
    ): AudioRecord {
        return AudioRecord.Builder()
            .setContext(ShellContext(base))
            .setAudioSource(MediaRecorder.AudioSource.VOICE_CALL)
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(bufferSizeBytes)
            .build()
    }

    @SuppressLint("DiscouragedPrivateApi", "PrivateApi")
    private fun buildWithInternalCapturePresetReflection(
        audioFormat: AudioFormat,
        bufferSizeBytes: Int
    ): AudioRecord {
        val attrBuilder = AudioAttributes.Builder()
        val setInternalPreset = AudioAttributes.Builder::class.java.getMethod(
            "setInternalCapturePreset",
            Int::class.javaPrimitiveType
        )
        setInternalPreset.invoke(attrBuilder, MediaRecorder.AudioSource.VOICE_CALL)
        val attributes = attrBuilder.build()

        val hiddenCtor = AudioRecord::class.java.getConstructor(
            AudioAttributes::class.java,
            AudioFormat::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        return hiddenCtor.newInstance(
            attributes,
            audioFormat,
            bufferSizeBytes,
            AudioManager.AUDIO_SESSION_ID_GENERATE
        )
    }

    @SuppressLint("MissingPermission")
    private fun buildWithStandardBuilder(
        audioFormat: AudioFormat,
        bufferSizeBytes: Int
    ): AudioRecord {
        return AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_CALL)
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(bufferSizeBytes)
            .build()
    }

    private fun recordToM4aAac(
        audioRecord: AudioRecord,
        pfd: ParcelFileDescriptor,
        sampleRate: Int,
        maxPcmBytes: Long
    ) {
        val bitRate = when (sampleRate) {
            8000 -> 32_000
            44100 -> 96_000
            else -> 64_000
        }

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, PCM_CHUNK_BYTES * 2)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val pcmBuffer = ByteArray(PCM_CHUNK_BYTES)
            val bufferInfo = MediaCodec.BufferInfo()

            var totalPcmBytesRead = 0L
            var totalSamplesFed = 0L
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuf = codec.getInputBuffer(inputIndex)
                        val shouldStop = stopRequested.get() || totalPcmBytesRead >= maxPcmBytes

                        if (shouldStop || inputBuf == null) {
                            val ptsUs = (totalSamplesFed * 1_000_000L) / sampleRate
                            codec.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                ptsUs,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val remaining = (maxPcmBytes - totalPcmBytesRead).coerceAtMost(
                                minOf(pcmBuffer.size, inputBuf.capacity()).toLong()
                            ).toInt()
                            val bytesRead = audioRecord.read(pcmBuffer, 0, remaining)
                            if (bytesRead > 0) {
                                updatePeakLevel(pcmBuffer, bytesRead)
                                inputBuf.clear()
                                inputBuf.put(pcmBuffer, 0, bytesRead)
                                val ptsUs = (totalSamplesFed * 1_000_000L) / sampleRate
                                codec.queueInputBuffer(inputIndex, 0, bytesRead, ptsUs, 0)
                                totalPcmBytesRead += bytesRead
                                totalSamplesFed += bytesRead / BYTES_PER_SAMPLE
                            } else if (bytesRead < 0) {
                                val ptsUs = (totalSamplesFed * 1_000_000L) / sampleRate
                                codec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    0,
                                    ptsUs,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            }
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                when {
                    outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outputIndex >= 0 -> {
                        val encodedData = codec.getOutputBuffer(outputIndex)
                        val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (!isConfig && encodedData != null && bufferInfo.size > 0 && muxerStarted) {
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                            bytesWrittenAtomic.addAndGet(bufferInfo.size)
                        }
                        codec.releaseOutputBuffer(outputIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    private fun recordToWav(
        audioRecord: AudioRecord,
        pfd: ParcelFileDescriptor,
        sampleRate: Int,
        maxPcmBytes: Long
    ) {
        FileOutputStream(pfd.fileDescriptor).use { fos ->
            val channel = fos.channel
            // اكتب ترويسة WAV مبدئية (44 بايت) وسيتم تحديث الأحجام بدقة عند الإيقاف
            fos.write(buildWavHeader(sampleRate = sampleRate, pcmDataSize = 0L))
            bytesWrittenAtomic.set(WAV_HEADER_SIZE)

            val pcmBuffer = ByteArray(PCM_CHUNK_BYTES)
            var totalPcmBytes = 0L

            while (!stopRequested.get() && totalPcmBytes < maxPcmBytes) {
                val toRead = (maxPcmBytes - totalPcmBytes)
                    .coerceAtMost(pcmBuffer.size.toLong())
                    .toInt()
                val bytesRead = audioRecord.read(pcmBuffer, 0, toRead)
                if (bytesRead > 0) {
                    updatePeakLevel(pcmBuffer, bytesRead)
                    fos.write(pcmBuffer, 0, bytesRead)
                    totalPcmBytes += bytesRead
                    bytesWrittenAtomic.addAndGet(bytesRead)
                } else if (bytesRead < 0) {
                    break
                }
            }
            fos.flush()

            // تحديث ترويسة RIFF/WAVE بالحجم الفعلي للبيانات الصوتية
            runCatching {
                val finalHeader = ByteBuffer.wrap(
                    buildWavHeader(sampleRate = sampleRate, pcmDataSize = totalPcmBytes)
                )
                channel.write(finalHeader, 0L)
            }
        }
    }

    private fun buildWavHeader(sampleRate: Int, pcmDataSize: Long): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val dataSizeInt = pcmDataSize.coerceAtMost(Int.MAX_VALUE.toLong() - 36L).toInt()
        val riffChunkSize = 36 + dataSizeInt

        return ByteBuffer.allocate(WAV_HEADER_SIZE)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray(Charsets.US_ASCII))
            .putInt(riffChunkSize)
            .put("WAVE".toByteArray(Charsets.US_ASCII))
            .put("fmt ".toByteArray(Charsets.US_ASCII))
            .putInt(16) // PCM subchunk size
            .putShort(1) // AudioFormat = 1 (PCM)
            .putShort(channels.toShort())
            .putInt(sampleRate)
            .putInt(byteRate)
            .putShort(blockAlign)
            .putShort(bitsPerSample.toShort())
            .put("data".toByteArray(Charsets.US_ASCII))
            .putInt(dataSizeInt)
            .array()
    }

    private fun updatePeakLevel(pcmBytes: ByteArray, length: Int) {
        var maxSample = 0
        var i = 0
        while (i + 1 < length) {
            val low = pcmBytes[i].toInt() and 0xFF
            val high = pcmBytes[i + 1].toInt()
            val sample = (high shl 8) or low
            val magnitude = abs(sample)
            if (magnitude > maxSample) {
                maxSample = magnitude
            }
            i += 2
        }
        peakLevelAtomic.set(maxSample)
    }

    private fun setError(message: String) {
        errorAtomic.set(message)
        stateAtomic.set(STATE_ERROR)
    }

    private fun log(message: String) {
        logSink?.invoke("[CallRecorder] $message")
    }

    companion object {
        const val CONTAINER_M4A: String = "m4a"
        const val CONTAINER_WAV: String = "wav"

        const val STATE_IDLE: String = "IDLE"
        const val STATE_STARTING: String = "STARTING"
        const val STATE_CAPTURING: String = "CAPTURING"
        const val STATE_STOPPING: String = "STOPPING"
        const val STATE_ERROR: String = "ERROR"
        const val STATE_RELEASED: String = "RELEASED"

        private const val DEFAULT_SAMPLE_RATE: Int = 16000
        private val SUPPORTED_SAMPLE_RATES = setOf(8000, 16000, 44100)
        private const val BYTES_PER_SAMPLE: Long = 2L
        private const val PCM_CHUNK_BYTES: Int = 4096
        private const val CODEC_TIMEOUT_US: Long = 10_000L
        private const val STOP_JOIN_TIMEOUT_MS: Long = 4_000L
        private const val WAV_HEADER_SIZE: Int = 44
    }
}

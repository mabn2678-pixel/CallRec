// app/src/main/java/com/mohammed/callrec/media/M4aTrimmer.kt
package com.mohammed.callrec.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.mohammed.callrec.log.AppLogger
import java.io.File
import java.nio.ByteBuffer

/**
 * Zero re-encoding M4A trimmer using [MediaExtractor] and [MediaMuxer].
 *
 * Trims leading ringtone audio from outgoing calls by seeking to the next sync sample after
 * [startMs], rebasing sample presentation timestamps to start at 0, writing to `<source>.trim`,
 * and atomically replacing the source file only on complete success.
 */
object M4aTrimmer {

    private const val TAG = "M4aTrimmer"
    private const val MIN_BUFFER_BYTES = 256 * 1024

    /**
     * Reads the audio track duration in milliseconds from an M4A container using [MediaExtractor].
     * Returns `-1L` if the file cannot be opened, contains no audio track, or has invalid duration.
     */
    fun readDurationMs(file: File): Long {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return -1L

        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val audioTrackIndex = findAudioTrackIndex(extractor)
            if (audioTrackIndex < 0) return -1L

            val format = extractor.getTrackFormat(audioTrackIndex)
            if (format.containsKey(MediaFormat.KEY_DURATION)) {
                val durationUs = format.getLong(MediaFormat.KEY_DURATION)
                if (durationUs > 0L) return durationUs / 1_000L
            }

            // خطة احتياطية: حساب المدة من آخر عينة إذا لم تتوفر KEY_DURATION في الترويسة
            extractor.selectTrack(audioTrackIndex)
            var firstPtsUs = -1L
            var lastPtsUs = -1L
            while (true) {
                val sampleTime = extractor.sampleTime
                if (sampleTime < 0L) break
                if (firstPtsUs < 0L) firstPtsUs = sampleTime
                lastPtsUs = sampleTime
                if (!extractor.advance()) break
            }
            if (firstPtsUs >= 0L && lastPtsUs > firstPtsUs) {
                (lastPtsUs - firstPtsUs) / 1_000L
            } else {
                -1L
            }
        } catch (error: Exception) {
            AppLogger.w(TAG, "تعذر قراءة مدة الملف ${file.name}: ${error.javaClass.simpleName}: ${error.message}")
            -1L
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Trims the first [startMs] milliseconds from [source] without re-encoding.
     *
     * @return `true` if trimming succeeded and [source] was safely replaced, `false` otherwise
     * (in which case any temporary `.trim` file is deleted and [source] remains untouched).
     */
    fun trimStart(source: File, startMs: Long): Boolean {
        if (!source.exists() || !source.isFile || source.length() <= 0L || startMs <= 0L) {
            AppLogger.w(TAG, "تجاهل قص الملف ${source.name}: معطيات غير صالحة (startMs=$startMs)")
            return false
        }

        val parentDir = source.parentFile ?: return false
        val tempFile = File(parentDir, "${source.name}.trim")
        if (tempFile.exists()) {
            runCatching { tempFile.delete() }
        }

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            extractor.setDataSource(source.absolutePath)
            val audioTrackIndex = findAudioTrackIndex(extractor)
            if (audioTrackIndex < 0) {
                AppLogger.w(TAG, "فشل القص: لا يوجد مسار صوتي في ${source.name}")
                return false
            }

            val trackFormat = extractor.getTrackFormat(audioTrackIndex)
            val startUs = startMs * 1_000L

            if (trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
                val totalDurationUs = trackFormat.getLong(MediaFormat.KEY_DURATION)
                if (totalDurationUs <= startUs) {
                    AppLogger.w(
                        TAG,
                        "تجاهل قص ${source.name}: مدة الملف (${totalDurationUs / 1000L}ms) أقل من أو تساوي مدة القص (${startMs}ms)"
                    )
                    return false
                }
            }

            extractor.selectTrack(audioTrackIndex)

            val maxInputSize = if (trackFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                runCatching { trackFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0)
            } else {
                0
            }
            val bufferSize = maxOf(maxInputSize, MIN_BUFFER_BYTES)
            val buffer = ByteBuffer.allocate(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()

            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxerTrackIndex = muxer.addTrack(trackFormat)
            muxer.start()
            muxerStarted = true

            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_NEXT_SYNC)

            var firstTimestampUs = -1L
            var lastWrittenPtsUs = -1L
            var samplesWritten = 0

            while (true) {
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0L) break

                if (firstTimestampUs < 0L) {
                    firstTimestampUs = sampleTimeUs
                }

                var adjustedPtsUs = (sampleTimeUs - firstTimestampUs).coerceAtLeast(0L)
                if (lastWrittenPtsUs >= 0L && adjustedPtsUs <= lastWrittenPtsUs) {
                    adjustedPtsUs = lastWrittenPtsUs + 1L
                }

                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = adjustedPtsUs
                bufferInfo.flags = mapExtractorFlagsToCodecFlags(extractor.sampleFlags)

                muxer.writeSampleData(muxerTrackIndex, buffer, bufferInfo)
                lastWrittenPtsUs = adjustedPtsUs
                samplesWritten++

                if (!extractor.advance()) break
            }

            muxer.stop()
            muxerStarted = false
            muxer.release()
            muxer = null

            extractor.release()

            if (samplesWritten <= 0 || !tempFile.exists() || tempFile.length() <= 0L) {
                AppLogger.w(TAG, "فشل قص ${source.name}: لم تُكتب عينات صالحة بعد نقطة القص (${startMs}ms)")
                runCatching { tempFile.delete() }
                return false
            }

            if (!replaceFileSafely(source, tempFile)) {
                AppLogger.e(TAG, "فشل استبدال الملف الأصلي ${source.name} بعد القص — تم الحفاظ على الأصلي")
                runCatching { tempFile.delete() }
                return false
            }

            AppLogger.i(
                TAG,
                "تم قص بداية ${source.name} بنجاح بدون إعادة ترميز (القص=${startMs}ms، العينات=$samplesWritten، الحجم الجديد=${source.length()} B)"
            )
            return true
        } catch (error: Exception) {
            AppLogger.e(TAG, "فشل قص الملف ${source.name} عند ${startMs}ms — الإبقاء على الملف الأصلي سليماً", error)
            runCatching { tempFile.delete() }
            return false
        } finally {
            if (muxer != null) {
                if (muxerStarted) {
                    runCatching { muxer.stop() }
                }
                runCatching { muxer.release() }
            }
            runCatching { extractor.release() }
        }
    }

    private fun findAudioTrackIndex(extractor: MediaExtractor): Int {
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("audio/", ignoreCase = true)) {
                return index
            }
        }
        return -1
    }

    private fun mapExtractorFlagsToCodecFlags(sampleFlags: Int): Int {
        var codecFlags = 0
        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
            codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
        }
        return codecFlags
    }

    /**
     * Replaces [target] with [replacement] while guaranteeing [target] is preserved if replacement fails.
     */
    internal fun replaceFileSafely(target: File, replacement: File): Boolean {
        if (!replacement.exists() || replacement.length() <= 0L) return false

        // على أنظمة ملفات POSIX/Android، إعادة التسمية داخل نفس المجلد ذرية وتستبدل الهدف مباشرة
        if (replacement.renameTo(target)) {
            return true
        }

        // مسار احتياطي آمن عبر نسخة احتياطية مؤقتة
        val backup = File(target.parentFile, "${target.name}.bak")
        if (backup.exists()) {
            runCatching { backup.delete() }
        }
        if (!target.renameTo(backup)) {
            return false
        }
        return if (replacement.renameTo(target)) {
            runCatching { backup.delete() }
            true
        } else {
            // استعادة الملف الأصلي في حال فشل الاستبدال
            backup.renameTo(target)
            false
        }
    }
}

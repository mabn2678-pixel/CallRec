// app/src/main/java/com/mohammed/callrec/data/RecordingRepository.kt
package com.mohammed.callrec.data

import android.content.Context
import com.mohammed.callrec.log.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Local-only repository managing encrypted call recordings in Room and synchronizing file deletion
 * on disk. Starred recordings are always protected from retention-based auto-purging.
 */
class RecordingRepository(
    private val dao: RecordingDao
) {

    fun observeAll(): Flow<List<RecordingEntity>> = dao.observeAll()

    fun observeLatest(limit: Int): Flow<List<RecordingEntity>> = dao.observeLatest(limit)

    fun totalSizeBytes(): Flow<Long?> = dao.totalSizeBytes()

    suspend fun insert(recording: RecordingEntity): Long = withContext(Dispatchers.IO) {
        dao.insert(recording)
    }

    suspend fun getById(id: Long): RecordingEntity? = withContext(Dispatchers.IO) {
        dao.getById(id)
    }

    suspend fun existsByFilePath(filePath: String): Boolean = withContext(Dispatchers.IO) {
        dao.getByFilePath(filePath) != null
    }

    suspend fun toggleStar(id: Long) = withContext(Dispatchers.IO) {
        dao.toggleStar(id)
    }

    suspend fun updateNotes(id: Long, notes: String) = withContext(Dispatchers.IO) {
        dao.updateNotes(id, notes)
    }

    /**
     * Deletes the specified recordings from Room and removes their encrypted `.enc` files from disk.
     *
     * @return Number of database records deleted.
     */
    suspend fun deleteByIds(ids: List<Long>): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0

        val records = dao.getByIds(ids)
        records.forEach { entity ->
            deleteEncryptedFile(entity.filePath)
        }
        dao.deleteByIds(ids)
        AppLogger.i(TAG, "تم حذف ${records.size} تسجيل(ات) من قاعدة البيانات والقرص المحلي")
        records.size
    }

    /**
     * Removes unstarred recordings older than [days] days from both Room and disk.
     * When [days] <= 0 (auto-retention disabled), no recordings are deleted.
     * Starred recordings (`starred == true`) are strictly protected and never purged.
     */
    suspend fun purgeOlderThan(
        context: Context,
        days: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Int = withContext(Dispatchers.IO) {
        if (days <= 0) return@withContext 0

        val cutoffMs = nowMs - TimeUnit.DAYS.toMillis(days.toLong())
        val expired = dao.getOlderThan(cutoffMs).filter { !it.starred }
        if (expired.isEmpty()) return@withContext 0

        val expiredIds = expired.map { it.id }
        expired.forEach { entity ->
            deleteEncryptedFile(entity.filePath)
        }
        dao.deleteByIds(expiredIds)

        AppLogger.i(
            TAG,
            "تنظيف تلقائي (أقدم من $days يوم): تم حذف ${expired.size} تسجيل غير مميز بنجمة (حزمة=${context.packageName})"
        )
        expired.size
    }

    private fun deleteEncryptedFile(filePath: String) {
        if (filePath.isBlank()) return
        runCatching {
            val file = File(filePath)
            if (file.exists() && !file.delete()) {
                AppLogger.w(TAG, "تعذر حذف الملف المشفر من القرص: ${file.name}")
            }
        }.onFailure { error ->
            AppLogger.e(TAG, "خطأ أثناء حذف الملف من القرص: $filePath", error)
        }
    }

    companion object {
        private const val TAG = "RecordingRepository"

        @Volatile
        private var instance: RecordingRepository? = null

        fun getInstance(context: Context): RecordingRepository {
            return instance ?: synchronized(this) {
                instance ?: RecordingRepository(
                    CallRecDatabase.getInstance(context.applicationContext).recordingDao()
                ).also { repo ->
                    instance = repo
                }
            }
        }
    }
}

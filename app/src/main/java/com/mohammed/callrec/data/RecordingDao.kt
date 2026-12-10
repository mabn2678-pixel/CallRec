// app/src/main/java/com/mohammed/callrec/data/RecordingDao.kt
package com.mohammed.callrec.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RecordingDao {

    @Query("SELECT * FROM recordings ORDER BY startedAtMs DESC, id DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings ORDER BY startedAtMs DESC, id DESC LIMIT :limit")
    fun observeLatest(limit: Int): Flow<List<RecordingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(recording: RecordingEntity): Long

    @Query("SELECT * FROM recordings WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): RecordingEntity?

    @Query("SELECT * FROM recordings WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<RecordingEntity>

    @Query("SELECT * FROM recordings WHERE filePath = :filePath LIMIT 1")
    suspend fun getByFilePath(filePath: String): RecordingEntity?

    @Query("DELETE FROM recordings WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("UPDATE recordings SET starred = CASE WHEN starred = 1 THEN 0 ELSE 1 END WHERE id = :id")
    suspend fun toggleStar(id: Long)

    @Query("UPDATE recordings SET notes = :notes WHERE id = :id")
    suspend fun updateNotes(id: Long, notes: String)

    @Query("SELECT * FROM recordings WHERE startedAtMs < :cutoffMs AND starred = 0 ORDER BY startedAtMs ASC")
    suspend fun getOlderThan(cutoffMs: Long): List<RecordingEntity>

    @Query("SELECT SUM(sizeBytes) FROM recordings")
    fun totalSizeBytes(): Flow<Long?>
}

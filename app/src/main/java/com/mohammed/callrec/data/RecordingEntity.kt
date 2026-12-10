// app/src/main/java/com/mohammed/callrec/data/RecordingEntity.kt
package com.mohammed.callrec.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val filePath: String,
    val phoneNumber: String?,
    val contactName: String?,
    val direction: String,
    val startedAtMs: Long,
    val durationSec: Int,
    val sizeBytes: Long,
    val starred: Boolean = false,
    val notes: String = ""
)

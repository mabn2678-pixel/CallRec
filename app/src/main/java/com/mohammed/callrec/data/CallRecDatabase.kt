// app/src/main/java/com/mohammed/callrec/data/CallRecDatabase.kt
package com.mohammed.callrec.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [RecordingEntity::class],
    version = 1,
    exportSchema = false
)
abstract class CallRecDatabase : RoomDatabase() {

    abstract fun recordingDao(): RecordingDao

    companion object {
        private const val DATABASE_NAME = "callrec.db"

        @Volatile
        private var instance: CallRecDatabase? = null

        fun getInstance(context: Context): CallRecDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CallRecDatabase::class.java,
                    DATABASE_NAME
                ).build().also { db ->
                    instance = db
                }
            }
        }
    }
}

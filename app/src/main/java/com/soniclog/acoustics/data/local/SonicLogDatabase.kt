package com.soniclog.acoustics.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        TelemetrySessionEntity::class,
        TelemetryRecordEntity::class,
        RoomMeasurementEntity::class,
        CalProfileEntity::class,
        TinnitusMatchEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class SonicLogDatabase : RoomDatabase() {
    abstract fun telemetrySessionDao(): TelemetrySessionDao
    abstract fun telemetryRecordDao(): TelemetryRecordDao
    abstract fun roomMeasurementDao(): RoomMeasurementDao
    abstract fun calProfileDao(): CalProfileDao
    abstract fun tinnitusMatchDao(): TinnitusMatchDao

    companion object {
        private const val DB_NAME = "soniclog_offline_v1.db"

        fun create(context: Context): SonicLogDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                SonicLogDatabase::class.java,
                DB_NAME
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}

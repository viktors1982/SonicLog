package com.soniclog.acoustics.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TelemetrySessionDao {
    @Query("SELECT * FROM telemetry_sessions ORDER BY startedAtMs DESC")
    fun observeAllDesc(): Flow<List<TelemetrySessionEntity>>

    @Query("SELECT * FROM telemetry_sessions ORDER BY startedAtMs DESC LIMIT 1")
    suspend fun getLatest(): TelemetrySessionEntity?

    @Query("SELECT * FROM telemetry_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getById(sessionId: Long): TelemetrySessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: TelemetrySessionEntity): Long

    @Update
    suspend fun update(session: TelemetrySessionEntity)

    @Query("DELETE FROM telemetry_sessions WHERE id = :sessionId")
    suspend fun deleteById(sessionId: Long)

    @Query("DELETE FROM telemetry_sessions")
    suspend fun deleteAll()
}

@Dao
interface TelemetryRecordDao {
    @Query("SELECT * FROM telemetry_records WHERE sessionId = :sessionId ORDER BY sequenceIndex ASC")
    suspend fun getBySessionAsc(sessionId: Long): List<TelemetryRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(records: List<TelemetryRecordEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: TelemetryRecordEntity): Long

    @Query("DELETE FROM telemetry_records")
    suspend fun deleteAll()
}

@Dao
interface RoomMeasurementDao {
    @Query("SELECT * FROM room_measurements ORDER BY timestampMs DESC")
    fun observeAllDesc(): Flow<List<RoomMeasurementEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(measurement: RoomMeasurementEntity): Long

    @Query("DELETE FROM room_measurements WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM room_measurements")
    suspend fun deleteAll()
}

@Dao
interface CalProfileDao {
    @Query("SELECT * FROM cal_profiles ORDER BY createdAtMs DESC")
    fun observeAllDesc(): Flow<List<CalProfileEntity>>

    @Query("SELECT * FROM cal_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): CalProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(profile: CalProfileEntity): Long

    @Query("DELETE FROM cal_profiles WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM cal_profiles")
    suspend fun deleteAll()
}

@Dao
interface TinnitusMatchDao {
    @Query("SELECT * FROM tinnitus_matches ORDER BY timestampMs DESC")
    fun observeAllDesc(): Flow<List<TinnitusMatchEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(match: TinnitusMatchEntity): Long

    @Query("DELETE FROM tinnitus_matches WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM tinnitus_matches")
    suspend fun deleteAll()
}

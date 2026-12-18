package com.soniclog.acoustics.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.soniclog.acoustics.data.model.CalibrationTier
import com.soniclog.acoustics.data.model.DosimeterStandard
import com.soniclog.acoustics.data.model.EarSide
import com.soniclog.acoustics.data.model.SessionKind

@Entity(tableName = "telemetry_sessions")
data class TelemetrySessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val kind: SessionKind,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val standard: DosimeterStandard,
    val calibrationTier: CalibrationTier,
    val calibrationOffsetDb: Double,
    val calProfileName: String?,
    val laeqDb: Double,
    val lcPeakDb: Double,
    val lMaxDb: Double,
    val lMinDb: Double,
    val l10Db: Double,
    val l50Db: Double,
    val l90Db: Double,
    val twa8hDb: Double,
    val dosePct: Double,
    val snoreEventsCount: Int,
    val snoreIndexPerHr: Double,
    val quietRatioPct: Double,
    val sampleCount: Int,
    val rootHashHex: String,
    val chainValid: Boolean,
    val notes: String = ""
)

@Entity(
    tableName = "telemetry_records",
    foreignKeys = [
        ForeignKey(
            entity = TelemetrySessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["sessionId", "sequenceIndex"])]
)
data class TelemetryRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: Long,
    val sequenceIndex: Int,
    val timestampMs: Long,
    val laeqDb: Double,
    val lceqDb: Double,
    val lzeqDb: Double,
    val lcPeakDb: Double,
    val snoreFlag: Boolean,
    val bandLevelsCsv: String,
    val prevHashHex: String,
    val recordHashHex: String
)

@Entity(tableName = "room_measurements")
data class RoomMeasurementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long,
    val roomName: String,
    val lengthM: Double,
    val widthM: Double,
    val heightM: Double,
    val edtSec: Double,
    val t20Sec: Double,
    val t30Sec: Double,
    val snrDb: Double,
    val sabineRt60Sec: Double,
    val eyringRt60Sec: Double,
    val edcPointsCsv: String,
    val notes: String = ""
)

@Entity(tableName = "cal_profiles")
data class CalProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val sourceFileName: String,
    val createdAtMs: Long,
    val sensitivityOffsetDb: Double,
    val pointCount: Int,
    val minFreqHz: Double,
    val maxFreqHz: Double,
    val pointsCsv: String
)

@Entity(tableName = "tinnitus_matches")
data class TinnitusMatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampMs: Long,
    val frequencyHz: Double,
    val relativeLevelDbfs: Double,
    val earSide: EarSide,
    val notes: String = ""
)

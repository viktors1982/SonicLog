package com.soniclog.acoustics.data.local

import androidx.room.TypeConverter
import com.soniclog.acoustics.data.model.CalibrationTier
import com.soniclog.acoustics.data.model.DosimeterStandard
import com.soniclog.acoustics.data.model.EarSide
import com.soniclog.acoustics.data.model.SessionKind

class Converters {
    @TypeConverter
    fun fromSessionKind(value: SessionKind): String = value.name

    @TypeConverter
    fun toSessionKind(value: String): SessionKind =
        SessionKind.entries.firstOrNull { it.name == value } ?: SessionKind.DOSIMETER_EVIDENCE

    @TypeConverter
    fun fromDosimeterStandard(value: DosimeterStandard): String = value.name

    @TypeConverter
    fun toDosimeterStandard(value: String): DosimeterStandard =
        DosimeterStandard.entries.firstOrNull { it.name == value } ?: DosimeterStandard.EU_NIOSH

    @TypeConverter
    fun fromCalibrationTier(value: CalibrationTier): String = value.name

    @TypeConverter
    fun toCalibrationTier(value: String): CalibrationTier =
        CalibrationTier.entries.firstOrNull { it.name == value } ?: CalibrationTier.UNCALIBRATED_FALLBACK

    @TypeConverter
    fun fromEarSide(value: EarSide): String = value.name

    @TypeConverter
    fun toEarSide(value: String): EarSide =
        EarSide.entries.firstOrNull { it.name == value } ?: EarSide.BOTH
}

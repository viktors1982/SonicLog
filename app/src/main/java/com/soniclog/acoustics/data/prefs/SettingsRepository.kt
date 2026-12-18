package com.soniclog.acoustics.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.soniclog.acoustics.data.model.AppThemeMode
import com.soniclog.acoustics.data.model.DosimeterStandard
import com.soniclog.acoustics.data.model.FftSize
import com.soniclog.acoustics.data.model.FrequencyWeighting
import com.soniclog.acoustics.data.model.TimeWeighting
import com.soniclog.acoustics.data.model.WindowFunction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.sonicDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "soniclog_settings"
)

data class SonicLogSettings(
    val themeMode: AppThemeMode = AppThemeMode.OLED_BLACK,
    val frequencyWeighting: FrequencyWeighting = FrequencyWeighting.A,
    val timeWeighting: TimeWeighting = TimeWeighting.FAST,
    val dosimeterStandard: DosimeterStandard = DosimeterStandard.EU_NIOSH,
    val calibrationOffsetDb: Double = 0.0,
    val activeCalProfileId: Long = 0L,
    val activeCalProfileName: String = "",
    val fftSize: FftSize = FftSize.SIZE_4096,
    val windowFunction: WindowFunction = WindowFunction.HANN,
    val rpmBladeCount: Int = 7,
    val snoreThresholdDb: Double = 42.0,
    val evidenceIntervalSec: Int = 2,
    val preferUnprocessedAudio: Boolean = true
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val FREQ_WEIGHTING = stringPreferencesKey("freq_weighting")
        val TIME_WEIGHTING = stringPreferencesKey("time_weighting")
        val DOSIMETER_STANDARD = stringPreferencesKey("dosimeter_standard")
        val CAL_OFFSET_DB = doublePreferencesKey("cal_offset_db")
        val ACTIVE_CAL_ID = longPreferencesKey("active_cal_id")
        val ACTIVE_CAL_NAME = stringPreferencesKey("active_cal_name")
        val FFT_SIZE = stringPreferencesKey("fft_size")
        val WINDOW_FUNCTION = stringPreferencesKey("window_function")
        val RPM_BLADE_COUNT = intPreferencesKey("rpm_blade_count")
        val SNORE_THRESHOLD_DB = doublePreferencesKey("snore_threshold_db")
        val EVIDENCE_INTERVAL_SEC = intPreferencesKey("evidence_interval_sec")
        val PREFER_UNPROCESSED = booleanPreferencesKey("prefer_unprocessed")
    }

    val settingsFlow: Flow<SonicLogSettings> = context.sonicDataStore.data.map { p ->
        SonicLogSettings(
            themeMode = AppThemeMode.entries.firstOrNull { it.name == p[Keys.THEME_MODE] }
                ?: AppThemeMode.OLED_BLACK,
            frequencyWeighting = FrequencyWeighting.entries.firstOrNull { it.name == p[Keys.FREQ_WEIGHTING] }
                ?: FrequencyWeighting.A,
            timeWeighting = TimeWeighting.entries.firstOrNull { it.name == p[Keys.TIME_WEIGHTING] }
                ?: TimeWeighting.FAST,
            dosimeterStandard = DosimeterStandard.entries.firstOrNull { it.name == p[Keys.DOSIMETER_STANDARD] }
                ?: DosimeterStandard.EU_NIOSH,
            calibrationOffsetDb = (p[Keys.CAL_OFFSET_DB] ?: 0.0).coerceIn(-20.0, 20.0),
            activeCalProfileId = p[Keys.ACTIVE_CAL_ID] ?: 0L,
            activeCalProfileName = p[Keys.ACTIVE_CAL_NAME] ?: "",
            fftSize = FftSize.entries.firstOrNull { it.name == p[Keys.FFT_SIZE] }
                ?: FftSize.SIZE_4096,
            windowFunction = WindowFunction.entries.firstOrNull { it.name == p[Keys.WINDOW_FUNCTION] }
                ?: WindowFunction.HANN,
            rpmBladeCount = (p[Keys.RPM_BLADE_COUNT] ?: 7).coerceIn(1, 24),
            snoreThresholdDb = (p[Keys.SNORE_THRESHOLD_DB] ?: 42.0).coerceIn(30.0, 75.0),
            evidenceIntervalSec = (p[Keys.EVIDENCE_INTERVAL_SEC] ?: 2).coerceIn(1, 60),
            preferUnprocessedAudio = p[Keys.PREFER_UNPROCESSED] ?: true
        )
    }

    suspend fun getSnapshot(): SonicLogSettings = settingsFlow.first()

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.sonicDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setFrequencyWeighting(weighting: FrequencyWeighting) {
        context.sonicDataStore.edit { it[Keys.FREQ_WEIGHTING] = weighting.name }
    }

    suspend fun setTimeWeighting(weighting: TimeWeighting) {
        context.sonicDataStore.edit { it[Keys.TIME_WEIGHTING] = weighting.name }
    }

    suspend fun setDosimeterStandard(standard: DosimeterStandard) {
        context.sonicDataStore.edit { it[Keys.DOSIMETER_STANDARD] = standard.name }
    }

    suspend fun setCalibrationOffsetDb(offsetDb: Double) {
        context.sonicDataStore.edit { it[Keys.CAL_OFFSET_DB] = offsetDb.coerceIn(-20.0, 20.0) }
    }

    suspend fun setActiveCalProfile(id: Long, name: String) {
        context.sonicDataStore.edit {
            it[Keys.ACTIVE_CAL_ID] = id
            it[Keys.ACTIVE_CAL_NAME] = name
        }
    }

    suspend fun setFftSize(size: FftSize) {
        context.sonicDataStore.edit { it[Keys.FFT_SIZE] = size.name }
    }

    suspend fun setWindowFunction(window: WindowFunction) {
        context.sonicDataStore.edit { it[Keys.WINDOW_FUNCTION] = window.name }
    }

    suspend fun setRpmBladeCount(blades: Int) {
        context.sonicDataStore.edit { it[Keys.RPM_BLADE_COUNT] = blades.coerceIn(1, 24) }
    }

    suspend fun setSnoreThresholdDb(thresholdDb: Double) {
        context.sonicDataStore.edit { it[Keys.SNORE_THRESHOLD_DB] = thresholdDb.coerceIn(30.0, 75.0) }
    }

    suspend fun setPreferUnprocessedAudio(prefer: Boolean) {
        context.sonicDataStore.edit { it[Keys.PREFER_UNPROCESSED] = prefer }
    }
}

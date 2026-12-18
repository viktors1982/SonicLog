package com.soniclog.acoustics.ui

import androidx.annotation.StringRes
import com.soniclog.acoustics.R
import com.soniclog.acoustics.data.model.AppThemeMode
import com.soniclog.acoustics.data.model.CalibrationTier
import com.soniclog.acoustics.data.model.DemoScenario
import com.soniclog.acoustics.data.model.DosimeterStandard
import com.soniclog.acoustics.data.model.EarSide
import com.soniclog.acoustics.data.model.SignalWaveform
import com.soniclog.acoustics.data.model.TimeWeighting
import com.soniclog.acoustics.data.model.WindowFunction
import com.soniclog.acoustics.util.AppLanguage

@StringRes
fun AppThemeMode.labelRes(): Int = when (this) {
    AppThemeMode.OLED_BLACK -> R.string.theme_oled
    AppThemeMode.DARK -> R.string.theme_dark
    AppThemeMode.LIGHT -> R.string.theme_light
    AppThemeMode.SYSTEM -> R.string.theme_system
}

@StringRes
fun AppLanguage.labelRes(): Int = when (this) {
    AppLanguage.SYSTEM -> R.string.lang_system
    AppLanguage.ENGLISH -> R.string.lang_en
    AppLanguage.LATVIAN -> R.string.lang_lv
}

@StringRes
fun TimeWeighting.labelRes(): Int = when (this) {
    TimeWeighting.FAST -> R.string.time_fast
    TimeWeighting.SLOW -> R.string.time_slow
    TimeWeighting.IMPULSE -> R.string.time_impulse
}

@StringRes
fun DosimeterStandard.labelRes(): Int = when (this) {
    DosimeterStandard.EU_NIOSH -> R.string.std_eu_niosh
    DosimeterStandard.OSHA -> R.string.std_osha
}

@StringRes
fun WindowFunction.labelRes(): Int = when (this) {
    WindowFunction.HANN -> R.string.win_hann
    WindowFunction.BLACKMAN_HARRIS -> R.string.win_bh
}

@StringRes
fun CalibrationTier.labelRes(): Int = when (this) {
    CalibrationTier.UNCALIBRATED_UNPROCESSED -> R.string.tier_uncal_unprocessed
    CalibrationTier.UNCALIBRATED_FALLBACK -> R.string.tier_uncal_fallback
    CalibrationTier.USER_OFFSET -> R.string.tier_user_offset
    CalibrationTier.USB_CAL_PROFILE -> R.string.tier_usb_cal
    CalibrationTier.DEMO_SIMULATOR -> R.string.tier_demo_sim
}

@StringRes
fun DemoScenario.labelRes(): Int = when (this) {
    DemoScenario.QUIET_OFFICE -> R.string.demo_quiet_office
    DemoScenario.STREET_TRAFFIC -> R.string.demo_street_traffic
    DemoScenario.CONCERT_CLUB -> R.string.demo_concert_club
    DemoScenario.ROOM_CLAP_RT60 -> R.string.demo_room_clap
    DemoScenario.OVERNIGHT_SNORE -> R.string.demo_overnight_snore
    DemoScenario.COIL_WHINE_18_4KHZ -> R.string.demo_coil_whine
}

@StringRes
fun SignalWaveform.labelRes(): Int = when (this) {
    SignalWaveform.SINE -> R.string.wave_sine
    SignalWaveform.SQUARE -> R.string.wave_square
    SignalWaveform.SAWTOOTH -> R.string.wave_sawtooth
    SignalWaveform.WHITE_NOISE -> R.string.wave_white
    SignalWaveform.PINK_NOISE -> R.string.wave_pink
    SignalWaveform.BROWN_NOISE -> R.string.wave_brown
    SignalWaveform.LOG_SWEEP -> R.string.wave_log_sweep
    SignalWaveform.POLARITY_PULSE -> R.string.wave_polarity
}

@StringRes
fun EarSide.labelRes(): Int = when (this) {
    EarSide.LEFT -> R.string.ear_left
    EarSide.RIGHT -> R.string.ear_right
    EarSide.BOTH -> R.string.ear_both
}

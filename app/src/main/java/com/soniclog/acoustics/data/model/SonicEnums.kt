package com.soniclog.acoustics.data.model

enum class AppThemeMode {
    OLED_BLACK,
    DARK,
    LIGHT,
    SYSTEM
}

enum class FrequencyWeighting(val unitLabel: String) {
    A("dBA"),
    C("dBC"),
    Z("dBZ")
}

enum class TimeWeighting(val tauSeconds: Double, val shortCode: String) {
    FAST(0.125, "F"),
    SLOW(1.000, "S"),
    IMPULSE(0.035, "I") // Rise 35 ms, decay 1500 ms per IEC 61672
}

enum class DosimeterStandard(
    val criterionDb: Double,
    val exchangeRateDb: Double,
    val referenceHours: Double
) {
    EU_NIOSH(criterionDb = 85.0, exchangeRateDb = 3.0, referenceHours = 8.0),
    OSHA(criterionDb = 90.0, exchangeRateDb = 5.0, referenceHours = 8.0)
}

enum class FftSize(val samples: Int) {
    SIZE_4096(4096),
    SIZE_8192(8192)
}

enum class WindowFunction {
    HANN,
    BLACKMAN_HARRIS
}

enum class SignalWaveform {
    SINE,
    SQUARE,
    SAWTOOTH,
    WHITE_NOISE,
    PINK_NOISE,
    BROWN_NOISE,
    LOG_SWEEP,
    POLARITY_PULSE
}

enum class CalibrationTier {
    UNCALIBRATED_UNPROCESSED,
    UNCALIBRATED_FALLBACK,
    USER_OFFSET,
    USB_CAL_PROFILE,
    DEMO_SIMULATOR
}

enum class SessionKind {
    DOSIMETER_EVIDENCE,
    OVERNIGHT_SNORE,
    DEMO_SCENARIO
}

enum class EarSide {
    LEFT,
    RIGHT,
    BOTH
}

enum class DemoScenario {
    QUIET_OFFICE,
    STREET_TRAFFIC,
    CONCERT_CLUB,
    ROOM_CLAP_RT60,
    OVERNIGHT_SNORE,
    COIL_WHINE_18_4KHZ
}

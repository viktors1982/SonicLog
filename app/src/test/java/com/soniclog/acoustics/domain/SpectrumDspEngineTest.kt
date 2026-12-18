package com.soniclog.acoustics.domain

import com.soniclog.acoustics.data.model.WindowFunction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpectrumDspEngineTest {

    private val sr = 48000

    private fun tone(freqHz: Double, amplitude: Double, n: Int): FloatArray =
        FloatArray(n) { i -> (amplitude * sin(2.0 * PI * freqHz * i / sr.toDouble())).toFloat() }

    @Test
    fun radix2Fft_detectsExactSinePeak_andConcentratesInIsoThirdOctaveBand() {
        val samples = tone(1000.0, 0.1, 4096)
        val resHann = SpectrumDspEngine.analyze(
            samples = samples,
            sampleRate = sr,
            fftSize = 4096,
            window = WindowFunction.HANN
        )
        assertEquals(1000.0, resHann.peakFreqHz, 2.5)
        assertEquals(30, resHann.thirdOctaveBandsDb.size)

        // Band index 16 is 1000 Hz
        val band1k = resHann.thirdOctaveBandsDb[16]
        val band250 = resHann.thirdOctaveBandsDb[10]
        val band4k = resHann.thirdOctaveBandsDb[22]
        assertTrue("1 kHz band ($band1k) must dominate 250 Hz ($band250)", band1k > band250 + 35f)
        assertTrue("1 kHz band ($band1k) must dominate 4 kHz ($band4k)", band1k > band4k + 35f)

        // Verify Blackman-Harris + 8192 FFT size + .cal correction applied directly to 1k band
        val cal = CalFileParser.parse("20.0 0.0\n1000.0 +4.5\n20000.0 0.0")
        val res8k = SpectrumDspEngine.analyze(
            samples = tone(1000.0, 0.1, 8192),
            sampleRate = sr,
            fftSize = 8192,
            window = WindowFunction.BLACKMAN_HARRIS,
            calProfile = cal
        )
        assertEquals(1000.0, res8k.peakFreqHz, 1.5)
        assertEquals(band1k + 4.5f, res8k.thirdOctaveBandsDb[16], 1.2f)
    }

    @Test
    fun ultrasonicDetector_detects18_5kHzCoilWhine_andRejectsAudibleOnlySignal() {
        val n = 4096
        val whine = FloatArray(n) { i ->
            (0.05 * sin(2.0 * PI * 18500.0 * i / sr.toDouble()) +
                0.0005 * sin(2.0 * PI * 1000.0 * i / sr.toDouble())).toFloat()
        }
        val resWhine = SpectrumDspEngine.analyze(whine, sr, 4096)
        assertTrue("18.5 kHz coil whine must be detected", resWhine.ultrasonic.detected)
        assertEquals(18500.0, resWhine.ultrasonic.peakFreqHz, 15.0)
        assertTrue("Prominence should exceed 12 dB", resWhine.ultrasonic.prominenceDb > 12.0)

        // Quiet 1 kHz-only tone must NOT trigger ultrasonic alert
        val audibleOnly = tone(1000.0, 0.05, n)
        val resAudible = SpectrumDspEngine.analyze(audibleOnly, sr, 4096)
        assertFalse("1 kHz signal should not trigger ultrasonic detection", resAudible.ultrasonic.detected)
    }

    @Test
    fun rpmTachometer_detectsFanBladePassRpm_and50HzMainsHum() {
        val n = 8192
        // 185 Hz blade pass on 7-blade fan => 185 * 60 / 7 = 1585.7 RPM, plus 50 Hz mains hum
        val sig = FloatArray(n) { i ->
            (0.08 * sin(2.0 * PI * 185.0 * i / sr.toDouble()) +
                0.02 * sin(2.0 * PI * 50.0 * i / sr.toDouble())).toFloat()
        }
        val res = SpectrumDspEngine.analyze(sig, sr, 8192, rpmBladeCount = 7)
        assertEquals(185.0, res.rpm.dominantFreqHz, 2.0)
        assertEquals(1585.7, res.rpm.estimatedRpm, 20.0)
        assertEquals(50, res.rpm.mainsHumDetectedHz)
    }

    @Test
    fun yinPitchTuner_recoversA4C4AndCentsDeviation_andRejectsSilence() {
        val a4 = tone(440.0, 0.25, 2048)
        val pA4 = SpectrumDspEngine.detectPitchYin(a4, sr)
        assertTrue(pA4.detected)
        assertEquals(440.0, pA4.fundamentalHz, 0.8)
        assertEquals("A4", pA4.noteName)
        assertEquals(0.0, pA4.centsDeviation, 3.0)

        // 445.11 Hz is +20 cents sharp of A4
        val sharpA4 = tone(445.11, 0.25, 2048)
        val pSharp = SpectrumDspEngine.detectPitchYin(sharpA4, sr)
        assertTrue(pSharp.detected)
        assertEquals("A4", pSharp.noteName)
        assertEquals(20.0, pSharp.centsDeviation, 4.0)

        // Middle C (C4 = 261.63 Hz)
        val c4 = tone(261.63, 0.25, 2048)
        val pC4 = SpectrumDspEngine.detectPitchYin(c4, sr)
        assertTrue(pC4.detected)
        assertEquals("C4", pC4.noteName)
        assertEquals(261.63, pC4.fundamentalHz, 1.0)

        // Pure silence must return detected = false
        val silent = SpectrumDspEngine.detectPitchYin(FloatArray(2048), sr)
        assertFalse(silent.detected)
    }
}

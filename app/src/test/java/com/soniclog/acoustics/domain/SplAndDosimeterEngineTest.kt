package com.soniclog.acoustics.domain

import com.soniclog.acoustics.data.model.DosimeterStandard
import com.soniclog.acoustics.data.model.FrequencyWeighting
import com.soniclog.acoustics.data.model.TimeWeighting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class SplAndDosimeterEngineTest {

    private val sr = 48000

    private fun sineWave(freqHz: Double, amplitude: Double, durationSec: Double): FloatArray {
        val n = (sr * durationSec).toInt()
        return FloatArray(n) { i ->
            (amplitude * sin(2.0 * PI * freqHz * i / sr.toDouble())).toFloat()
        }
    }

    @Test
    fun iec61672_aWeighting_analyticalAndTimeDomain_matchReferenceTable() {
        val filterA = SplAndDosimeterEngine.createAWeightingCascade(sr)
        // Official IEC 61672-1 nominal A-weighting values (dB)
        val targets = mapOf(
            125.0 to -16.19,
            500.0 to -3.25,
            1000.0 to 0.00,
            4000.0 to 0.96,
            8000.0 to -1.15
        )
        for ((freq, expectedDb) in targets) {
            val analytical = filterA.responseDbAt(freq, sr)
            assertEquals("Analytical A-weight at $freq Hz", expectedDb, analytical, 0.15)

            // Verify actual time-domain steady-state sine filtering!
            val engine = SplAndDosimeterEngine(sr)
            val amp = 0.1 * sqrt(2.0) // -20 dBFS RMS => 100.0 dB SPL unweighted
            // 0.6s warm-up + 0.4s steady-state measurement
            val warm = sineWave(freq, amp, 0.6)
            engine.processFrame(warm)
            val measEngine = SplAndDosimeterEngine(sr)
            // Copy steady-state by filtering a 1.0s tone and measuring second half
            val fullTone = sineWave(freq, amp, 1.0)
            val cascade = SplAndDosimeterEngine.createAWeightingCascade(sr)
            val filtered = cascade.processBlock(fullTone)
            val half = filtered.size / 2
            var sumSq = 0.0
            for (i in half until filtered.size) sumSq += filtered[i] * filtered[i]
            val measuredDb = SplAndDosimeterEngine.powerToSpl(sumSq / (filtered.size - half)) - 100.0
            assertEquals("Time-domain A-weight at $freq Hz", expectedDb, measuredDb, 0.20)
            // Keep measEngine referenced cleanly
            assertEquals(0L, measEngine.processFrame(FloatArray(0)).sampleCount)
        }
    }

    @Test
    fun iec61672_cAndZWeighting_matchReferenceTable() {
        val filterC = SplAndDosimeterEngine.createCWeightingCascade(sr)
        val filterZ = SplAndDosimeterEngine.createZWeightingCascade()
        val targetsC = mapOf(
            125.0 to -0.17,
            500.0 to 0.03,
            1000.0 to 0.00,
            4000.0 to -0.83,
            8000.0 to -3.05
        )
        for ((freq, expectedC) in targetsC) {
            assertEquals("C-weight at $freq Hz", expectedC, filterC.responseDbAt(freq, sr), 0.15)
            assertEquals("Z-weight flat at $freq Hz", 0.0, filterZ.responseDbAt(freq, sr), 0.01)
        }
    }

    @Test
    fun runningLaeq_percentiles_and_calibrationOffset_areAccurate() {
        // Synthetic step distribution: 12% quiet (40 dB), 76% medium (60 dB), 12% loud (90 dB)
        val levels = List(12) { 40.0 } + List(76) { 60.0 } + List(12) { 90.0 }
        val (l10, l50, l90) = SplAndDosimeterEngine.computePercentiles(levels)
        assertTrue("L10 >= L50 >= L90", l10 >= l50 && l50 >= l90)
        assertEquals(60.0, l50, 0.5)
        assertEquals("L10 should capture loud top decile", 90.0, l10, 0.5)
        assertEquals("L90 should capture quiet background floor", 40.0, l90, 0.5)

        // LAeq is energy-dominated by the 12% at 90 dB: 10*log10(0.12*1e9 + 0.76*1e6 + 0.12*1e4) = 80.82 dB
        val leq = SplAndDosimeterEngine.computeLeqFromLevels(levels)
        assertEquals(80.82, leq, 0.25)

        // Verify live engine calibration offset shifts LAeq accurately
        val engine0 = SplAndDosimeterEngine(sr)
        val enginePlus5 = SplAndDosimeterEngine(sr)
        val tone = sineWave(1000.0, 0.01 * sqrt(2.0), 0.5) // -40 dBFS => 80 dB SPL
        val s0 = engine0.processFrame(tone, calibrationOffsetDb = 0.0)
        val s5 = enginePlus5.processFrame(tone, calibrationOffsetDb = 5.0)
        assertEquals(5.0, s5.laeqDb - s0.laeqDb, 0.05)
        assertTrue("LCpeak should exceed LAeq by ~3 dB for pure sine", abs((s0.lcPeakDb - s0.laeqDb) - 3.01) < 0.3)
    }

    @Test
    fun dosimeter_euNiosh3dB_vs_osha5dB_doseTwaAndSafeTime() {
        // NIOSH / EU: 85 dBA criterion, 3 dB exchange rate, 8 h ref
        // 88 dBA for 4 hours = 100% dose, TWA = 85 dBA, remaining safe time = 0
        val niosh100 = SplAndDosimeterEngine.evaluateDosimeter(
            slices = listOf(88.0 to 4.0 * 3600.0),
            currentLevelDba = 88.0,
            standard = DosimeterStandard.EU_NIOSH
        )
        assertEquals(100.0, niosh100.dosePct, 0.05)
        assertEquals(85.0, niosh100.twa8hDb, 0.05)
        assertEquals(0.0, niosh100.remainingSafeHours, 0.001)
        assertTrue(niosh100.isLimitExceeded)

        // NIOSH: 85 dBA for 4 hours = 50% dose, TWA = 82 dBA, remaining at 85 dBA = 4.0 hours
        val niosh50 = SplAndDosimeterEngine.evaluateDosimeter(
            slices = listOf(85.0 to 4.0 * 3600.0),
            currentLevelDba = 85.0,
            standard = DosimeterStandard.EU_NIOSH
        )
        assertEquals(50.0, niosh50.dosePct, 0.05)
        assertEquals(82.0, niosh50.twa8hDb, 0.05)
        assertEquals(4.0, niosh50.remainingSafeHours, 0.05)
        assertTrue(niosh50.isActionLevelExceeded)
        assertFalse(niosh50.isLimitExceeded)

        // OSHA: 90 dBA criterion, 5 dB exchange rate, 8 h ref
        // 95 dBA for 2 hours = 50% dose (allowed at 95 dBA is 4h), TWA = 85 dBA, remaining at 95 dBA = 2.0h
        val osha50 = SplAndDosimeterEngine.evaluateDosimeter(
            slices = listOf(95.0 to 2.0 * 3600.0),
            currentLevelDba = 95.0,
            standard = DosimeterStandard.OSHA
        )
        assertEquals(50.0, osha50.dosePct, 0.05)
        assertEquals(85.0, osha50.twa8hDb, 0.05)
        assertEquals(2.0, osha50.remainingSafeHours, 0.05)
    }

    @Test
    fun exponentialTimeWeighting_impulseRisesFastAndDecaysSlowly_andHandlesNanSafely() {
        val engine = SplAndDosimeterEngine(sr)
        // NaN/Inf frame should never poison filter state
        val bad = floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f)
        val afterBad = engine.processFrame(bad)
        assertTrue(afterBad.laeqDb.isFinite())

        // Sharp 50 ms burst followed by 300 ms silence: Impulse should decay slower than Fast
        val burst = sineWave(1000.0, 0.5, 0.05)
        val silence = FloatArray((sr * 0.30).toInt())
        engine.reset()
        engine.processFrame(burst, frequencyWeighting = FrequencyWeighting.A, timeWeighting = TimeWeighting.IMPULSE)
        val afterSilenceImp = engine.processFrame(silence, frequencyWeighting = FrequencyWeighting.A, timeWeighting = TimeWeighting.IMPULSE)
        val afterSilenceFast = engine.processFrame(FloatArray(16), frequencyWeighting = FrequencyWeighting.A, timeWeighting = TimeWeighting.FAST)

        assertTrue(
            "Impulse (1500ms decay) should remain above Fast (125ms decay) after 300ms silence",
            afterSilenceImp.instantWeightedDb > afterSilenceFast.instantWeightedDb + 3.0
        )
    }
}

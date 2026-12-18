package com.soniclog.acoustics.domain

import com.soniclog.acoustics.data.model.SignalWaveform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RoomAcousticsEngineTest {

    private val sr = 48000

    @Test
    fun schroederRt60_recoversSyntheticExponentialDecayAccurately() {
        val target1 = 0.55
        val ir1 = RoomAcousticsEngine.synthesizeSyntheticImpulse(
            targetRt60Sec = target1,
            sampleRate = sr,
            durationSec = 1.8,
            noiseFloorAmplitude = 0.0002,
            seed = 101L
        )
        val res1 = RoomAcousticsEngine.analyzeImpulseRt60(ir1, sr)
        assertTrue("RT60 analysis should succeed", res1.valid)
        assertEquals("T30 should match synthetic 0.55s decay", target1, res1.t30Sec, 0.07)
        assertEquals("T20 should match synthetic 0.55s decay", target1, res1.t20Sec, 0.07)
        assertTrue("EDC curve should be populated", res1.edcCurve.size >= 50)
        assertTrue("SNR should be high", res1.snrDb > 40.0)

        val target2 = 1.05
        val ir2 = RoomAcousticsEngine.synthesizeSyntheticImpulse(
            targetRt60Sec = target2,
            sampleRate = sr,
            durationSec = 2.6,
            noiseFloorAmplitude = 0.00015,
            seed = 202L
        )
        val res2 = RoomAcousticsEngine.analyzeImpulseRt60(ir2, sr)
        assertTrue(res2.valid)
        assertEquals("T30 should match synthetic 1.05s decay", target2, res2.t30Sec, 0.10)

        // Silence buffer must cleanly return valid = false
        val emptyRes = RoomAcousticsEngine.analyzeImpulseRt60(FloatArray(sr), sr)
        assertFalse(emptyRes.valid)
    }

    @Test
    fun rectangularRoomModes_computeExactFundamentalAxialModesAndOrdering() {
        val l = 5.0
        val w = 4.0
        val h = 2.5
        val modes = RoomAcousticsEngine.calculateRoomModes(l, w, h, 20.0, 300.0)
        assertTrue(modes.isNotEmpty())
        // Sorted ascending
        for (i in 1 until modes.size) {
            assertTrue(modes[i].frequencyHz >= modes[i - 1].frequencyHz)
        }
        // Lowest mode must be (1,0,0) axial along 5.0 m length: 343 / (2 * 5.0) = 34.3 Hz
        val first = modes.first()
        assertEquals(RoomModeType.AXIAL, first.type)
        assertEquals("(1,0,0)", first.notation)
        assertEquals(34.3, first.frequencyHz, 0.05)

        // Contains axial width mode (0,1,0) at 42.875 Hz and height mode (0,0,1) at 68.6 Hz
        assertTrue(modes.any { it.notation == "(0,1,0)" && abs(it.frequencyHz - 42.875) < 0.05 })
        assertTrue(modes.any { it.notation == "(0,0,1)" && abs(it.frequencyHz - 68.6) < 0.05 })
        assertTrue(modes.any { it.type == RoomModeType.TANGENTIAL })
        assertTrue(modes.any { it.type == RoomModeType.OBLIQUE })
    }

    @Test
    fun sabineAndEyringSimulator_respondsPhysicallyToAcousticPanels() {
        val bare = RoomAcousticsEngine.simulateReverberation(5.2, 4.1, 2.7, panelCount = 0)
        val treated = RoomAcousticsEngine.simulateReverberation(5.2, 4.1, 2.7, panelCount = 12)

        assertTrue("Eyring RT60 is strictly lower than Sabine RT60 for alpha > 0", bare.eyringRt60Sec < bare.sabineRt60Sec)
        assertTrue("Adding broadband panels must reduce Sabine RT60", treated.sabineRt60Sec < bare.sabineRt60Sec)
        assertTrue("Adding broadband panels must reduce Eyring RT60", treated.eyringRt60Sec < bare.eyringRt60Sec)
        assertTrue("Schroeder frequency should be positive", treated.schroederFreqHz > 50.0)
    }

    @Test
    fun signalGenerator_andLoopbackLatencyEstimator_areAccurate() {
        val synth = PureSignalSynthesizer(sr, seed = 99L)
        val pinkBuf = FloatArray(8192)
        synth.fillBuffer(pinkBuf, SignalWaveform.PINK_NOISE, gainDbfs = -12.0)
        val specPink = SpectrumDspEngine.analyze(pinkBuf, sr, 8192)
        // Pink noise has ~equal energy per octave/1/3-octave band across midband
        val lowMid = specPink.thirdOctaveBandsDb[10] // 250 Hz
        val highMid = specPink.thirdOctaveBandsDb[22] // 4000 Hz
        assertTrue("Pink noise 1/3-octave spectrum should stay roughly flat (diff < 8 dB)", abs(lowMid - highMid) < 8f)

        // Polarity pulse must have strictly positive peak > |negative peak|
        val polBuf = FloatArray(4096)
        synth.reset()
        synth.fillBuffer(polBuf, SignalWaveform.POLARITY_PULSE, gainDbfs = -6.0)
        val maxPos = polBuf.max()
        val maxNeg = abs(polBuf.min())
        assertTrue("Polarity pulse must be positively asymmetric ($maxPos vs -$maxNeg)", maxPos > maxNeg * 2f)

        // Acoustic Loopback Latency Estimator on exact 48.5 ms delay (2328 samples @ 48 kHz)
        val probe = PureSignalSynthesizer.buildLatencyProbeBurst(sr, durationMs = 20)
        val trueLag = 2328
        val captured = FloatArray(sr / 2)
        for (i in probe.indices) captured[trueLag + i] = probe[i] * 0.6f
        val lat = PureSignalSynthesizer.estimateLoopbackLatency(probe, captured, sr)
        assertTrue("Loopback correlation must succeed", lat.valid)
        assertEquals(48.5, lat.latencyMs, 0.25)
    }
}

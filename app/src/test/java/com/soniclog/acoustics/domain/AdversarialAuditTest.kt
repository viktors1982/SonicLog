package com.soniclog.acoustics.domain

import com.soniclog.acoustics.data.model.EarSide
import com.soniclog.acoustics.data.model.FrequencyWeighting
import com.soniclog.acoustics.data.model.SignalWaveform
import com.soniclog.acoustics.data.model.TimeWeighting
import com.soniclog.acoustics.data.model.WindowFunction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class AdversarialAuditTest {

    private val sr = 48000

    private fun sine(freqHz: Double, amp: Double, n: Int, sampleRate: Int = sr): FloatArray =
        FloatArray(n) { i -> (amp * sin(2.0 * PI * freqHz * i / sampleRate.toDouble())).toFloat() }

    @Test
    fun probe_splWeightingSwitch_mustNotMixDbzIntoDbaStats() {
        val engine = SplAndDosimeterEngine(sr)
        // 80 Hz tone: A-weighting attenuates by -22.5 dB, Z-weighting is 0 dB
        val amp = 0.05 * sqrt(2.0) // ~94 dBZ, ~71.5 dBA
        val frame = sine(80.0, amp, 2048)
        repeat(15) {
            engine.processFrame(frame, frequencyWeighting = FrequencyWeighting.Z, timeWeighting = TimeWeighting.FAST)
        }
        val afterSwitchToA = engine.processFrame(
            frame,
            frequencyWeighting = FrequencyWeighting.A,
            timeWeighting = TimeWeighting.FAST
        )
        assertTrue(
            "Switching from dBZ (~94 dB) to dBA (~71.5 dB) contaminated lMaxDb=${afterSwitchToA.lMaxDb} and l10Db=${afterSwitchToA.l10Db}",
            afterSwitchToA.lMaxDb < 78.0 && afterSwitchToA.l10Db < 78.0
        )
    }

    @Test
    fun probe_splCalibrationOffsetChange_mustStayConsistentAcrossLaeqAndL50() {
        val engine = SplAndDosimeterEngine(sr)
        val frame = sine(1000.0, 0.01 * sqrt(2.0), 2048) // 80 dB at 0 cal
        repeat(20) {
            engine.processFrame(frame, calibrationOffsetDb = 0.0)
        }
        val shifted = engine.processFrame(frame, calibrationOffsetDb = 6.0)
        assertEquals(
            "LAeq (${shifted.laeqDb}) and L50 (${shifted.l50Db}) diverged after cal offset change",
            shifted.laeqDb,
            shifted.l50Db,
            1.5
        )
        assertEquals("Lmax should shift with cal offset", shifted.laeqDb, shifted.lMaxDb, 1.5)
        assertEquals("Lmin should shift with cal offset", shifted.laeqDb, shifted.lMinDb, 1.5)
    }

    @Test
    fun probe_splColdStartSlowWeighting_mustNotPoisonLmin() {
        val engine = SplAndDosimeterEngine(sr)
        val frame = sine(1000.0, 0.01 * sqrt(2.0), 2048) // steady 80.0 dBA
        var snap = engine.processFrame(FloatArray(0))
        repeat(30) {
            snap = engine.processFrame(frame, frequencyWeighting = FrequencyWeighting.A, timeWeighting = TimeWeighting.SLOW)
        }
        assertTrue(
            "Cold-start Slow weighting poisoned lMinDb=${snap.lMinDb} on steady 80 dBA signal",
            snap.lMinDb >= 77.5
        )
    }

    @Test
    fun probe_calFileParser_handlesUtf8BomCrlfAndHugeTables() {
        val withBomHeader = "\uFEFF\"Sens Factor =-1.25dB, SERNO: 7009999 MiniDSP UMIK-1\"\r\n100.0 -2.0\r\n1000.0 0.0\r\n"
        val p1 = CalFileParser.parse(withBomHeader)
        assertTrue("Header with UTF-8 BOM lost UMIK-1 name: '${p1.name}'", p1.name.contains("UMIK-1"))
        assertEquals(-1.25, p1.sensitivityOffsetDb, 0.001)
        assertEquals(2, p1.points.size)

        val withBomData = "\uFEFF100.0 -2.0\r\n1000.0 0.0\r\n10000.0 +2.0\r\n"
        val p2 = CalFileParser.parse(withBomData)
        assertEquals("First data row with UTF-8 BOM was dropped", 3, p2.points.size)
        assertEquals(-2.0, p2.correctionDbAt(100.0), 0.01)

        // 5,000-row dense calibration file should downsample cleanly without losing endpoint fidelity
        val hugeText = buildString {
            appendLine("# Dayton Audio UMM-6 Dense Export")
            for (i in 0 until 5000) {
                val f = 20.0 + i * 4.0
                val db = if (f < 1000.0) -1.0 else 1.0
                append(f).append(' ').append(db).append("\r\n")
            }
        }
        val pHuge = CalFileParser.parse(hugeText)
        assertTrue(pHuge.name.contains("UMM-6"))
        assertTrue("Dense table should be capped <= 1024 points", pHuge.points.size in 100..1024)
        assertEquals(20.0, pHuge.minFreqHz, 0.5)
        assertEquals(20016.0, pHuge.maxFreqHz, 1.0)
    }

    @Test
    fun probe_spectrumShortInputZeroPad_mustPreserveToneAmplitude() {
        // 1 kHz tone with amp = 0.1 => RMS = 0.07071 => 97.0 dB SPL
        val shortSamples = sine(1000.0, 0.1, 2048)
        val res = SpectrumDspEngine.analyze(shortSamples, sr, fftSize = 4096, window = WindowFunction.HANN)
        assertEquals("Short input zero-pad corrupted peakDb (${res.peakDb})", 97.0, res.peakDb, 1.5)
        assertEquals("Short input zero-pad corrupted 1kHz band (${res.thirdOctaveBandsDb[16]})", 97.0f, res.thirdOctaveBandsDb[16], 1.5f)
    }

    @Test
    fun probe_yinPitch_handlesNan50HzAndHighNotes() {
        val a4WithNan = sine(440.0, 0.25, 2048)
        a4WithNan[512] = Float.NaN
        val pNan = SpectrumDspEngine.detectPitchYin(a4WithNan, sr)
        assertTrue("Single NaN broke YIN pitch detection", pNan.detected)
        assertEquals(440.0, pNan.fundamentalHz, 2.0)

        val tone50 = sine(50.0, 0.25, 4096)
        val p50 = SpectrumDspEngine.detectPitchYin(tone50, sr)
        assertTrue("50 Hz fundamental should be detected", p50.detected)
        assertEquals(50.0, p50.fundamentalHz, 1.0)

        val tone1k = sine(1000.0, 0.25, 2048)
        val p1k = SpectrumDspEngine.detectPitchYin(tone1k, sr)
        assertTrue("1000 Hz fundamental should be detected", p1k.detected)
        assertEquals(1000.0, p1k.fundamentalHz, 2.0)
    }

    @Test
    fun probe_mainsHum50Hz_worksUnderBlackmanHarrisWindow() {
        val sig = FloatArray(8192) { i ->
            (0.08 * sin(2.0 * PI * 185.0 * i / sr.toDouble()) +
                0.02 * sin(2.0 * PI * 50.0 * i / sr.toDouble())).toFloat()
        }
        val resBh = SpectrumDspEngine.analyze(sig, sr, 8192, window = WindowFunction.BLACKMAN_HARRIS, rpmBladeCount = 7)
        assertEquals("50 Hz mains hum failed under Blackman-Harris window", 50, resBh.rpm.mainsHumDetectedHz)
    }

    @Test
    fun probe_roomAcoustics_handlesNanLargeRoomModesAndModerateSnr() {
        val nanModes = RoomAcousticsEngine.calculateRoomModes(Double.NaN, 4.0, 2.5)
        assertTrue("NaN length produced non-empty modes: $nanModes", nanModes.isEmpty())

        val nanSim = RoomAcousticsEngine.simulateReverberation(Double.NaN, 4.0, 2.5)
        assertTrue("NaN length produced NaN Sabine/Eyring: $nanSim", nanSim.sabineRt60Sec.isFinite() && nanSim.eyringRt60Sec.isFinite())

        val hallModes = RoomAcousticsEngine.calculateRoomModes(15.0, 10.0, 4.0, 20.0, 300.0)
        // Axial (26,0,0) = 26 * 343 / (2 * 15) = 297.27 Hz
        assertTrue(
            "Large room 15m truncated axial mode (26,0,0) at 297.3 Hz",
            hallModes.any { it.notation == "(26,0,0)" && abs(it.frequencyHz - 297.27) < 0.1 }
        )

        // Moderate-SNR impulse (~35 dB SNR) with an injected NaN in tail should recover T20 cleanly
        val modIr = RoomAcousticsEngine.synthesizeSyntheticImpulse(
            targetRt60Sec = 0.70,
            sampleRate = sr,
            durationSec = 2.0,
            noiseFloorAmplitude = 0.004,
            seed = 77L
        )
        modIr[sr / 2] = Float.NaN
        val modRes = RoomAcousticsEngine.analyzeImpulseRt60(modIr, sr)
        assertTrue("Moderate-SNR RT60 analysis should succeed", modRes.valid)
        assertEquals("Moderate-SNR T20 should recover 0.70s", 0.70, modRes.t20Sec, 0.12)
        assertTrue("EDT should be finite & positive", modRes.edtSec > 0.3 && modRes.edtSec < 1.2)
    }

    @Test
    fun probe_loopbackLatency_rejectsSubNoiseFloorAndCompensatesEmitOffset() {
        val probe = PureSignalSynthesizer.buildLatencyProbeBurst(sr, 20)
        val tinyCaptured = FloatArray(sr / 2)
        // Amplitude 1e-8 (-160 dBFS, far below 24-bit thermal floor) must NOT report valid lock!
        for (i in probe.indices) tinyCaptured[2000 + i] = probe[i] * 1e-8f
        val res = PureSignalSynthesizer.estimateLoopbackLatency(probe, tinyCaptured, sr)
        assertFalse("Sub-noise-floor (-160 dBFS) buffer falsely passed loopback lock with r=${res.correlationPeak}", res.valid)

        // Emit-offset subtraction: captured probe at 82.0 ms when emit occurred at 35.0 ms => net 47.0 ms
        val capturedReal = FloatArray(sr / 2)
        val totalLag = (sr * 0.082).toInt()
        for (i in probe.indices) capturedReal[totalLag + i] = probe[i] * 0.5f
        val raw = PureSignalSynthesizer.estimateLoopbackLatency(probe, capturedReal, sr)
        val net = PureSignalSynthesizer.compensateLoopbackLatency(raw, emitOffsetMs = 35.0, sampleRate = sr)
        assertTrue(net.valid)
        assertEquals(47.0, net.latencyMs, 0.3)
    }

    @Test
    fun probe_stereoSignalSynthesizer_routesLeftRightAndBothEarsAccurately() {
        val synth = PureSignalSynthesizer(sr)
        val leftBuf = FloatArray(2048)
        synth.fillStereoBuffer(leftBuf, SignalWaveform.SINE, 1000.0, -12.0, EarSide.LEFT)
        var leftEnergy = 0.0
        var rightEnergy = 0.0
        for (i in 0 until 1024) {
            leftEnergy += leftBuf[i * 2] * leftBuf[i * 2]
            rightEnergy += leftBuf[i * 2 + 1] * leftBuf[i * 2 + 1]
        }
        assertTrue("LEFT ear routing must drive L channel", leftEnergy > 1.0)
        assertEquals("LEFT ear routing must mute R channel", 0.0, rightEnergy, 1e-9)

        val rightBuf = FloatArray(2048)
        synth.reset()
        synth.fillStereoBuffer(rightBuf, SignalWaveform.SINE, 1000.0, -12.0, EarSide.RIGHT)
        leftEnergy = 0.0
        rightEnergy = 0.0
        for (i in 0 until 1024) {
            leftEnergy += rightBuf[i * 2] * rightBuf[i * 2]
            rightEnergy += rightBuf[i * 2 + 1] * rightBuf[i * 2 + 1]
        }
        assertEquals("RIGHT ear routing must mute L channel", 0.0, leftEnergy, 1e-9)
        assertTrue("RIGHT ear routing must drive R channel", rightEnergy > 1.0)
    }

    @Test
    fun probe_sha256HashChain_catchesTailTruncationAndFullWipeAgainstSealedHeader() {
        val start = 1_735_000_000_000L
        val fullChain = DemoAcousticSimulator.buildDemoEvidenceChainedRecords(start, recordCount = 12)
        val sealedRoot = fullChain.last().recordHashHex

        // Valid sealed verification
        val ok = NoiseEvidenceEngine.verifyHashChain(
            records = fullChain,
            expectedRootHashHex = sealedRoot,
            expectedRecordCount = 12
        )
        assertTrue(ok.isValid)

        // Tail truncation attack: delete final 4 records (records 0..7 are internally consistent!)
        val truncated = fullChain.take(8)
        val caughtTrunc = NoiseEvidenceEngine.verifyHashChain(
            records = truncated,
            expectedRootHashHex = sealedRoot,
            expectedRecordCount = 12
        )
        assertFalse("Tail truncation MUST fail verification against sealed session header", caughtTrunc.isValid)

        // Full wipe attack: delete all 12 records
        val caughtWipe = NoiseEvidenceEngine.verifyHashChain(
            records = emptyList(),
            expectedRootHashHex = sealedRoot,
            expectedRecordCount = 12
        )
        assertFalse("Full record wipe MUST fail verification against sealed session header", caughtWipe.isValid)
    }
}

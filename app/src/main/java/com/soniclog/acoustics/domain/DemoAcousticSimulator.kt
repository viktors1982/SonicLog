package com.soniclog.acoustics.domain

import com.soniclog.acoustics.data.model.DemoScenario
import com.soniclog.acoustics.data.model.SignalWaveform
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * Built-in Acoustic Demo Simulator: synthesizes physically realistic PCM waveforms for all 6 scenarios
 * (Quiet Office, Street Traffic, Concert/Club, Room Clap RT60, Overnight Snore, 18.4 kHz Coil Whine)
 * so every live DSP meter, RTA, spectrogram, ultrasonic detector, YIN tuner, RT60 EDC curve,
 * and SHA-256 compliance session runs through the REAL DSP engines even without live mic input!
 */
class DemoAcousticSimulator(
    private val sampleRate: Int = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE
) {
    private val pinkSynth = PureSignalSynthesizer(sampleRate, seed = 2026L)
    private val brownSynth = PureSignalSynthesizer(sampleRate, seed = 7777L)
    private var sampleClock: Long = 0L

    fun reset() {
        pinkSynth.reset()
        brownSynth.reset()
        sampleClock = 0L
    }

    /**
     * Synthesizes the next [frameSize] samples of realistic acoustic PCM for [scenario].
     * Amplitude is scaled directly to SonicLog's 120 dB SPL full-scale MEMS model.
     */
    fun nextFrame(scenario: DemoScenario, frameSize: Int = 2048): FloatArray {
        val out = FloatArray(frameSize)
        val pink = FloatArray(frameSize)
        val brown = FloatArray(frameSize)

        when (scenario) {
            DemoScenario.QUIET_OFFICE -> {
                // ~42 dBA ambient pink HVAC + subtle 50 Hz EU mains hum + gentle 440 Hz tuning reference
                pinkSynth.fillBuffer(pink, SignalWaveform.PINK_NOISE, gainDbfs = -72.0)
                val humAmp = dbSplToAmp(46.0)
                val toneAmp = dbSplToAmp(39.0)
                for (i in 0 until frameSize) {
                    val t = (sampleClock + i).toDouble() / sampleRate.toDouble()
                    val v = pink[i] +
                        humAmp * sin(2.0 * PI * 50.0 * t) +
                        toneAmp * sin(2.0 * PI * 440.0 * t)
                    out[i] = v.coerceIn(-1.0, 1.0).toFloat()
                }
            }
            DemoScenario.STREET_TRAFFIC -> {
                // ~74–82 dBA fluctuating urban traffic rumble (brown + pink) + 120 Hz engine harmonic + intermittent horn
                brownSynth.fillBuffer(brown, SignalWaveform.BROWN_NOISE, gainDbfs = -36.0)
                pinkSynth.fillBuffer(pink, SignalWaveform.PINK_NOISE, gainDbfs = -44.0)
                val engAmp = dbSplToAmp(74.0)
                for (i in 0 until frameSize) {
                    val t = (sampleClock + i).toDouble() / sampleRate.toDouble()
                    val swell = 0.65 + 0.35 * sin(2.0 * PI * 0.22 * t)
                    val engine = engAmp * (sin(2.0 * PI * 116.0 * t) + 0.45 * sin(2.0 * PI * 232.0 * t))
                    out[i] = ((brown[i] * swell + pink[i] * swell + engine).coerceIn(-1.0, 1.0)).toFloat()
                }
            }
            DemoScenario.CONCERT_CLUB -> {
                // ~96–101 dBA concert energy: punchy 63 Hz kick pulse + rich mid/high pink spectrum + 220 Hz synth
                pinkSynth.fillBuffer(pink, SignalWaveform.PINK_NOISE, gainDbfs = -24.0)
                val bassAmp = dbSplToAmp(102.0)
                val leadAmp = dbSplToAmp(93.0)
                for (i in 0 until frameSize) {
                    val t = (sampleClock + i).toDouble() / sampleRate.toDouble()
                    val beatPhase = (t * 2.1) % 1.0 // 126 BPM
                    val kickEnv = kotlin.math.exp(-beatPhase * 14.0)
                    val kick = bassAmp * kickEnv * sin(2.0 * PI * 63.0 * t)
                    val lead = leadAmp * (sin(2.0 * PI * 220.0 * t) + 0.5 * sin(2.0 * PI * 440.0 * t))
                    out[i] = ((pink[i] + kick + lead).coerceIn(-1.0, 1.0)).toFloat()
                }
            }
            DemoScenario.ROOM_CLAP_RT60 -> {
                // Periodic synthetic room clap every 2.5 s with RT60 = 0.72 s
                val period = (sampleRate * 2.5).toLong()
                val decayRate = 6.907755278982137 / 0.72
                pinkSynth.fillBuffer(pink, SignalWaveform.WHITE_NOISE, gainDbfs = -8.0)
                for (i in 0 until frameSize) {
                    val pos = (sampleClock + i) % period
                    val t = pos.toDouble() / sampleRate.toDouble()
                    val env = kotlin.math.exp(-decayRate * t)
                    val floor = pink[i] * 0.0008
                    out[i] = ((pink[i] * env * 0.75 + floor).coerceIn(-1.0, 1.0)).toFloat()
                }
            }
            DemoScenario.OVERNIGHT_SNORE -> {
                // Quiet 32 dBA bedroom with rhythmic 4-second breath-cycle pharyngeal snore bursts (140/280/420 Hz)
                pinkSynth.fillBuffer(pink, SignalWaveform.PINK_NOISE, gainDbfs = -84.0)
                val snoreAmp = dbSplToAmp(62.0)
                for (i in 0 until frameSize) {
                    val t = (sampleClock + i).toDouble() / sampleRate.toDouble()
                    val cycle = t % 4.0
                    val snoreEnv = if (cycle in 0.5..1.9) {
                        sin(PI * (cycle - 0.5) / 1.4)
                    } else 0.0
                    val snoreTone = snoreAmp * snoreEnv * (
                        0.60 * sin(2.0 * PI * 145.0 * t) +
                            0.45 * sin(2.0 * PI * 290.0 * t) +
                            0.25 * sin(2.0 * PI * 435.0 * t)
                        )
                    out[i] = ((pink[i] + snoreTone).coerceIn(-1.0, 1.0)).toFloat()
                }
            }
            DemoScenario.COIL_WHINE_18_4KHZ -> {
                // Quiet desk ~40 dBA + 18,400 Hz switching PSU coil whine + 185 Hz PC fan blade-pass (7 blades -> ~1586 RPM)
                pinkSynth.fillBuffer(pink, SignalWaveform.PINK_NOISE, gainDbfs = -74.0)
                val whineAmp = dbSplToAmp(66.0)
                val fanAmp = dbSplToAmp(52.0)
                for (i in 0 until frameSize) {
                    val t = (sampleClock + i).toDouble() / sampleRate.toDouble()
                    val whine = whineAmp * sin(2.0 * PI * 18400.0 * t)
                    val fan = fanAmp * sin(2.0 * PI * 185.0 * t)
                    out[i] = ((pink[i] + whine + fan).coerceIn(-1.0, 1.0)).toFloat()
                }
            }
        }
        sampleClock += frameSize.toLong()
        return out
    }

    companion object {
        private fun dbSplToAmp(splDb: Double): Double {
            val dbfs = splDb - SplAndDosimeterEngine.NOMINAL_FULL_SCALE_SPL_DB
            // Peak amplitude for a sine wave whose RMS equals dbfs
            return 10.0.pow(dbfs / 20.0) * kotlin.math.sqrt(2.0)
        }

        /**
         * Builds a complete deterministic multi-record SHA-256 hash-chained overnight snore demo session.
         */
        fun buildDemoSnoreChainedRecords(
            startedAtMs: Long,
            recordCount: Int = 48
        ): List<HashChainedRecord> {
            val out = ArrayList<HashChainedRecord>(recordCount)
            var prev = NoiseEvidenceEngine.GENESIS_HASH
            for (i in 0 until recordCount) {
                val ts = startedAtMs + i * 5 * 60_000L // 5-minute buckets over 4 hours
                val isSnore = (i % 4 == 1) || (i % 7 == 3)
                val laeq = if (isSnore) 52.0 + (i % 5) * 2.1 else 31.5 + (i % 3) * 1.2
                val lceq = laeq + (if (isSnore) 8.5 else 4.0)
                val lzeq = lceq + 1.5
                val peak = lceq + (if (isSnore) 11.0 else 6.0)
                val bands = FloatArray(30) { b ->
                    when {
                        isSnore && b in 6..13 -> (laeq + 4.0 - kotlin.math.abs(b - 9) * 1.2).toFloat()
                        isSnore && b >= 19 -> (laeq - 16.0).toFloat()
                        else -> (laeq - 6.0 - b * 0.25).toFloat().coerceAtLeast(18f)
                    }
                }
                val rec = NoiseEvidenceEngine.buildChainedRecord(
                    sequenceIndex = i,
                    timestampMs = ts,
                    laeqDb = laeq,
                    lceqDb = lceq,
                    lzeqDb = lzeq,
                    lcPeakDb = peak,
                    snoreFlag = isSnore,
                    bandLevelsCsv = NoiseEvidenceEngine.formatBandsCsv(bands),
                    prevHashHex = prev
                )
                out += rec
                prev = rec.recordHashHex
            }
            return out
        }

        /**
         * Builds a deterministic SHA-256 hash-chained urban/workplace noise compliance demo session.
         */
        fun buildDemoEvidenceChainedRecords(
            startedAtMs: Long,
            recordCount: Int = 30
        ): List<HashChainedRecord> {
            val out = ArrayList<HashChainedRecord>(recordCount)
            var prev = NoiseEvidenceEngine.GENESIS_HASH
            for (i in 0 until recordCount) {
                val ts = startedAtMs + i * 60_000L // 1-minute steps over 30 min
                val spike = (i == 8 || i == 17 || i == 24)
                val laeq = if (spike) 87.5 + (i % 3) * 1.8 else 72.0 + kotlin.math.sin(i * 0.6) * 5.0
                val lceq = laeq + 6.5
                val lzeq = lceq + 1.2
                val peak = lceq + (if (spike) 14.0 else 9.0)
                val bands = FloatArray(30) { b ->
                    val shape = if (b < 14) laeq - 2.0 else laeq - 4.0 - (b - 14) * 0.9
                    shape.toFloat().coerceAtLeast(28f)
                }
                val rec = NoiseEvidenceEngine.buildChainedRecord(
                    sequenceIndex = i,
                    timestampMs = ts,
                    laeqDb = laeq,
                    lceqDb = lceq,
                    lzeqDb = lzeq,
                    lcPeakDb = peak,
                    snoreFlag = false,
                    bandLevelsCsv = NoiseEvidenceEngine.formatBandsCsv(bands),
                    prevHashHex = prev
                )
                out += rec
                prev = rec.recordHashHex
            }
            return out
        }
    }
}

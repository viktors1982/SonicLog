package com.soniclog.acoustics.domain

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.soniclog.acoustics.data.model.SignalWaveform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class LoopbackLatencyResult(
    val valid: Boolean,
    val latencyMs: Double,
    val lagSamples: Int,
    val correlationPeak: Double,
    val note: String
)

/**
 * Stateful pure-Kotlin acoustic waveform & test-signal generator:
 * Sine, Square, Sawtooth, White Noise, Pink Noise (Paul Kellet 7-state -3 dB/oct filter),
 * Brown Noise (-6 dB/oct leaky integrator), Logarithmic Sweep (20 Hz -> 20 kHz), and Polarity Pulse.
 */
class PureSignalSynthesizer(
    val sampleRate: Int = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE,
    seed: Long = 1337L
) {
    private val rng = java.util.Random(seed)
    private var phase: Double = 0.0
    private var sweepSampleIdx: Long = 0L
    private var pulseSampleIdx: Long = 0L

    // Paul Kellet refined pink noise filter state
    private var b0 = 0.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var b3 = 0.0
    private var b4 = 0.0
    private var b5 = 0.0
    private var b6 = 0.0

    // Brown noise integrator state
    private var brown = 0.0

    fun reset() {
        phase = 0.0
        sweepSampleIdx = 0L
        pulseSampleIdx = 0L
        b0 = 0.0; b1 = 0.0; b2 = 0.0; b3 = 0.0; b4 = 0.0; b5 = 0.0; b6 = 0.0
        brown = 0.0
    }

    fun fillBuffer(
        buffer: FloatArray,
        waveform: SignalWaveform,
        frequencyHz: Double = 1000.0,
        gainDbfs: Double = -12.0,
        sweepStartHz: Double = 20.0,
        sweepEndHz: Double = 20000.0,
        sweepDurationSec: Double = 4.0
    ) {
        val gain = 10.0.pow(gainDbfs.coerceIn(-60.0, 0.0) / 20.0)
        val freq = frequencyHz.coerceIn(10.0, sampleRate * 0.48)
        val phaseInc = freq / sampleRate.toDouble()
        val sweepTotalSamples = (sweepDurationSec.coerceIn(0.5, 20.0) * sampleRate).toLong().coerceAtLeast(1L)
        val logRatio = ln(sweepEndHz.coerceAtLeast(sweepStartHz + 1.0) / sweepStartHz.coerceAtLeast(1.0))
        val pulsePeriodSamples = (sampleRate / 2).coerceAtLeast(256) // 2 Hz asymmetric positive polarity pulses

        for (i in buffer.indices) {
            val raw = when (waveform) {
                SignalWaveform.SINE -> {
                    val v = sin(2.0 * PI * phase)
                    phase = (phase + phaseInc) % 1.0
                    v
                }
                SignalWaveform.SQUARE -> {
                    val v = if (phase < 0.5) 1.0 else -1.0
                    phase = (phase + phaseInc) % 1.0
                    v * 0.7071
                }
                SignalWaveform.SAWTOOTH -> {
                    val v = 2.0 * phase - 1.0
                    phase = (phase + phaseInc) % 1.0
                    v
                }
                SignalWaveform.WHITE_NOISE -> {
                    (rng.nextDouble() * 2.0 - 1.0)
                }
                SignalWaveform.PINK_NOISE -> {
                    // Paul Kellet's accurate -3 dB/octave pink noise IIR filter
                    val white = rng.nextDouble() * 2.0 - 1.0
                    b0 = 0.99886 * b0 + white * 0.0555179
                    b1 = 0.99332 * b1 + white * 0.0750759
                    b2 = 0.96900 * b2 + white * 0.1538520
                    b3 = 0.86650 * b3 + white * 0.3104856
                    b4 = 0.55000 * b4 + white * 0.5329522
                    b5 = -0.7616 * b5 - white * 0.0168980
                    val pink = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362) * 0.11
                    b6 = white * 0.115926
                    pink.coerceIn(-1.0, 1.0)
                }
                SignalWaveform.BROWN_NOISE -> {
                    val white = rng.nextDouble() * 2.0 - 1.0
                    brown = (brown + 0.04 * white) * 0.985
                    (brown * 3.5).coerceIn(-1.0, 1.0)
                }
                SignalWaveform.LOG_SWEEP -> {
                    val t = (sweepSampleIdx % sweepTotalSamples).toDouble() / sampleRate.toDouble()
                    val dur = sweepTotalSamples.toDouble() / sampleRate.toDouble()
                    val k = dur / logRatio
                    val sweepPhase = 2.0 * PI * sweepStartHz * k * (exp(t / k) - 1.0)
                    sweepSampleIdx++
                    sin(sweepPhase)
                }
                SignalWaveform.POLARITY_PULSE -> {
                    // Asymmetric positive-dominant damped pulse for acoustic speaker polarity verification
                    val pos = (pulseSampleIdx % pulsePeriodSamples).toInt()
                    pulseSampleIdx++
                    when {
                        pos < 12 -> sin(PI * pos / 12.0) // crisp positive half-cycle
                        pos < 64 -> -0.25 * sin(PI * (pos - 12) / 52.0) // gentle negative recovery
                        else -> 0.0
                    }
                }
            }
            buffer[i] = (raw * gain).coerceIn(-1.0, 1.0).toFloat()
        }
    }

    companion object {
        /**
         * Generates a crisp 20 ms linear/log reference chirp burst for Acoustic Loopback Latency estimation.
         */
        fun buildLatencyProbeBurst(
            sampleRate: Int = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE,
            durationMs: Int = 20
        ): FloatArray {
            val n = ((sampleRate * durationMs) / 1000).coerceAtLeast(128)
            val out = FloatArray(n)
            val f0 = 800.0
            val f1 = 4200.0
            val dur = n.toDouble() / sampleRate.toDouble()
            for (i in 0 until n) {
                val t = i.toDouble() / sampleRate.toDouble()
                val win = 0.5 * (1.0 - kotlin.math.cos(2.0 * PI * i / (n - 1).toDouble()))
                val phase = 2.0 * PI * (f0 * t + 0.5 * (f1 - f0) * t * t / dur)
                out[i] = (0.85 * win * sin(phase)).toFloat()
            }
            return out
        }

        /**
         * Estimates round-trip acoustic loopback latency via normalized cross-correlation
         * between [probe] and recorded microphone signal [captured].
         */
        fun estimateLoopbackLatency(
            probe: FloatArray,
            captured: FloatArray,
            sampleRate: Int = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE,
            maxSearchMs: Double = 350.0
        ): LoopbackLatencyResult {
            if (probe.size < 32 || captured.size <= probe.size || sampleRate <= 0) {
                return LoopbackLatencyResult(false, 0.0, 0, 0.0, "Capture buffer too short for latency estimation")
            }

            var probeEnergy = 0.0
            for (v in probe) probeEnergy += v.toDouble() * v.toDouble()
            val probeNorm = sqrt(probeEnergy).coerceAtLeast(1e-12)

            val maxLag = minOf(
                captured.size - probe.size,
                ((maxSearchMs / 1000.0) * sampleRate).toInt().coerceAtLeast(1)
            )
            var bestLag = 0
            var bestCorr = 0.0

            // Coarse stride 2 then fine search around peak for crisp performance on mobile CPUs
            val stride = if (maxLag > 4000) 2 else 1
            var lag = 0
            while (lag <= maxLag) {
                val corr = normalizedCrossCorrAt(probe, probeNorm, captured, lag)
                if (corr > bestCorr) {
                    bestCorr = corr
                    bestLag = lag
                }
                lag += stride
            }
            if (stride > 1) {
                val refineStart = (bestLag - 4).coerceAtLeast(0)
                val refineEnd = (bestLag + 4).coerceAtMost(maxLag)
                for (rLag in refineStart..refineEnd) {
                    val corr = normalizedCrossCorrAt(probe, probeNorm, captured, rLag)
                    if (corr > bestCorr) {
                        bestCorr = corr
                        bestLag = rLag
                    }
                }
            }

            val latencyMs = (bestLag.toDouble() / sampleRate.toDouble()) * 1000.0
            val valid = bestCorr >= 0.28
            val note = if (valid) {
                "Loopback lock confirmed (r = ${String.format(java.util.Locale.US, "%.2f", bestCorr)})"
            } else {
                "Weak correlation (r = ${String.format(java.util.Locale.US, "%.2f", bestCorr)}) — raise speaker volume"
            }
            return LoopbackLatencyResult(
                valid = valid,
                latencyMs = latencyMs,
                lagSamples = bestLag,
                correlationPeak = bestCorr,
                note = note
            )
        }

        private fun normalizedCrossCorrAt(
            probe: FloatArray,
            probeNorm: Double,
            captured: FloatArray,
            lag: Int
        ): Double {
            var dot = 0.0
            var capEnergy = 0.0
            for (i in probe.indices) {
                val c = captured[lag + i].toDouble()
                dot += probe[i].toDouble() * c
                capEnergy += c * c
            }
            val denom = probeNorm * sqrt(capEnergy).coerceAtLeast(1e-12)
            return abs(dot / denom)
        }
    }
}

/**
 * Real-time Android AudioTrack playback wrapper around [PureSignalSynthesizer].
 */
class AudioSignalGeneratorPlayer(
    private val sampleRate: Int = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE
) {
    private val synth = PureSignalSynthesizer(sampleRate)
    private var playJob: Job? = null

    @Volatile
    var isPlaying: Boolean = false
        private set

    @Volatile
    var currentWaveform: SignalWaveform = SignalWaveform.SINE

    @Volatile
    var currentFrequencyHz: Double = 1000.0

    @Volatile
    var currentGainDbfs: Double = -18.0

    fun start(
        scope: CoroutineScope,
        waveform: SignalWaveform,
        frequencyHz: Double,
        gainDbfs: Double
    ) {
        currentWaveform = waveform
        currentFrequencyHz = frequencyHz
        currentGainDbfs = gainDbfs
        if (isPlaying) return
        synth.reset()
        isPlaying = true

        playJob = scope.launch(Dispatchers.Default) {
            val minBufBytes = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT
            ).coerceAtLeast(4096)

            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBufBytes * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull()

            if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                isPlaying = false
                track?.release()
                return@launch
            }

            val chunk = FloatArray(1024)
            try {
                track.play()
                while (isActive && isPlaying) {
                    synth.fillBuffer(
                        buffer = chunk,
                        waveform = currentWaveform,
                        frequencyHz = currentFrequencyHz,
                        gainDbfs = currentGainDbfs
                    )
                    track.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING)
                }
            } finally {
                isPlaying = false
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }
    }

    fun updateParameters(waveform: SignalWaveform, frequencyHz: Double, gainDbfs: Double) {
        currentWaveform = waveform
        currentFrequencyHz = frequencyHz
        currentGainDbfs = gainDbfs
    }

    /**
     * Plays a one-shot probe burst synchronously on a background thread for Acoustic Loopback Latency testing.
     */
    fun playProbeBurstOnce(probe: FloatArray) {
        val minBufBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(probe.size * 4)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return

        try {
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track.play()
                track.write(probe, 0, probe.size, AudioTrack.WRITE_BLOCKING)
                // Brief silence pad so buffer flushes cleanly
                track.write(FloatArray(1024), 0, 1024, AudioTrack.WRITE_BLOCKING)
            }
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    fun stop() {
        isPlaying = false
        playJob?.cancel()
        playJob = null
    }
}

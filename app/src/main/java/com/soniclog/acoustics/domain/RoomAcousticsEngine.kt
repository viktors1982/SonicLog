package com.soniclog.acoustics.domain

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sqrt

enum class RoomModeType {
    AXIAL,
    TANGENTIAL,
    OBLIQUE
}

data class RoomMode(
    val p: Int,
    val q: Int,
    val r: Int,
    val frequencyHz: Double,
    val type: RoomModeType
) {
    val notation: String get() = "($p,$q,$r)"
}

data class RoomReverbSimResult(
    val volumeM3: Double,
    val totalSurfaceAreaM2: Double,
    val totalAbsorptionSabins: Double,
    val averageAlpha: Double,
    val sabineRt60Sec: Double,
    val eyringRt60Sec: Double,
    val schroederFreqHz: Double,
    val boltRatioOk: Boolean
)

data class EdcPoint(
    val timeSec: Double,
    val levelDb: Double
)

data class Rt60AnalysisResult(
    val valid: Boolean,
    val edtSec: Double,
    val t20Sec: Double,
    val t30Sec: Double,
    val snrDb: Double,
    val edcCurve: List<EdcPoint>,
    val note: String
)

/**
 * ISO 3382 Room Acoustics Engine:
 * - Impulse/clap capture + Schroeder backward energy integration (EDT, T20, T30 RT60, SNR, EDC curve).
 * - Rectangular Room Mode Calculator (20–300 Hz Axial / Tangential / Oblique + Schroeder frequency).
 * - Sabine & Eyring Reverberation Panel Simulator.
 */
object RoomAcousticsEngine {

    const val SPEED_OF_SOUND_M_S = 343.0

    /**
     * Computes ISO 3382 EDT, T20, T30 (RT60), and Schroeder Energy Decay Curve (EDC) from an impulse/clap buffer.
     * Applies tail noise-floor estimation and truncation to avoid artificial RT60 inflation from background noise.
     */
    fun analyzeImpulseRt60(
        samples: FloatArray,
        sampleRate: Int = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE
    ): Rt60AnalysisResult {
        if (samples.size < sampleRate / 4 || sampleRate <= 0) {
            return Rt60AnalysisResult(false, 0.0, 0.0, 0.0, 0.0, emptyList(), "Impulse buffer too short (<250 ms)")
        }

        // 1. Locate direct-sound impulse peak
        var peakIdx = 0
        var peakAbs = 0.0
        for (i in samples.indices) {
            val a = abs(samples[i].toDouble())
            if (a.isFinite() && a > peakAbs) {
                peakAbs = a
                peakIdx = i
            }
        }
        if (peakAbs < 1e-4) {
            return Rt60AnalysisResult(false, 0.0, 0.0, 0.0, 0.0, emptyList(), "No audible impulse peak detected")
        }

        val tailLen = samples.size - peakIdx
        if (tailLen < sampleRate / 5) {
            return Rt60AnalysisResult(false, 0.0, 0.0, 0.0, 0.0, emptyList(), "Insufficient decay tail after impulse")
        }

        // 2. Estimate steady noise floor from final 10% of recording
        val noiseWindow = (tailLen / 10).coerceIn(64, tailLen / 2)
        val noiseStart = samples.size - noiseWindow
        var noiseSqSum = 0.0
        for (i in noiseStart until samples.size) {
            val v = samples[i].toDouble()
            if (v.isFinite()) noiseSqSum += v * v
        }
        val noiseMeanSq = noiseSqSum / noiseWindow.toDouble()
        val peakMeanSqWindow = (sampleRate / 200).coerceIn(16, tailLen / 4) // 5 ms peak energy window
        var peakSqSum = 0.0
        for (i in peakIdx until (peakIdx + peakMeanSqWindow).coerceAtMost(samples.size)) {
            val v = samples[i].toDouble()
            if (v.isFinite()) peakSqSum += v * v
        }
        val peakMeanSq = (peakSqSum / peakMeanSqWindow.toDouble()).coerceAtLeast(1e-12)
        val snrDb = (10.0 * log10(peakMeanSq / noiseMeanSq.coerceAtLeast(1e-14))).coerceIn(0.0, 120.0)

        // 3. Noise-compensated squared impulse tail & truncation index (Lundeby-inspired cutoff)
        // Subtract noise floor power only when SNR is modest (<60 dB) and truncate once 20 ms moving energy hits floor
        val blockSize = (sampleRate / 50).coerceAtLeast(32) // 20 ms blocks
        var truncateLen = tailLen
        if (noiseMeanSq > 1e-11 && snrDb < 70.0) {
            val noiseGate = noiseMeanSq * 1.8
            var consecutiveFloor = 0
            var offset = blockSize
            while (offset + blockSize <= tailLen) {
                var blkSum = 0.0
                for (j in 0 until blockSize) {
                    val v = samples[peakIdx + offset + j].toDouble()
                    if (v.isFinite()) blkSum += v * v
                }
                if (blkSum / blockSize <= noiseGate) {
                    consecutiveFloor++
                    if (consecutiveFloor >= 2) {
                        truncateLen = (offset + blockSize).coerceAtLeast(sampleRate / 10)
                        break
                    }
                } else {
                    consecutiveFloor = 0
                }
                offset += blockSize
            }
        }

        // 4. Schroeder backward integration: E[k] = sum_{m=k}^{N-1} h^2[m]
        val edcEnergy = DoubleArray(truncateLen)
        var runningEnergy = 0.0
        val subtractNoise = if (snrDb < 65.0) noiseMeanSq * 0.85 else 0.0
        for (k in (truncateLen - 1) downTo 0) {
            val v = samples[peakIdx + k].toDouble()
            val sq = if (v.isFinite()) (v * v - subtractNoise).coerceAtLeast(0.0) else 0.0
            runningEnergy += sq
            edcEnergy[k] = runningEnergy
        }
        val totalEnergy = edcEnergy[0].coerceAtLeast(1e-15)

        val edcDb = DoubleArray(truncateLen) { k ->
            10.0 * log10((edcEnergy[k] / totalEnergy).coerceAtLeast(1e-12))
        }

        // 5. Linear regressions per ISO 3382-1:
        // EDT: 0 to -10 dB, T20: -5 to -25 dB, T30: -5 to -35 dB -> extrapolated to -60 dB
        val edt = regressRt60(edcDb, sampleRate, upperDb = 0.0, lowerDb = -10.0)
        val t20 = regressRt60(edcDb, sampleRate, upperDb = -5.0, lowerDb = -25.0)
        val t30 = regressRt60(edcDb, sampleRate, upperDb = -5.0, lowerDb = -35.0)

        // Downsample EDC to ~80 clean points for Compose Canvas visualization
        val pointsCount = 80
        val edcCurve = ArrayList<EdcPoint>(pointsCount)
        val maxPlotIdx = edcDb.indexOfFirst { it <= -60.0 }.takeIf { it > 10 } ?: (truncateLen - 1)
        for (i in 0 until pointsCount) {
            val idx = ((i.toDouble() / (pointsCount - 1)) * maxPlotIdx).toInt().coerceIn(0, truncateLen - 1)
            edcCurve += EdcPoint(
                timeSec = idx.toDouble() / sampleRate.toDouble(),
                levelDb = edcDb[idx].coerceIn(-65.0, 0.0)
            )
        }

        val bestRt = when {
            t30 > 0.0 -> t30
            t20 > 0.0 -> t20
            else -> edt
        }
        val note = when {
            bestRt <= 0.0 -> "Decay range too small (increase clap SNR)"
            snrDb < 25.0 -> "Low SNR (${String.format(java.util.Locale.US, "%.1f", snrDb)} dB) — T30 may be limited"
            snrDb < 35.0 -> "Moderate SNR — T20 reliable, T30 borderline"
            else -> "ISO 3382 high-SNR decay verified"
        }

        return Rt60AnalysisResult(
            valid = bestRt > 0.0,
            edtSec = edt.coerceAtLeast(0.0),
            t20Sec = t20.coerceAtLeast(0.0),
            t30Sec = t30.coerceAtLeast(0.0),
            snrDb = snrDb,
            edcCurve = edcCurve,
            note = note
        )
    }

    private fun regressRt60(
        edcDb: DoubleArray,
        sampleRate: Int,
        upperDb: Double,
        lowerDb: Double
    ): Double {
        val startIdx = edcDb.indexOfFirst { it <= upperDb }
        if (startIdx < 0) return 0.0
        val endIdx = edcDb.indexOfFirst { it <= lowerDb }
        if (endIdx <= startIdx + 4) return 0.0

        // Downsample regression step for speed on long tails while keeping >=200 points
        val span = endIdx - startIdx
        val step = (span / 400).coerceAtLeast(1)

        var n = 0
        var sumT = 0.0
        var sumY = 0.0
        var sumTT = 0.0
        var sumTY = 0.0
        var idx = startIdx
        while (idx <= endIdx) {
            val t = idx.toDouble() / sampleRate.toDouble()
            val y = edcDb[idx]
            sumT += t
            sumY += y
            sumTT += t * t
            sumTY += t * y
            n++
            idx += step
        }
        if (n < 3) return 0.0
        val denom = n * sumTT - sumT * sumT
        if (abs(denom) < 1e-15) return 0.0
        val slopeDbPerSec = (n * sumTY - sumT * sumY) / denom
        if (slopeDbPerSec >= -1e-4) return 0.0
        return (-60.0 / slopeDbPerSec).coerceIn(0.02, 15.0)
    }

    /**
     * Rectangular Room Mode Calculator (20–300 Hz).
     * f_{p,q,r} = (c / 2) * sqrt((p/L)^2 + (q/W)^2 + (r/H)^2)
     */
    fun calculateRoomModes(
        lengthM: Double,
        widthM: Double,
        heightM: Double,
        minFreqHz: Double = 20.0,
        maxFreqHz: Double = 300.0,
        speedOfSound: Double = SPEED_OF_SOUND_M_S
    ): List<RoomMode> {
        if (!lengthM.isFinite() || !widthM.isFinite() || !heightM.isFinite() ||
            !minFreqHz.isFinite() || !maxFreqHz.isFinite() || !speedOfSound.isFinite() ||
            lengthM <= 0.5 || widthM <= 0.5 || heightM <= 0.5 ||
            speedOfSound <= 10.0 || maxFreqHz <= minFreqHz
        ) {
            return emptyList()
        }

        val maxTerm = ((2.0 * maxFreqHz) / speedOfSound).let { it * it }
        val maxP = ((2.0 * maxFreqHz * lengthM) / speedOfSound).toInt().coerceIn(1, 60)
        val maxQ = ((2.0 * maxFreqHz * widthM) / speedOfSound).toInt().coerceIn(1, 60)
        val maxR = ((2.0 * maxFreqHz * heightM) / speedOfSound).toInt().coerceIn(1, 60)

        val modes = mutableListOf<RoomMode>()
        for (p in 0..maxP) {
            val pTerm = (p / lengthM) * (p / lengthM)
            if (pTerm > maxTerm) break
            for (q in 0..maxQ) {
                val pqTerm = pTerm + (q / widthM) * (q / widthM)
                if (pqTerm > maxTerm) break
                for (r in 0..maxR) {
                    if (p == 0 && q == 0 && r == 0) continue
                    val sumTerm = pqTerm + (r / heightM) * (r / heightM)
                    if (sumTerm > maxTerm) break
                    val freq = (speedOfSound / 2.0) * sqrt(sumTerm)
                    if (freq in minFreqHz..maxFreqHz) {
                        val nonZero = (if (p > 0) 1 else 0) + (if (q > 0) 1 else 0) + (if (r > 0) 1 else 0)
                        val type = when (nonZero) {
                            1 -> RoomModeType.AXIAL
                            2 -> RoomModeType.TANGENTIAL
                            else -> RoomModeType.OBLIQUE
                        }
                        modes += RoomMode(p, q, r, freq, type)
                    }
                }
            }
        }
        return modes.sortedBy { it.frequencyHz }
    }

    /**
     * Sabine & Eyring Reverberation Panel Simulator.
     * Models a rectangular room with base wall/floor/ceiling absorption plus optional broadband acoustic panels.
     */
    fun simulateReverberation(
        lengthM: Double,
        widthM: Double,
        heightM: Double,
        baseWallAlpha: Double = 0.08,
        floorAlpha: Double = 0.15,
        ceilingAlpha: Double = 0.10,
        panelCount: Int = 0,
        panelAreaM2: Double = 0.72, // standard 120×60 cm broadband panel
        panelAlpha: Double = 0.85
    ): RoomReverbSimResult {
        val l = (if (lengthM.isFinite()) lengthM else 5.0).coerceIn(1.0, 50.0)
        val w = (if (widthM.isFinite()) widthM else 4.0).coerceIn(1.0, 50.0)
        val h = (if (heightM.isFinite()) heightM else 2.7).coerceIn(1.5, 20.0)
        val safeWallAlpha = (if (baseWallAlpha.isFinite()) baseWallAlpha else 0.08).coerceIn(0.01, 0.99)
        val safeFloorAlpha = (if (floorAlpha.isFinite()) floorAlpha else 0.15).coerceIn(0.01, 0.99)
        val safeCeilingAlpha = (if (ceilingAlpha.isFinite()) ceilingAlpha else 0.10).coerceIn(0.01, 0.99)
        val safePanelArea = (if (panelAreaM2.isFinite()) panelAreaM2 else 0.72).coerceAtLeast(0.0)
        val safePanelAlpha = (if (panelAlpha.isFinite()) panelAlpha else 0.85).coerceIn(0.01, 0.99)

        val volume = l * w * h
        val floorArea = l * w
        val ceilingArea = l * w
        val wallArea = 2.0 * (l + w) * h
        val totalArea = floorArea + ceilingArea + wallArea

        val panelsTotalArea = (panelCount.coerceAtLeast(0) * safePanelArea)
            .coerceAtMost(wallArea * 0.85)
        val bareWallArea = (wallArea - panelsTotalArea).coerceAtLeast(0.0)

        val totalAbsorption = (
            floorArea * safeFloorAlpha +
                ceilingArea * safeCeilingAlpha +
                bareWallArea * safeWallAlpha +
                panelsTotalArea * safePanelAlpha
            ).coerceAtLeast(0.05)

        val avgAlpha = (totalAbsorption / totalArea).coerceIn(0.01, 0.98)
        val sabine = (0.161 * volume) / totalAbsorption
        val eyring = (0.161 * volume) / (-totalArea * ln(1.0 - avgAlpha))
        val schroeder = 2000.0 * sqrt(eyring / volume)

        // Classic Bolt / Sepmeyer room ratio check (H = 1.0 reference)
        val dims = listOf(l, w, h).sorted()
        val rW = dims[1] / dims[0]
        val rL = dims[2] / dims[0]
        val boltOk = rW in 1.15..1.90 && rL in 1.35..2.80 && abs(rL - rW) > 0.12

        return RoomReverbSimResult(
            volumeM3 = volume,
            totalSurfaceAreaM2 = totalArea,
            totalAbsorptionSabins = totalAbsorption,
            averageAlpha = avgAlpha,
            sabineRt60Sec = sabine,
            eyringRt60Sec = eyring,
            schroederFreqHz = schroeder,
            boltRatioOk = boltOk
        )
    }

    /**
     * Generates a synthetic exponentially decaying room impulse response with target [targetRt60Sec]
     * for unit testing & built-in Acoustic Demo Simulator.
     */
    fun synthesizeSyntheticImpulse(
        targetRt60Sec: Double = 0.65,
        sampleRate: Int = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE,
        durationSec: Double = 2.0,
        noiseFloorAmplitude: Double = 0.0005,
        seed: Long = 42L
    ): FloatArray {
        val total = (durationSec * sampleRate).toInt().coerceAtLeast(sampleRate / 2)
        val out = FloatArray(total)
        val rng = java.util.Random(seed)
        val preDelay = (sampleRate * 0.05).toInt() // 50 ms pre-silence
        // Amplitude envelope exp(-t / tau_a) where 20*log10(exp(-RT60 / tau_a)) = -60 => RT60 / tau_a = 3 * ln(10) = 6.907755
        val decayRate = 6.907755278982137 / targetRt60Sec.coerceAtLeast(0.05)

        for (i in 0 until total) {
            val noise = (rng.nextGaussian() * noiseFloorAmplitude).toFloat()
            if (i < preDelay) {
                out[i] = noise
            } else {
                val t = (i - preDelay).toDouble() / sampleRate.toDouble()
                val env = kotlin.math.exp(-decayRate * t)
                val carrier = if (i == preDelay) 1.0 else rng.nextGaussian() * 0.55
                out[i] = ((carrier * env + noise).coerceIn(-1.0, 1.0)).toFloat()
            }
        }
        return out
    }
}

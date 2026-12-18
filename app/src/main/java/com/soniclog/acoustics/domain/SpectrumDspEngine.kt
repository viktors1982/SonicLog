package com.soniclog.acoustics.domain

import com.soniclog.acoustics.data.model.WindowFunction
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class UltrasonicReport(
    val detected: Boolean,
    val peakFreqHz: Double,
    val peakDb: Double,
    val floorDb: Double,
    val prominenceDb: Double,
    val classification: String
)

data class RpmTachometerReport(
    val dominantFreqHz: Double,
    val dominantDb: Double,
    val bladeCount: Int,
    val estimatedRpm: Double,
    val mainsHumDetectedHz: Int?, // 50, 60, or null
    val mainsHumDb: Double
)

data class PitchTunerReport(
    val detected: Boolean,
    val fundamentalHz: Double,
    val noteName: String,
    val midiNote: Int,
    val centsDeviation: Double, // -50.0 .. +50.0
    val confidence: Double      // 0.0 .. 1.0
)

data class SpectrumAnalysisResult(
    val sampleRate: Int,
    val fftSize: Int,
    val binWidthHz: Double,
    val magnitudeDb: FloatArray,         // length = fftSize / 2 + 1 (dB SPL)
    val thirdOctaveBandsDb: FloatArray,  // length = 30 (25 Hz .. 20 kHz)
    val peakFreqHz: Double,
    val peakDb: Double,
    val ultrasonic: UltrasonicReport,
    val rpm: RpmTachometerReport,
    val pitch: PitchTunerReport
)

/**
 * Pure-Kotlin FFT Spectrum, ISO 266 30-Band 1/3-Octave RTA, 16-22 kHz Ultrasonic / Coil-Whine Detector,
 * Acoustic RPM & Mains-Hum Tachometer, and YIN Fundamental Pitch & Instrument Tuner.
 */
object SpectrumDspEngine {

    /**
     * Exact ISO 266 nominal 1/3-octave center frequencies (30 bands: 25 Hz .. 20 kHz).
     */
    val ISO_THIRD_OCTAVE_CENTERS_HZ: DoubleArray = doubleArrayOf(
        25.0, 31.5, 40.0, 50.0, 63.0, 80.0, 100.0, 125.0, 160.0, 200.0,
        250.0, 315.0, 400.0, 500.0, 630.0, 800.0, 1000.0, 1250.0, 1600.0, 2000.0,
        2500.0, 3150.0, 4000.0, 5000.0, 6300.0, 8000.0, 10000.0, 12500.0, 16000.0, 20000.0
    )

    val ISO_THIRD_OCTAVE_LABELS: Array<String> = arrayOf(
        "25", "31.5", "40", "50", "63", "80", "100", "125", "160", "200",
        "250", "315", "400", "500", "630", "800", "1k", "1.25k", "1.6k", "2k",
        "2.5k", "3.15k", "4k", "5k", "6.3k", "8k", "10k", "12.5k", "16k", "20k"
    )

    private val NOTE_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private val THIRD_OCTAVE_HALF_FACTOR = 2.0.pow(1.0 / 6.0)

    /**
     * In-place iterative Cooley-Tukey Radix-2 FFT.
     * [real] and [imag] must have identical power-of-2 length >= 2.
     */
    fun fftInPlace(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        require(n >= 2 && (n and (n - 1)) == 0 && imag.size == n) {
            "FFT requires power-of-2 arrays of identical length (got ${real.size}, ${imag.size})"
        }

        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        // Butterfly stages
        var len = 2
        while (len <= n) {
            val halfLen = len shr 1
            val angleStep = -2.0 * PI / len.toDouble()
            val wLenRe = cos(angleStep)
            val wLenIm = sin(angleStep)
            var i = 0
            while (i < n) {
                var wRe = 1.0
                var wIm = 0.0
                for (k in 0 until halfLen) {
                    val uIdx = i + k
                    val vIdx = uIdx + halfLen
                    val uRe = real[uIdx]
                    val uIm = imag[uIdx]
                    val vRe = real[vIdx] * wRe - imag[vIdx] * wIm
                    val vIm = real[vIdx] * wIm + imag[vIdx] * wRe

                    real[uIdx] = uRe + vRe
                    imag[uIdx] = uIm + vIm
                    real[vIdx] = uRe - vRe
                    imag[vIdx] = uIm - vIm

                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    fun windowCoefficients(size: Int, window: WindowFunction): DoubleArray {
        if (size <= 1) return DoubleArray(size) { 1.0 }
        val denom = (size - 1).toDouble()
        return when (window) {
            WindowFunction.HANN -> DoubleArray(size) { n ->
                0.5 * (1.0 - cos(2.0 * PI * n / denom))
            }
            WindowFunction.BLACKMAN_HARRIS -> DoubleArray(size) { n ->
                val p = 2.0 * PI * n / denom
                0.35875 - 0.48829 * cos(p) + 0.14128 * cos(2.0 * p) - 0.01168 * cos(3.0 * p)
            }
        }
    }

    /**
     * Full spectrum analysis: Windowed Radix-2 FFT -> dB SPL magnitude spectrum,
     * 30-band ISO 266 1/3-octave RTA (with optional .cal mic correction),
     * 16–22 kHz ultrasonic / coil-whine detector, acoustic RPM tachometer, and YIN pitch tuner.
     */
    fun analyze(
        samples: FloatArray,
        sampleRate: Int = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE,
        fftSize: Int = 4096,
        window: WindowFunction = WindowFunction.HANN,
        calibrationOffsetDb: Double = 0.0,
        calProfile: ParsedCalProfile? = null,
        rpmBladeCount: Int = 7
    ): SpectrumAnalysisResult {
        val validN = nextLowerPowerOfTwo(fftSize.coerceIn(512, 16384))
        val copyCount = minOf(samples.size, validN)
        val real = DoubleArray(validN)
        val imag = DoubleArray(validN)

        // Window strictly over the available copyCount samples before zero-padding to validN so
        // shorter inputs never suffer half-window discontinuity or -6 dB amplitude loss.
        var winSum = 0.0
        var winSqSum = 0.0
        if (copyCount > 0) {
            val win = windowCoefficients(copyCount, window)
            val startOffset = (samples.size - copyCount).coerceAtLeast(0)
            for (i in 0 until copyCount) {
                val w = win[i]
                winSum += w
                winSqSum += w * w
                val raw = samples[startOffset + i].toDouble()
                val s = if (raw.isFinite()) raw else 0.0
                real[i] = s * w
            }
        }

        fftInPlace(real, imag)

        val bins = validN / 2 + 1
        val binWidthHz = sampleRate.toDouble() / validN.toDouble()
        val calDb = if (calibrationOffsetDb.isFinite()) calibrationOffsetDb.coerceIn(-40.0, 40.0) else 0.0
        val refDb = SplAndDosimeterEngine.NOMINAL_FULL_SCALE_SPL_DB + calDb

        // Single-sided RMS magnitude spectrum (for sine of amplitude A, RMS = A / sqrt(2))
        val magDb = FloatArray(bins)
        val powerSingleSided = DoubleArray(bins)
        val coherentScale = 2.0 / (winSum.coerceAtLeast(1e-9) * sqrt(2.0))
        val enbwPowerNorm = 2.0 / (validN.toDouble() * winSqSum.coerceAtLeast(1e-9))

        var peakBin = 1
        var peakMagDb = -120.0

        for (k in 0 until bins) {
            val re = real[k]
            val im = imag[k]
            val magSq = re * re + im * im
            val isEdge = (k == 0 || k == bins - 1)
            val rmsTone = sqrt(magSq) * (if (isEdge) coherentScale * 0.5 else coherentScale)
            val db = (20.0 * log10(rmsTone.coerceAtLeast(1e-9)) + refDb).coerceIn(0.0, 150.0)
            magDb[k] = db.toFloat()

            // Parseval-consistent single-sided power per bin (for 1/3-octave energy integration)
            powerSingleSided[k] = magSq * (if (isEdge) enbwPowerNorm * 0.5 else enbwPowerNorm)

            if (k >= 1 && db > peakMagDb) {
                peakMagDb = db
                peakBin = k
            }
        }

        val refinedPeakFreq = parabolicPeakFreq(magDb, peakBin, binWidthHz)

        // ISO 266 30-band 1/3-Octave RTA with fractional bin overlap + optional .cal correction
        val thirdOctave = computeThirdOctaveBands(
            powerSingleSided = powerSingleSided,
            binWidthHz = binWidthHz,
            refDb = refDb,
            calProfile = calProfile
        )

        val ultrasonic = detectUltrasonic(
            magDb = magDb,
            binWidthHz = binWidthHz,
            nyquistHz = sampleRate * 0.5
        )

        val rpm = analyzeRpmAndMainsHum(
            magDb = magDb,
            binWidthHz = binWidthHz,
            bladeCount = rpmBladeCount.coerceIn(1, 24)
        )

        // YIN fundamental pitch on up to 2048 recent samples
        val yinSlice = if (samples.size > 2048) {
            samples.copyOfRange(samples.size - 2048, samples.size)
        } else {
            samples
        }
        val pitch = detectPitchYin(yinSlice, sampleRate)

        return SpectrumAnalysisResult(
            sampleRate = sampleRate,
            fftSize = validN,
            binWidthHz = binWidthHz,
            magnitudeDb = magDb,
            thirdOctaveBandsDb = thirdOctave,
            peakFreqHz = refinedPeakFreq,
            peakDb = peakMagDb,
            ultrasonic = ultrasonic,
            rpm = rpm,
            pitch = pitch
        )
    }

    private fun computeThirdOctaveBands(
        powerSingleSided: DoubleArray,
        binWidthHz: Double,
        refDb: Double,
        calProfile: ParsedCalProfile?
    ): FloatArray {
        val bands = FloatArray(ISO_THIRD_OCTAVE_CENTERS_HZ.size)
        val maxBin = powerSingleSided.lastIndex
        for (b in ISO_THIRD_OCTAVE_CENTERS_HZ.indices) {
            val fc = ISO_THIRD_OCTAVE_CENTERS_HZ[b]
            val fLo = fc / THIRD_OCTAVE_HALF_FACTOR
            val fHi = fc * THIRD_OCTAVE_HALF_FACTOR

            val kStart = (fLo / binWidthHz - 0.5).toInt().coerceIn(1, maxBin)
            val kEnd = (fHi / binWidthHz + 0.5).toInt().coerceIn(kStart, maxBin)

            var bandPower = 0.0
            for (k in kStart..kEnd) {
                val binLo = (k - 0.5) * binWidthHz
                val binHi = (k + 0.5) * binWidthHz
                val overlapLo = maxOf(binLo, fLo)
                val overlapHi = minOf(binHi, fHi)
                if (overlapHi > overlapLo) {
                    val frac = ((overlapHi - overlapLo) / binWidthHz).coerceIn(0.0, 1.0)
                    bandPower += powerSingleSided[k] * frac
                }
            }
            val calCorr = calProfile?.correctionDbAt(fc) ?: 0.0
            val bandDb = (10.0 * log10(bandPower.coerceAtLeast(1e-12)) + refDb + calCorr).coerceIn(0.0, 150.0)
            bands[b] = bandDb.toFloat()
        }
        return bands
    }

    /**
     * Detects 16–22 kHz ultrasonic tones, coil whine, or switching PSU harmonics.
     */
    fun detectUltrasonic(
        magDb: FloatArray,
        binWidthHz: Double,
        nyquistHz: Double,
        prominenceThresholdDb: Double = 12.0
    ): UltrasonicReport {
        val loHz = 16000.0
        val hiHz = minOf(22000.0, nyquistHz - 200.0)
        if (hiHz <= loHz || binWidthHz <= 0.0 || magDb.size < 4) {
            return UltrasonicReport(false, 0.0, 0.0, 0.0, 0.0, "N/A")
        }
        val kStart = (loHz / binWidthHz).toInt().coerceIn(1, magDb.lastIndex - 1)
        val kEnd = (hiHz / binWidthHz).toInt().coerceIn(kStart, magDb.lastIndex - 1)

        val vals = ArrayList<Double>(kEnd - kStart + 1)
        var peakBin = kStart
        var peakDb = -120.0
        for (k in kStart..kEnd) {
            val v = magDb[k].toDouble()
            vals += v
            if (v > peakDb) {
                peakDb = v
                peakBin = k
            }
        }
        vals.sort()
        val floorDb = if (vals.isNotEmpty()) vals[vals.size / 2] else 0.0
        val prominence = (peakDb - floorDb).coerceAtLeast(0.0)
        val peakFreq = parabolicPeakFreq(magDb, peakBin, binWidthHz)
        val detected = prominence >= prominenceThresholdDb && peakDb >= 25.0

        val classification = when {
            !detected -> "Quiet"
            peakFreq in 15500.0..17500.0 -> "Display / Inverter Whine"
            peakFreq in 17500.0..20500.0 -> "Coil Whine / Switching PSU"
            else -> "Ultrasonic Beacon / Pest Repeller"
        }

        return UltrasonicReport(
            detected = detected,
            peakFreqHz = peakFreq,
            peakDb = peakDb,
            floorDb = floorDb,
            prominenceDb = prominence,
            classification = classification
        )
    }

    /**
     * Acoustic RPM tachometer & 50/60 Hz AC mains hum analyzer.
     */
    fun analyzeRpmAndMainsHum(
        magDb: FloatArray,
        binWidthHz: Double,
        bladeCount: Int = 7
    ): RpmTachometerReport {
        if (magDb.size < 8 || binWidthHz <= 0.0) {
            return RpmTachometerReport(0.0, 0.0, bladeCount, 0.0, null, 0.0)
        }
        val kLo = (15.0 / binWidthHz).toInt().coerceIn(1, magDb.lastIndex - 1)
        val kHi = (1000.0 / binWidthHz).toInt().coerceIn(kLo, magDb.lastIndex - 1)

        var domBin = kLo
        var domDb = -120.0
        for (k in kLo..kHi) {
            val v = magDb[k].toDouble()
            if (v > domDb) {
                domDb = v
                domBin = k
            }
        }
        val domFreq = parabolicPeakFreq(magDb, domBin, binWidthHz)
        val safeBlades = bladeCount.coerceAtLeast(1)
        val rpm = (domFreq * 60.0) / safeBlades.toDouble()

        fun localPeakAround(targetHz: Double): Triple<Double, Double, Double> {
            val center = (targetHz / binWidthHz).roundToInt().coerceIn(2, magDb.lastIndex - 2)
            var bestBin = center
            var peak = magDb[center].toDouble()
            for (b in (center - 1)..(center + 1)) {
                val v = magDb[b].toDouble()
                if (v > peak) {
                    peak = v
                    bestBin = b
                }
            }
            val refinedFreq = parabolicPeakFreq(magDb, bestBin, binWidthHz)
            val surround = listOf(
                magDb[(bestBin - 4).coerceAtLeast(1)].toDouble(),
                magDb[(bestBin - 3).coerceAtLeast(1)].toDouble(),
                magDb[(bestBin + 3).coerceAtMost(magDb.lastIndex)].toDouble(),
                magDb[(bestBin + 4).coerceAtMost(magDb.lastIndex)].toDouble()
            ).sorted()
            val floor = surround[surround.size / 2]
            return Triple(peak, peak - floor, refinedFreq)
        }

        val (p50, prom50, f50) = localPeakAround(50.0)
        val (p60, prom60, f60) = localPeakAround(60.0)
        val is50 = abs(f50 - 50.0) <= 2.2 && prom50 >= 10.0 && p50 >= 30.0
        val is60 = abs(f60 - 60.0) <= 2.2 && prom60 >= 10.0 && p60 >= 30.0
        val humHz = when {
            is50 && (!is60 || p50 >= p60) -> 50
            is60 -> 60
            else -> null
        }
        val humDb = when (humHz) {
            50 -> p50
            60 -> p60
            else -> maxOf(p50, p60)
        }

        return RpmTachometerReport(
            dominantFreqHz = domFreq,
            dominantDb = domDb,
            bladeCount = safeBlades,
            estimatedRpm = rpm,
            mainsHumDetectedHz = humHz,
            mainsHumDb = humDb
        )
    }

    /**
     * YIN Fundamental Pitch & Instrument Tuner (de Cheveigné & Kawahara, 2002).
     * Uses exact O(N log N) FFT cross-correlation + prefix-sum energies for real-time mobile speed.
     * Accurate across 50 Hz .. 2000 Hz with parabolic lag interpolation.
     */
    fun detectPitchYin(
        samples: FloatArray,
        sampleRate: Int = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE,
        minFreqHz: Double = 50.0,
        maxFreqHz: Double = 2000.0,
        threshold: Double = 0.15
    ): PitchTunerReport {
        val n = samples.size
        if (n < 256 || sampleRate <= 0) {
            return PitchTunerReport(false, 0.0, "--", 0, 0.0, 0.0)
        }

        // Sanitize all samples upfront (guarding against NaN/Inf) and gate silence / noise floor
        val clean = DoubleArray(n)
        var sumSq = 0.0
        for (i in 0 until n) {
            val raw = samples[i].toDouble()
            val s = if (raw.isFinite()) raw else 0.0
            clean[i] = s
            sumSq += s * s
        }
        val rms = sqrt(sumSq / n)
        if (rms < 1e-4) {
            return PitchTunerReport(false, 0.0, "--", 0, 0.0, 0.0)
        }

        val maxTau = minOf((sampleRate / minFreqHz).toInt(), n / 2 - 1)
        val minTau = (sampleRate / maxFreqHz).toInt().coerceAtLeast(2)
        if (maxTau <= minTau + 2) {
            return PitchTunerReport(false, 0.0, "--", 0, 0.0, 0.0)
        }

        val halfWindow = n - maxTau

        // Prefix sums of squared signal for O(1) window energy lookup
        val prefixSq = DoubleArray(n + 1)
        for (i in 0 until n) {
            prefixSq[i + 1] = prefixSq[i] + clean[i] * clean[i]
        }
        val e0 = prefixSq[halfWindow]

        // Exact cross-correlation r[tau] = sum_{j=0}^{halfWindow-1} clean[j] * clean[j + tau] via Radix-2 FFT
        val fftLen = nextHigherPowerOfTwo(n + maxTau)
        val aRe = DoubleArray(fftLen)
        val aIm = DoubleArray(fftLen)
        val bRe = DoubleArray(fftLen)
        val bIm = DoubleArray(fftLen)
        for (j in 0 until halfWindow) aRe[j] = clean[j]
        for (j in 0 until n) bRe[j] = clean[j]

        fftInPlace(aRe, aIm)
        fftInPlace(bRe, bIm)

        // Compute conj(A) * B, then conjugate before forward FFT to evaluate IFFT(conj(A) * B)
        for (k in 0 until fftLen) {
            val cRe = aRe[k] * bRe[k] + aIm[k] * bIm[k]
            val cIm = aRe[k] * bIm[k] - aIm[k] * bRe[k]
            aRe[k] = cRe
            aIm[k] = -cIm
        }
        fftInPlace(aRe, aIm)

        val invFftLen = 1.0 / fftLen.toDouble()
        val diff = DoubleArray(maxTau + 1)
        for (tau in 1..maxTau) {
            val eTau = prefixSq[tau + halfWindow] - prefixSq[tau]
            val cross = aRe[tau] * invFftLen
            diff[tau] = (e0 + eTau - 2.0 * cross).coerceAtLeast(0.0)
        }

        // Cumulative mean normalized difference function (CMNDF)
        val cmndf = DoubleArray(maxTau + 1)
        cmndf[0] = 1.0
        var runningSum = 0.0
        for (tau in 1..maxTau) {
            runningSum += diff[tau]
            cmndf[tau] = if (runningSum > 1e-18) diff[tau] * tau / runningSum else 1.0
        }

        // Step 4: Find first local minimum below threshold
        var tauEstimate = -1
        var tau = minTau
        while (tau <= maxTau) {
            if (cmndf[tau] < threshold) {
                while (tau + 1 <= maxTau && cmndf[tau + 1] < cmndf[tau]) {
                    tau++
                }
                tauEstimate = tau
                break
            }
            tau++
        }

        if (tauEstimate == -1) {
            // Fallback: check global minimum if moderately periodic
            var bestTau = minTau
            var bestVal = cmndf[minTau]
            for (t in (minTau + 1)..maxTau) {
                if (cmndf[t] < bestVal) {
                    bestVal = cmndf[t]
                    bestTau = t
                }
            }
            if (bestVal > 0.30) {
                return PitchTunerReport(false, 0.0, "--", 0, 0.0, (1.0 - bestVal).coerceIn(0.0, 1.0))
            }
            tauEstimate = bestTau
        }

        // Step 5: Parabolic interpolation around tauEstimate (minimum of parabola through (-1,s0),(0,s1),(+1,s2))
        val refinedTau = if (tauEstimate in 1 until maxTau) {
            val s0 = cmndf[tauEstimate - 1]
            val s1 = cmndf[tauEstimate]
            val s2 = cmndf[tauEstimate + 1]
            val denom = 2.0 * (s0 + s2 - 2.0 * s1)
            if (abs(denom) > 1e-12) {
                tauEstimate + ((s0 - s2) / denom).coerceIn(-0.5, 0.5)
            } else {
                tauEstimate.toDouble()
            }
        } else {
            tauEstimate.toDouble()
        }

        val freqHz = sampleRate.toDouble() / refinedTau.coerceAtLeast(1.0)
        val confidence = (1.0 - cmndf[tauEstimate]).coerceIn(0.0, 1.0)
        val (noteName, midi, cents) = frequencyToMusicalNote(freqHz)

        return PitchTunerReport(
            detected = true,
            fundamentalHz = freqHz,
            noteName = noteName,
            midiNote = midi,
            centsDeviation = cents,
            confidence = confidence
        )
    }

    fun frequencyToMusicalNote(freqHz: Double, a4RefHz: Double = 440.0): Triple<String, Int, Double> {
        if (freqHz <= 0.0 || !freqHz.isFinite()) return Triple("--", 0, 0.0)
        val exactMidi = 69.0 + 12.0 * (ln(freqHz / a4RefHz) / ln(2.0))
        val nearestMidi = exactMidi.roundToInt()
        val cents = ((exactMidi - nearestMidi) * 100.0).coerceIn(-50.0, 50.0)
        val noteIndex = ((nearestMidi % 12) + 12) % 12
        val octave = (nearestMidi / 12) - 1
        return Triple("${NOTE_NAMES[noteIndex]}$octave", nearestMidi, cents)
    }

    private fun parabolicPeakFreq(magDb: FloatArray, peakBin: Int, binWidthHz: Double): Double {
        if (peakBin <= 0 || peakBin >= magDb.lastIndex) return peakBin * binWidthHz
        val alpha = magDb[peakBin - 1].toDouble()
        val beta = magDb[peakBin].toDouble()
        val gamma = magDb[peakBin + 1].toDouble()
        val denom = alpha - 2.0 * beta + gamma
        val delta = if (abs(denom) > 1e-9) {
            (0.5 * (alpha - gamma) / denom).coerceIn(-0.5, 0.5)
        } else 0.0
        return (peakBin + delta) * binWidthHz
    }

    private fun nextLowerPowerOfTwo(v: Int): Int {
        var p = 1
        while ((p shl 1) <= v) p = p shl 1
        return p
    }

    private fun nextHigherPowerOfTwo(v: Int): Int {
        var p = 1
        while (p < v) p = p shl 1
        return p
    }
}

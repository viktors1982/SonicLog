package com.soniclog.acoustics.domain

import kotlin.math.ln

data class CalPoint(
    val frequencyHz: Double,
    val offsetDb: Double,
    val phaseDeg: Double? = null
)

data class ParsedCalProfile(
    val name: String,
    val sensitivityOffsetDb: Double,
    val points: List<CalPoint>,
    val warnings: List<String> = emptyList()
) {
    val minFreqHz: Double get() = points.firstOrNull()?.frequencyHz ?: 0.0
    val maxFreqHz: Double get() = points.lastOrNull()?.frequencyHz ?: 0.0

    /**
     * Log-frequency linear interpolation of calibration correction (in dB) at [freqHz].
     * Clamps flat outside [minFreqHz, maxFreqHz]. Returns 0.0 if empty.
     */
    fun correctionDbAt(freqHz: Double): Double {
        if (points.isEmpty() || freqHz <= 0.0 || !freqHz.isFinite()) return 0.0
        if (freqHz <= points.first().frequencyHz) return points.first().offsetDb
        if (freqHz >= points.last().frequencyHz) return points.last().offsetDb

        var lo = 0
        var hi = points.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (points[mid].frequencyHz <= freqHz) lo = mid else hi = mid
        }
        val p0 = points[lo]
        val p1 = points[hi]
        val logF0 = ln(p0.frequencyHz)
        val logF1 = ln(p1.frequencyHz)
        val span = logF1 - logF0
        if (span <= 1e-12) return p0.offsetDb
        val t = ((ln(freqHz) - logF0) / span).coerceIn(0.0, 1.0)
        return p0.offsetDb + t * (p1.offsetDb - p0.offsetDb)
    }

    /**
     * Applies per-band calibration corrections to 1/3-octave band levels.
     */
    fun applyToBands(
        centerFreqsHz: DoubleArray,
        bandLevelsDb: DoubleArray
    ): DoubleArray {
        val n = minOf(centerFreqsHz.size, bandLevelsDb.size)
        return DoubleArray(n) { i ->
            bandLevelsDb[i] + correctionDbAt(centerFreqsHz[i])
        }
    }

    fun serializePointsCsv(): String =
        points.joinToString(";") { p ->
            String.format(java.util.Locale.US, "%.2f:%.3f", p.frequencyHz, p.offsetDb)
        }
}

/**
 * Pure-Kotlin measurement microphone .cal / .txt parser supporting Dayton Audio UMM-6,
 * MiniDSP UMIK-1 / UMIK-2, and standard REW 2-column / 3-column frequency-dB calibration tables.
 */
object CalFileParser {

    private val SENS_REGEX = Regex(
        """(?i)sens(?:itivity)?\s*factor\s*=\s*([+-]?\d+(?:\.\d+)?)\s*dB"""
    )
    private val SPLIT_REGEX = Regex("""[\s,;]+""")
    private const val MAX_INPUT_LINES = 50_000
    private const val MAX_STORED_POINTS = 1024

    fun parse(rawText: String, fallbackName: String = "USB-C Cal Profile"): ParsedCalProfile {
        val warnings = mutableListOf<String>()
        var sensOffset = 0.0
        var detectedName = fallbackName
        val rawPoints = mutableListOf<CalPoint>()

        // Strip UTF-8 BOM (\uFEFF) and normalize CRLF so Windows REW / UMIK-1 / UMM-6 files parse cleanly
        val cleanText = rawText.removePrefix("\uFEFF")
        cleanText.lineSequence().take(MAX_INPUT_LINES).forEachIndexed { idx, rawLine ->
            val line = rawLine.trimStart('\uFEFF').trim()
            if (line.isEmpty()) return@forEachIndexed

            // Parse optional UMIK-1 / UMM-6 header metadata
            val sensMatch = SENS_REGEX.find(line)
            if (sensMatch != null) {
                sensMatch.groupValues[1].toDoubleOrNull()?.let { v ->
                    if (v.isFinite() && v in -60.0..60.0) sensOffset = v
                }
            }
            if (line.startsWith("\"") || line.startsWith("*") || line.startsWith("#") || line.startsWith(";")) {
                val cleaned = line.trim('"', ' ').trimStart('*', '#', ';', ' ').trim()
                if (cleaned.contains("UMIK", ignoreCase = true) ||
                    cleaned.contains("UMM-6", ignoreCase = true) ||
                    cleaned.contains("Dayton", ignoreCase = true) ||
                    cleaned.contains("ECM8000", ignoreCase = true)
                ) {
                    detectedName = cleaned.take(72)
                }
                return@forEachIndexed
            }

            val tokens = line.split(SPLIT_REGEX).filter { it.isNotEmpty() }
            if (tokens.size < 2) return@forEachIndexed

            val f = tokens[0].toDoubleOrNull()
            val db = tokens[1].toDoubleOrNull()
            val phase = tokens.getOrNull(2)?.toDoubleOrNull()

            if (f == null || db == null) {
                // Skip non-numeric text headers cleanly
                return@forEachIndexed
            }
            if (!f.isFinite() || !db.isFinite() || f <= 0.0 || f > 100_000.0 || db !in -60.0..60.0) {
                warnings += "Skipped out-of-range point on line ${idx + 1}"
                return@forEachIndexed
            }
            rawPoints += CalPoint(
                frequencyHz = f,
                offsetDb = db,
                phaseDeg = phase?.takeIf { it.isFinite() }
            )
        }

        // Sort ascending by frequency and average duplicate frequency rows
        var merged = rawPoints
            .groupBy { kotlin.math.round(it.frequencyHz * 100.0) / 100.0 }
            .entries
            .sortedBy { it.key }
            .map { (freq, grp) ->
                val avgDb = grp.map { it.offsetDb }.average()
                val phases = grp.mapNotNull { it.phaseDeg }
                CalPoint(
                    frequencyHz = freq,
                    offsetDb = avgDb,
                    phaseDeg = if (phases.isNotEmpty()) phases.average() else null
                )
            }

        // Guard Room/CSV storage if an unusually dense table (>1024 points) is imported
        if (merged.size > MAX_STORED_POINTS) {
            val stride = (merged.size - 1).toDouble() / (MAX_STORED_POINTS - 1).toDouble()
            val sampled = ArrayList<CalPoint>(MAX_STORED_POINTS)
            for (i in 0 until MAX_STORED_POINTS) {
                val srcIdx = kotlin.math.round(i * stride).toInt().coerceIn(0, merged.lastIndex)
                sampled += merged[srcIdx]
            }
            merged = sampled.distinctBy { it.frequencyHz }
            warnings += "Downsampled dense table to ${merged.size} points"
        }

        if (merged.size < 2) {
            warnings += "Calibration table has fewer than 2 valid frequency-dB rows."
        }

        return ParsedCalProfile(
            name = detectedName,
            sensitivityOffsetDb = sensOffset,
            points = merged,
            warnings = warnings
        )
    }

    fun deserializePointsCsv(name: String, csv: String, sensitivityOffsetDb: Double = 0.0): ParsedCalProfile {
        if (csv.isBlank()) return ParsedCalProfile(name, sensitivityOffsetDb, emptyList())
        val pts = csv.split(';').mapNotNull { entry ->
            val parts = entry.split(':')
            if (parts.size < 2) return@mapNotNull null
            val f = parts[0].toDoubleOrNull() ?: return@mapNotNull null
            val db = parts[1].toDoubleOrNull() ?: return@mapNotNull null
            if (!f.isFinite() || !db.isFinite() || f <= 0.0) null else CalPoint(f, db)
        }.sortedBy { it.frequencyHz }
        return ParsedCalProfile(name = name, sensitivityOffsetDb = sensitivityOffsetDb, points = pts)
    }

    /**
     * Built-in realistic MiniDSP UMIK-1 0-degree reference curve for demonstration & offline verification.
     */
    fun builtInSampleUmik1CalText(): String = """
        "Sens Factor =-0.85dB, SERNO: 7081234 MiniDSP UMIK-1 (Sample Reference)"
        10.00   -2.40
        20.00   -0.95
        31.50   -0.35
        63.00   -0.10
        125.00   0.00
        250.00   0.05
        500.00   0.02
        1000.00  0.00
        2000.00  0.15
        4000.00  0.65
        6300.00  1.25
        8000.00  1.55
        10000.00 1.40
        12500.00 0.85
        16000.00 -0.45
        20000.00 -2.10
    """.trimIndent()
}

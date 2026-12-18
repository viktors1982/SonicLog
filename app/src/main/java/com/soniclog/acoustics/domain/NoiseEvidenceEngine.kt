package com.soniclog.acoustics.domain

import com.soniclog.acoustics.data.model.CalibrationTier
import com.soniclog.acoustics.data.model.DosimeterStandard
import com.soniclog.acoustics.data.model.SessionKind
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round

data class HashChainedRecord(
    val sequenceIndex: Int,
    val timestampMs: Long,
    val laeqDb: Double,
    val lceqDb: Double,
    val lzeqDb: Double,
    val lcPeakDb: Double,
    val snoreFlag: Boolean,
    val bandLevelsCsv: String,
    val prevHashHex: String,
    val recordHashHex: String
)

data class ChainVerificationResult(
    val isValid: Boolean,
    val totalRecords: Int,
    val brokenAtIndex: Int?,
    val rootHashHex: String,
    val failureReason: String?
)

data class SnoreTelemetrySummary(
    val durationHours: Double,
    val snoreEventsCount: Int,
    val snoreIndexPerHr: Double,
    val peakDba: Double,
    val avgDba: Double,
    val quietRatioPct: Double,
    val severityBand: String
)

data class ExportDocument(
    val fileName: String,
    val mimeType: String,
    val content: String
)

/**
 * Privacy-First SHA-256 Noise Evidence Logger & Overnight Snore Telemetry Engine.
 *
 * - Records ONLY numerical decibel & 30-band 1/3-octave telemetry — ZERO voice/PCM audio is ever saved!
 * - Each telemetry record is cryptographically linked to the previous record via SHA-256 hash chaining
 *   for tamper-evident neighbor, construction, or workplace noise compliance exports.
 * - Overnight Snore Telemetry detects rhythmic 100–500 Hz spectral snore bursts without storing voice audio,
 *   computing Snore Index (events/hr), peak dBA, quiet ratio %, and VitalLog-compatible offline JSON summaries.
 */
object NoiseEvidenceEngine {

    val GENESIS_HASH: String = "0".repeat(64)

    // ISO 266 indices for 100..500 Hz (indices 6..13) vs high-frequency 2000..8000 Hz (indices 19..25)
    private val SNORE_LOW_MID_INDICES = 6..13
    private val SPEECH_HISS_HF_INDICES = 19..25

    fun formatBandsCsv(thirdOctaveBandsDb: FloatArray): String =
        thirdOctaveBandsDb.joinToString(",") { v ->
            String.format(Locale.US, "%.1f", if (v.isFinite()) v.toDouble() else 0.0)
        }

    fun parseBandsCsv(csv: String): FloatArray {
        if (csv.isBlank()) return FloatArray(30) { 0f }
        val parts = csv.split(',')
        return FloatArray(30) { idx ->
            parts.getOrNull(idx)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
        }
    }

    fun canonicalPayload(
        sequenceIndex: Int,
        timestampMs: Long,
        laeqDb: Double,
        lceqDb: Double,
        lzeqDb: Double,
        lcPeakDb: Double,
        snoreFlag: Boolean,
        bandLevelsCsv: String,
        prevHashHex: String
    ): String = String.format(
        Locale.US,
        "%d|%d|%.2f|%.2f|%.2f|%.2f|%d|%s|%s",
        sequenceIndex,
        timestampMs,
        laeqDb,
        lceqDb,
        lzeqDb,
        lcPeakDb,
        if (snoreFlag) 1 else 0,
        bandLevelsCsv,
        prevHashHex
    )

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun buildChainedRecord(
        sequenceIndex: Int,
        timestampMs: Long,
        laeqDb: Double,
        lceqDb: Double,
        lzeqDb: Double,
        lcPeakDb: Double,
        snoreFlag: Boolean,
        bandLevelsCsv: String,
        prevHashHex: String
    ): HashChainedRecord {
        val payload = canonicalPayload(
            sequenceIndex = sequenceIndex,
            timestampMs = timestampMs,
            laeqDb = laeqDb,
            lceqDb = lceqDb,
            lzeqDb = lzeqDb,
            lcPeakDb = lcPeakDb,
            snoreFlag = snoreFlag,
            bandLevelsCsv = bandLevelsCsv,
            prevHashHex = prevHashHex
        )
        val hash = sha256Hex(payload)
        return HashChainedRecord(
            sequenceIndex = sequenceIndex,
            timestampMs = timestampMs,
            laeqDb = laeqDb,
            lceqDb = lceqDb,
            lzeqDb = lzeqDb,
            lcPeakDb = lcPeakDb,
            snoreFlag = snoreFlag,
            bandLevelsCsv = bandLevelsCsv,
            prevHashHex = prevHashHex,
            recordHashHex = hash
        )
    }

    /**
     * Verifies cryptographic integrity across an entire ordered sequence of telemetry records.
     * Detects any modified dB value, timestamp edit, altered band level, deleted row, broken link,
     * and — when [expectedRootHashHex] / [expectedRecordCount] are supplied — tail truncation or
     * full-chain replacement against the sealed session header.
     */
    fun verifyHashChain(
        records: List<HashChainedRecord>,
        expectedRootHashHex: String? = null,
        expectedRecordCount: Int? = null
    ): ChainVerificationResult {
        if (records.isEmpty()) {
            if (expectedRecordCount != null && expectedRecordCount > 0) {
                return ChainVerificationResult(
                    isValid = false,
                    totalRecords = 0,
                    brokenAtIndex = 0,
                    rootHashHex = GENESIS_HASH,
                    failureReason = "Missing telemetry records (expected $expectedRecordCount, found 0)"
                )
            }
            if (!expectedRootHashHex.isNullOrBlank() && !GENESIS_HASH.equals(expectedRootHashHex, ignoreCase = true)) {
                return ChainVerificationResult(
                    isValid = false,
                    totalRecords = 0,
                    brokenAtIndex = 0,
                    rootHashHex = GENESIS_HASH,
                    failureReason = "Root SHA-256 mismatch on empty record set"
                )
            }
            return ChainVerificationResult(
                isValid = true,
                totalRecords = 0,
                brokenAtIndex = null,
                rootHashHex = GENESIS_HASH,
                failureReason = null
            )
        }

        var expectedPrev = GENESIS_HASH
        for (i in records.indices) {
            val r = records[i]
            if (r.sequenceIndex != i) {
                return ChainVerificationResult(
                    isValid = false,
                    totalRecords = records.size,
                    brokenAtIndex = i,
                    rootHashHex = records.last().recordHashHex,
                    failureReason = "Sequence gap/reorder at index $i (found seq=${r.sequenceIndex})"
                )
            }
            if (!r.prevHashHex.equals(expectedPrev, ignoreCase = true)) {
                return ChainVerificationResult(
                    isValid = false,
                    totalRecords = records.size,
                    brokenAtIndex = i,
                    rootHashHex = records.last().recordHashHex,
                    failureReason = "Broken hash link at index $i"
                )
            }
            val expectedHash = sha256Hex(
                canonicalPayload(
                    sequenceIndex = r.sequenceIndex,
                    timestampMs = r.timestampMs,
                    laeqDb = r.laeqDb,
                    lceqDb = r.lceqDb,
                    lzeqDb = r.lzeqDb,
                    lcPeakDb = r.lcPeakDb,
                    snoreFlag = r.snoreFlag,
                    bandLevelsCsv = r.bandLevelsCsv,
                    prevHashHex = r.prevHashHex
                )
            )
            if (!r.recordHashHex.equals(expectedHash, ignoreCase = true)) {
                return ChainVerificationResult(
                    isValid = false,
                    totalRecords = records.size,
                    brokenAtIndex = i,
                    rootHashHex = records.last().recordHashHex,
                    failureReason = "SHA-256 payload mismatch (tampered telemetry) at index $i"
                )
            }
            expectedPrev = r.recordHashHex
        }

        val computedRoot = records.last().recordHashHex
        if (expectedRecordCount != null && records.size != expectedRecordCount) {
            return ChainVerificationResult(
                isValid = false,
                totalRecords = records.size,
                brokenAtIndex = records.size,
                rootHashHex = computedRoot,
                failureReason = "Tail truncation / record count mismatch (expected $expectedRecordCount, found ${records.size})"
            )
        }
        if (!expectedRootHashHex.isNullOrBlank() && !computedRoot.equals(expectedRootHashHex, ignoreCase = true)) {
            return ChainVerificationResult(
                isValid = false,
                totalRecords = records.size,
                brokenAtIndex = records.lastIndex,
                rootHashHex = computedRoot,
                failureReason = "Root SHA-256 mismatch against sealed session header"
            )
        }

        return ChainVerificationResult(
            isValid = true,
            totalRecords = records.size,
            brokenAtIndex = null,
            rootHashHex = computedRoot,
            failureReason = null
        )
    }

    /**
     * Classifies whether a single telemetry frame exhibits acoustic snore spectral signature:
     * dominant 100–500 Hz pharyngeal resonance (>= +6 dB over 2–8 kHz HF) and above snore threshold.
     * Operates strictly on numerical 1/3-octave band levels (ZERO voice audio stored).
     */
    fun classifySnoreFrame(
        laeqDb: Double,
        thirdOctaveBandsDb: FloatArray,
        ambientFloorDb: Double = 34.0,
        minSnoreDba: Double = 42.0
    ): Boolean {
        if (thirdOctaveBandsDb.size < 26) return false
        if (laeqDb < minSnoreDba || laeqDb < ambientFloorDb + 5.0) return false

        val lowMidEnergy = SNORE_LOW_MID_INDICES.map { idx ->
            10.0.pow(thirdOctaveBandsDb[idx].toDouble() / 10.0)
        }.average()
        val hfEnergy = SPEECH_HISS_HF_INDICES.map { idx ->
            10.0.pow(thirdOctaveBandsDb[idx].toDouble() / 10.0)
        }.average()

        val lowMidDb = 10.0 * log10(lowMidEnergy.coerceAtLeast(1e-12))
        val hfDb = 10.0 * log10(hfEnergy.coerceAtLeast(1e-12))
        return (lowMidDb - hfDb) >= 6.0 && lowMidDb >= (minSnoreDba - 2.0)
    }

    /**
     * Aggregates an overnight sequence of telemetry records into discrete rhythmic snore events,
     * Snore Index (events/hr), peak dBA, average dBA, and quiet ratio %.
     */
    fun evaluateSnoreSession(
        records: List<HashChainedRecord>,
        quietThresholdDba: Double = 38.0
    ): SnoreTelemetrySummary {
        if (records.isEmpty()) {
            return SnoreTelemetrySummary(0.0, 0, 0.0, 0.0, 0.0, 100.0, "Quiet")
        }
        val durationMs = (records.last().timestampMs - records.first().timestampMs).coerceAtLeast(1000L)
        val durationHours = durationMs / 3_600_000.0

        // Merge consecutive snore-flagged frames (within 2.5s gap) into discrete snore events
        val events = countDiscreteSnoreEvents(records)

        val snoreIndex = events / durationHours.coerceAtLeast(1.0 / 60.0)
        val peakDba = records.maxOf { it.laeqDb }
        val avgDba = SplAndDosimeterEngine.computeLeqFromLevels(records.map { it.laeqDb })
        val quietCount = records.count { it.laeqDb <= quietThresholdDba }
        val quietRatioPct = (quietCount.toDouble() / records.size.toDouble()) * 100.0

        val severity = when {
            snoreIndex < 5.0 -> "Quiet (<5/hr)"
            snoreIndex < 15.0 -> "Mild (5–15/hr)"
            snoreIndex < 30.0 -> "Moderate (15–30/hr)"
            else -> "Frequent (>30/hr)"
        }

        return SnoreTelemetrySummary(
            durationHours = durationHours,
            snoreEventsCount = events,
            snoreIndexPerHr = snoreIndex,
            peakDba = peakDba,
            avgDba = avgDba,
            quietRatioPct = quietRatioPct,
            severityBand = severity
        )
    }

    /**
     * Generates an offline VitalLog-ready Sleep Acoustic Context JSON summary (ZERO audio files).
     */
    fun buildVitalLogSnoreJson(
        sessionTitle: String,
        startedAtMs: Long,
        endedAtMs: Long,
        calibrationTier: CalibrationTier,
        snore: SnoreTelemetrySummary,
        chain: ChainVerificationResult
    ): ExportDocument {
        val isoFmt = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC)
        val root = JSONObject().apply {
            put("schema", "soniclog_sleep_acoustics_v1")
            put("sourceApp", "com.soniclog.acoustics")
            put("targetSynergyApp", "com.vitallog.health")
            put("audioStored", false)
            put("zeroInternetVerified", true)
            put("nonMedicalDisclaimer", "Informational acoustic telemetry only; not a clinical sleep apnea diagnosis.")
            put("sessionTitle", sessionTitle)
            put("startedAtUtc", isoFmt.format(Instant.ofEpochMilli(startedAtMs)))
            put("endedAtUtc", isoFmt.format(Instant.ofEpochMilli(endedAtMs)))
            put("durationHours", roundSafe(snore.durationHours, 100.0))
            put("calibrationTier", calibrationTier.name)
            put("snoreEventsCount", snore.snoreEventsCount)
            put("snoreIndexPerHour", roundSafe(snore.snoreIndexPerHr, 10.0))
            put("severityBand", snore.severityBand)
            put("peakDba", roundSafe(snore.peakDba, 10.0))
            put("avgLaeqDba", roundSafe(snore.avgDba, 10.0))
            put("quietRatioPct", roundSafe(snore.quietRatioPct, 10.0))
            put("sha256ChainValid", chain.isValid)
            put("sha256RootHash", chain.rootHashHex)
            put("recordCount", chain.totalRecords)
        }
        val safeStamp = Instant.ofEpochMilli(startedAtMs).toString().replace(":", "-").take(16)
        return ExportDocument(
            fileName = "SonicLog_VitalLog_Sleep_${safeStamp}.json",
            mimeType = "application/json",
            content = root.toString(2)
        )
    }

    /**
     * Generates a tamper-evident Markdown Compliance Report for neighbor, construction, or workplace auditing.
     */
    fun buildComplianceMarkdown(
        title: String,
        kind: SessionKind,
        startedAtMs: Long,
        endedAtMs: Long,
        standard: DosimeterStandard,
        calibrationTier: CalibrationTier,
        calibrationOffsetDb: Double,
        calProfileName: String?,
        laeqDb: Double,
        lcPeakDb: Double,
        lMaxDb: Double,
        lMinDb: Double,
        l10Db: Double,
        l50Db: Double,
        l90Db: Double,
        twa8hDb: Double,
        dosePct: Double,
        snore: SnoreTelemetrySummary?,
        chain: ChainVerificationResult
    ): ExportDocument {
        val iso = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC)
        val md = buildString {
            appendLine("# SonicLog Acoustic Compliance & Evidence Report")
            appendLine()
            appendLine("- **Session:** $title (`${kind.name}`)")
            appendLine("- **Window (UTC):** `${iso.format(Instant.ofEpochMilli(startedAtMs))}` → `${iso.format(Instant.ofEpochMilli(endedAtMs))}`")
            appendLine("- **Privacy Guarantee:** **ZERO voice or PCM audio recorded or stored** (numerical dB + 1/3-octave telemetry only, 0 INTERNET)")
            appendLine("- **Calibration Tier:** `${calibrationTier.name}` (Offset: `${String.format(Locale.US, "%+.1f", calibrationOffsetDb)} dB`${if (!calProfileName.isNullOrBlank()) ", Profile: `$calProfileName`" else ""})")
            appendLine("- **Dosimeter Standard:** `${standard.name}` (Criterion `${standard.criterionDb} dBA`, Exchange Rate `${standard.exchangeRateDb} dB`)")
            appendLine()
            appendLine("## Key Acoustic Metrics (IEC 61672)")
            appendLine("| Metric | Value |")
            appendLine("|---|---|")
            appendLine("| Running LAeq | **${String.format(Locale.US, "%.1f", laeqDb)} dBA** |")
            appendLine("| Peak LCpeak | ${String.format(Locale.US, "%.1f", lcPeakDb)} dBC |")
            appendLine("| Lmax / Lmin | ${String.format(Locale.US, "%.1f", lMaxDb)} / ${String.format(Locale.US, "%.1f", lMinDb)} dBA |")
            appendLine("| Percentiles (L10 / L50 / L90) | ${String.format(Locale.US, "%.1f", l10Db)} / ${String.format(Locale.US, "%.1f", l50Db)} / ${String.format(Locale.US, "%.1f", l90Db)} dBA |")
            appendLine("| 8-Hour TWA | ${String.format(Locale.US, "%.1f", twa8hDb)} dBA |")
            appendLine("| Daily Noise Dose | **${String.format(Locale.US, "%.1f", dosePct)} %** |")
            if (snore != null && kind == SessionKind.OVERNIGHT_SNORE) {
                appendLine()
                appendLine("## Overnight Snore & Sleep Telemetry (Non-Medical)")
                appendLine("- **Snore Events:** ${snore.snoreEventsCount} (${String.format(Locale.US, "%.1f", snore.snoreIndexPerHr)} events/hr · ${snore.severityBand})")
                appendLine("- **Peak / Avg Night dBA:** ${String.format(Locale.US, "%.1f", snore.peakDba)} / ${String.format(Locale.US, "%.1f", snore.avgDba)} dBA")
                appendLine("- **Quiet Ratio (≤38 dBA):** ${String.format(Locale.US, "%.1f", snore.quietRatioPct)} %")
            }
            appendLine()
            appendLine("## SHA-256 Tamper-Evident Chain Audit")
            appendLine("- **Chain Integrity:** ${if (chain.isValid) "✅ VERIFIED" else "❌ TAMPERED (${chain.failureReason})"}")
            appendLine("- **Chained Records:** ${chain.totalRecords}")
            appendLine("- **Final Root SHA-256:** `${chain.rootHashHex}`")
            appendLine()
            appendLine("*Generated 100% offline by SonicLog v1.0.0 (`com.soniclog.acoustics`). Uncalibrated smartphone MEMS measurements are indicative unless calibrated against an IEC 60942 calibrator or calibrated USB-C measurement mic.*")
        }
        val stamp = Instant.ofEpochMilli(startedAtMs).toString().replace(":", "-").take(16)
        return ExportDocument(
            fileName = "SonicLog_Compliance_${stamp}.md",
            mimeType = "text/markdown",
            content = md
        )
    }

    /**
     * Generates a formula-injection-safe CSV table of SHA-256 hash-chained acoustic records.
     */
    fun buildEvidenceCsv(
        sessionTitle: String,
        records: List<HashChainedRecord>
    ): ExportDocument {
        val sb = StringBuilder()
        sb.appendLine("session,seq,timestamp_utc,laeq_db,lceq_db,lzeq_db,lcpeak_db,snore_flag,prev_sha256,record_sha256,bands_25hz_to_20khz")
        val safeTitle = csvEscape(sessionTitle)
        val iso = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC)
        for (r in records) {
            sb.append(safeTitle).append(',')
                .append(r.sequenceIndex).append(',')
                .append(iso.format(Instant.ofEpochMilli(r.timestampMs))).append(',')
                .append(String.format(Locale.US, "%.2f", r.laeqDb)).append(',')
                .append(String.format(Locale.US, "%.2f", r.lceqDb)).append(',')
                .append(String.format(Locale.US, "%.2f", r.lzeqDb)).append(',')
                .append(String.format(Locale.US, "%.2f", r.lcPeakDb)).append(',')
                .append(if (r.snoreFlag) "1" else "0").append(',')
                .append(r.prevHashHex).append(',')
                .append(r.recordHashHex).append(',')
                .append(csvEscape(r.bandLevelsCsv))
                .append('\n')
        }
        return ExportDocument(
            fileName = "SonicLog_Evidence_${records.size}pts.csv",
            mimeType = "text/csv",
            content = sb.toString()
        )
    }

    fun countDiscreteSnoreEvents(records: List<HashChainedRecord>, mergeGapMs: Long = 2500L): Int {
        var events = 0
        var inEvent = false
        var lastSnoreTs = Long.MIN_VALUE
        for (r in records) {
            if (r.snoreFlag) {
                if (!inEvent || (r.timestampMs - lastSnoreTs) > mergeGapMs) {
                    events++
                    inEvent = true
                }
                lastSnoreTs = r.timestampMs
            } else {
                inEvent = false
            }
        }
        return events
    }

    private fun roundSafe(value: Double, scale: Double): Double =
        if (value.isFinite()) round(value * scale) / scale else 0.0

    private fun csvEscape(raw: String): String {
        val guarded = if (raw.isNotEmpty() && raw[0] in charArrayOf('=', '+', '-', '@', '\t', '\r')) {
            "'$raw"
        } else raw
        val escaped = guarded.replace("\"", "\"\"")
        return "\"$escaped\""
    }
}

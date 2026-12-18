package com.soniclog.acoustics.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.soniclog.acoustics.data.local.CalProfileEntity
import com.soniclog.acoustics.data.local.RoomMeasurementEntity
import com.soniclog.acoustics.data.local.SonicLogDatabase
import com.soniclog.acoustics.data.local.TelemetryRecordEntity
import com.soniclog.acoustics.data.local.TelemetrySessionEntity
import com.soniclog.acoustics.data.local.TinnitusMatchEntity
import com.soniclog.acoustics.data.model.CalibrationTier
import com.soniclog.acoustics.data.model.DosimeterStandard
import com.soniclog.acoustics.data.model.EarSide
import com.soniclog.acoustics.data.model.SessionKind
import com.soniclog.acoustics.data.prefs.SettingsRepository
import com.soniclog.acoustics.domain.CalFileParser
import com.soniclog.acoustics.domain.ChainVerificationResult
import com.soniclog.acoustics.domain.DemoAcousticSimulator
import com.soniclog.acoustics.domain.EdcPoint
import com.soniclog.acoustics.domain.ExportDocument
import com.soniclog.acoustics.domain.HashChainedRecord
import com.soniclog.acoustics.domain.NoiseEvidenceEngine
import com.soniclog.acoustics.domain.ParsedCalProfile
import com.soniclog.acoustics.domain.RoomAcousticsEngine
import com.soniclog.acoustics.domain.Rt60AnalysisResult
import com.soniclog.acoustics.domain.SplAndDosimeterEngine
import kotlinx.coroutines.flow.Flow
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

class SonicRepository(
    val appContext: Context,
    val db: SonicLogDatabase,
    val settingsRepository: SettingsRepository
) {
    val sessionsDescFlow: Flow<List<TelemetrySessionEntity>> = db.telemetrySessionDao().observeAllDesc()
    val roomMeasurementsDescFlow: Flow<List<RoomMeasurementEntity>> = db.roomMeasurementDao().observeAllDesc()
    val calProfilesDescFlow: Flow<List<CalProfileEntity>> = db.calProfileDao().observeAllDesc()
    val tinnitusMatchesDescFlow: Flow<List<TinnitusMatchEntity>> = db.tinnitusMatchDao().observeAllDesc()

    suspend fun getLatestSession(): TelemetrySessionEntity? = db.telemetrySessionDao().getLatest()

    suspend fun getActiveParsedCalProfile(): ParsedCalProfile? {
        val settings = settingsRepository.getSnapshot()
        if (settings.activeCalProfileId <= 0L) return null
        val entity = db.calProfileDao().getById(settings.activeCalProfileId) ?: return null
        return CalFileParser.deserializePointsCsv(
            name = entity.name,
            csv = entity.pointsCsv,
            sensitivityOffsetDb = entity.sensitivityOffsetDb
        )
    }

    suspend fun saveCalProfile(
        parsed: ParsedCalProfile,
        sourceFileName: String,
        activateImmediately: Boolean = true
    ): Long {
        val entity = CalProfileEntity(
            name = parsed.name,
            sourceFileName = sourceFileName,
            createdAtMs = System.currentTimeMillis(),
            sensitivityOffsetDb = parsed.sensitivityOffsetDb,
            pointCount = parsed.points.size,
            minFreqHz = parsed.minFreqHz,
            maxFreqHz = parsed.maxFreqHz,
            pointsCsv = parsed.serializePointsCsv()
        )
        val id = db.calProfileDao().insert(entity)
        if (activateImmediately) {
            settingsRepository.setActiveCalProfile(id, parsed.name)
        }
        return id
    }

    suspend fun deleteCalProfile(id: Long) {
        val settings = settingsRepository.getSnapshot()
        db.calProfileDao().deleteById(id)
        if (settings.activeCalProfileId == id) {
            settingsRepository.setActiveCalProfile(0L, "")
        }
    }

    suspend fun saveCompletedChainedSession(
        title: String,
        kind: SessionKind,
        startedAtMs: Long,
        endedAtMs: Long,
        standard: DosimeterStandard,
        calibrationTier: CalibrationTier,
        calibrationOffsetDb: Double,
        calProfileName: String?,
        records: List<HashChainedRecord>,
        notes: String = ""
    ): Long {
        val verification = NoiseEvidenceEngine.verifyHashChain(records)
        val laeqList = records.map { it.laeqDb }
        val laeq = SplAndDosimeterEngine.computeLeqFromLevels(laeqList)
        val lcPeak = records.maxOfOrNull { it.lcPeakDb } ?: 0.0
        val lMax = laeqList.maxOrNull() ?: 0.0
        val lMin = laeqList.minOrNull() ?: 0.0
        val (l10, l50, l90) = SplAndDosimeterEngine.computePercentiles(laeqList)

        val stepSec = if (records.size >= 2) {
            ((endedAtMs - startedAtMs).coerceAtLeast(1000L) / 1000.0) / records.size.toDouble()
        } else 1.0
        val dosimeter = SplAndDosimeterEngine.evaluateDosimeter(
            slices = laeqList.map { it to stepSec },
            currentLevelDba = laeq,
            standard = standard
        )
        val snore = NoiseEvidenceEngine.evaluateSnoreSession(records)

        return db.withTransaction {
            val sessionId = db.telemetrySessionDao().insert(
                TelemetrySessionEntity(
                    title = title,
                    kind = kind,
                    startedAtMs = startedAtMs,
                    endedAtMs = endedAtMs,
                    standard = standard,
                    calibrationTier = calibrationTier,
                    calibrationOffsetDb = calibrationOffsetDb,
                    calProfileName = calProfileName,
                    laeqDb = laeq,
                    lcPeakDb = lcPeak,
                    lMaxDb = lMax,
                    lMinDb = lMin,
                    l10Db = l10,
                    l50Db = l50,
                    l90Db = l90,
                    twa8hDb = dosimeter.twa8hDb,
                    dosePct = dosimeter.dosePct,
                    snoreEventsCount = snore.snoreEventsCount,
                    snoreIndexPerHr = snore.snoreIndexPerHr,
                    quietRatioPct = snore.quietRatioPct,
                    sampleCount = records.size,
                    rootHashHex = verification.rootHashHex,
                    chainValid = verification.isValid,
                    notes = notes
                )
            )

            val entities = records.map { r ->
                TelemetryRecordEntity(
                    sessionId = sessionId,
                    sequenceIndex = r.sequenceIndex,
                    timestampMs = r.timestampMs,
                    laeqDb = r.laeqDb,
                    lceqDb = r.lceqDb,
                    lzeqDb = r.lzeqDb,
                    lcPeakDb = r.lcPeakDb,
                    snoreFlag = r.snoreFlag,
                    bandLevelsCsv = r.bandLevelsCsv,
                    prevHashHex = r.prevHashHex,
                    recordHashHex = r.recordHashHex
                )
            }
            db.telemetryRecordDao().insertAll(entities)
            sessionId
        }
    }

    suspend fun getChainedRecords(sessionId: Long): List<HashChainedRecord> =
        db.telemetryRecordDao().getBySessionAsc(sessionId).map { e ->
            HashChainedRecord(
                sequenceIndex = e.sequenceIndex,
                timestampMs = e.timestampMs,
                laeqDb = e.laeqDb,
                lceqDb = e.lceqDb,
                lzeqDb = e.lzeqDb,
                lcPeakDb = e.lcPeakDb,
                snoreFlag = e.snoreFlag,
                bandLevelsCsv = e.bandLevelsCsv,
                prevHashHex = e.prevHashHex,
                recordHashHex = e.recordHashHex
            )
        }

    suspend fun verifySessionIntegrity(sessionId: Long): ChainVerificationResult {
        val existing = db.telemetrySessionDao().getById(sessionId)
        val records = getChainedRecords(sessionId)
        val result = NoiseEvidenceEngine.verifyHashChain(
            records = records,
            expectedRootHashHex = existing?.rootHashHex,
            expectedRecordCount = existing?.sampleCount
        )
        // NEVER overwrite existing.rootHashHex during audit (prevents concealing tail-truncation tampering)
        if (existing != null && existing.chainValid != result.isValid) {
            db.telemetrySessionDao().update(existing.copy(chainValid = result.isValid))
        }
        return result
    }

    suspend fun buildSessionMarkdownExport(session: TelemetrySessionEntity): ExportDocument {
        val records = getChainedRecords(session.id)
        val chain = NoiseEvidenceEngine.verifyHashChain(
            records = records,
            expectedRootHashHex = session.rootHashHex,
            expectedRecordCount = session.sampleCount
        )
        val snore = if (session.kind == SessionKind.OVERNIGHT_SNORE) {
            NoiseEvidenceEngine.evaluateSnoreSession(records)
        } else null
        return NoiseEvidenceEngine.buildComplianceMarkdown(
            title = session.title,
            kind = session.kind,
            startedAtMs = session.startedAtMs,
            endedAtMs = session.endedAtMs,
            standard = session.standard,
            calibrationTier = session.calibrationTier,
            calibrationOffsetDb = session.calibrationOffsetDb,
            calProfileName = session.calProfileName,
            laeqDb = session.laeqDb,
            lcPeakDb = session.lcPeakDb,
            lMaxDb = session.lMaxDb,
            lMinDb = session.lMinDb,
            l10Db = session.l10Db,
            l50Db = session.l50Db,
            l90Db = session.l90Db,
            twa8hDb = session.twa8hDb,
            dosePct = session.dosePct,
            snore = snore,
            chain = chain
        )
    }

    suspend fun buildSessionCsvExport(session: TelemetrySessionEntity): ExportDocument {
        val records = getChainedRecords(session.id)
        return NoiseEvidenceEngine.buildEvidenceCsv(session.title, records)
    }

    suspend fun buildVitalLogSnoreExport(session: TelemetrySessionEntity): ExportDocument {
        val records = getChainedRecords(session.id)
        val chain = NoiseEvidenceEngine.verifyHashChain(
            records = records,
            expectedRootHashHex = session.rootHashHex,
            expectedRecordCount = session.sampleCount
        )
        val snore = NoiseEvidenceEngine.evaluateSnoreSession(records)
        return NoiseEvidenceEngine.buildVitalLogSnoreJson(
            sessionTitle = session.title,
            startedAtMs = session.startedAtMs,
            endedAtMs = session.endedAtMs,
            calibrationTier = session.calibrationTier,
            snore = snore,
            chain = chain
        )
    }

    suspend fun computeAverageBandsForSession(sessionId: Long): FloatArray {
        val records = getChainedRecords(sessionId)
        if (records.isEmpty()) return FloatArray(30) { 35f }
        // True acoustic energy (power) averaging across records: 10*log10(mean(10^(dB/10)))
        val powerSums = DoubleArray(30)
        for (r in records) {
            val bands = NoiseEvidenceEngine.parseBandsCsv(r.bandLevelsCsv)
            for (i in 0 until 30) {
                val db = bands[i].toDouble().coerceIn(0.0, 150.0)
                powerSums[i] += 10.0.pow(db / 10.0)
            }
        }
        val n = records.size.toDouble()
        return FloatArray(30) { i ->
            (10.0 * log10((powerSums[i] / n).coerceAtLeast(1e-12))).coerceIn(0.0, 150.0).toFloat()
        }
    }

    suspend fun deleteSession(sessionId: Long) {
        db.telemetrySessionDao().deleteById(sessionId)
    }

    suspend fun saveRoomMeasurement(
        roomName: String,
        lengthM: Double,
        widthM: Double,
        heightM: Double,
        rt60: Rt60AnalysisResult,
        sabineSec: Double,
        eyringSec: Double
    ): Long {
        val edcCsv = rt60.edcCurve.joinToString(";") { p ->
            String.format(Locale.US, "%.3f:%.1f", p.timeSec, p.levelDb)
        }
        return db.roomMeasurementDao().insert(
            RoomMeasurementEntity(
                timestampMs = System.currentTimeMillis(),
                roomName = roomName,
                lengthM = lengthM,
                widthM = widthM,
                heightM = heightM,
                edtSec = rt60.edtSec,
                t20Sec = rt60.t20Sec,
                t30Sec = rt60.t30Sec,
                snrDb = rt60.snrDb,
                sabineRt60Sec = sabineSec,
                eyringRt60Sec = eyringSec,
                edcPointsCsv = edcCsv,
                notes = rt60.note
            )
        )
    }

    suspend fun deleteRoomMeasurement(id: Long) {
        db.roomMeasurementDao().deleteById(id)
    }

    suspend fun saveTinnitusMatch(
        frequencyHz: Double,
        relativeLevelDbfs: Double,
        earSide: EarSide,
        notes: String = ""
    ): Long = db.tinnitusMatchDao().insert(
        TinnitusMatchEntity(
            timestampMs = System.currentTimeMillis(),
            frequencyHz = frequencyHz,
            relativeLevelDbfs = relativeLevelDbfs,
            earSide = earSide,
            notes = notes
        )
    )

    suspend fun deleteTinnitusMatch(id: Long) {
        db.tinnitusMatchDao().deleteById(id)
    }

    /**
     * 1-Tap Acoustic Demo Dataset Populator:
     * Populates a SHA-256 verified Street/Construction Evidence session, an Overnight Snore session,
     * a Schroeder ISO 3382 Room RT60 measurement, a sample UMIK-1 .cal profile, and a Tinnitus match.
     */
    suspend fun loadDemoSessionsAndArtifacts(isLatvian: Boolean) {
        val now = System.currentTimeMillis()
        val settings = settingsRepository.getSnapshot()

        // 1. Sample UMIK-1 .cal profile
        val parsedCal = CalFileParser.parse(
            CalFileParser.builtInSampleUmik1CalText(),
            fallbackName = "MiniDSP UMIK-1 (Sample)"
        )
        saveCalProfile(parsedCal, "umik1_sample_0deg.cal", activateImmediately = false)

        // 2. SHA-256 Street & Construction Noise Compliance Session (30 min)
        val evidenceStart = now - 3 * 3_600_000L
        val evidenceRecs = DemoAcousticSimulator.buildDemoEvidenceChainedRecords(evidenceStart, 30)
        saveCompletedChainedSession(
            title = if (isLatvian) "Demo: Ielas un būvdarbu trokšņa pierādījums" else "Demo: Urban Street & Construction Evidence",
            kind = SessionKind.DOSIMETER_EVIDENCE,
            startedAtMs = evidenceStart,
            endedAtMs = evidenceRecs.last().timestampMs,
            standard = settings.dosimeterStandard,
            calibrationTier = CalibrationTier.DEMO_SIMULATOR,
            calibrationOffsetDb = 0.0,
            calProfileName = null,
            records = evidenceRecs,
            notes = "Synthetic multi-scenario compliance chain (ZERO audio stored)"
        )

        // 3. Overnight Snore Telemetry Session (4 hours)
        val snoreStart = now - 10 * 3_600_000L
        val snoreRecs = DemoAcousticSimulator.buildDemoSnoreChainedRecords(snoreStart, 48)
        saveCompletedChainedSession(
            title = if (isLatvian) "Demo: Nakts krākšanas telemetrija (4h)" else "Demo: Overnight Snore Telemetry (4h)",
            kind = SessionKind.OVERNIGHT_SNORE,
            startedAtMs = snoreStart,
            endedAtMs = snoreRecs.last().timestampMs,
            standard = settings.dosimeterStandard,
            calibrationTier = CalibrationTier.DEMO_SIMULATOR,
            calibrationOffsetDb = 0.0,
            calProfileName = null,
            records = snoreRecs,
            notes = "Synthetic rhythmic 100–500 Hz snore telemetry ready for VitalLog export"
        )

        // 4. ISO 3382 Schroeder Room RT60 Measurement (5.2 × 4.1 × 2.7 m studio)
        val synthImpulse = RoomAcousticsEngine.synthesizeSyntheticImpulse(targetRt60Sec = 0.58)
        val rt60 = RoomAcousticsEngine.analyzeImpulseRt60(synthImpulse)
        val sim = RoomAcousticsEngine.simulateReverberation(5.2, 4.1, 2.7, panelCount = 6)
        saveRoomMeasurement(
            roomName = if (isLatvian) "Demo: Mājas studija (5.2×4.1×2.7m)" else "Demo: Home Studio (5.2×4.1×2.7m)",
            lengthM = 5.2,
            widthM = 4.1,
            heightM = 2.7,
            rt60 = rt60,
            sabineSec = sim.sabineRt60Sec,
            eyringSec = sim.eyringRt60Sec
        )

        // 5. Tinnitus Match reference entry
        saveTinnitusMatch(
            frequencyHz = 6250.0,
            relativeLevelDbfs = -34.0,
            earSide = EarSide.RIGHT,
            notes = if (isLatvian) "Demo: Augstfrekvences toņa pieskaņošana" else "Demo: High-frequency pure-tone match"
        )
    }

    suspend fun clearAllData() {
        db.telemetryRecordDao().deleteAll()
        db.telemetrySessionDao().deleteAll()
        db.roomMeasurementDao().deleteAll()
        db.calProfileDao().deleteAll()
        db.tinnitusMatchDao().deleteAll()
        settingsRepository.setActiveCalProfile(0L, "")
    }

    companion object {
        fun parseEdcCsv(csv: String): List<EdcPoint> {
            if (csv.isBlank()) return emptyList()
            return csv.split(';').mapNotNull { item ->
                val p = item.split(':')
                if (p.size < 2) return@mapNotNull null
                val t = p[0].toDoubleOrNull() ?: return@mapNotNull null
                val db = p[1].toDoubleOrNull() ?: return@mapNotNull null
                EdcPoint(t, db)
            }
        }
    }
}

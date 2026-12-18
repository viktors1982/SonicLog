package com.soniclog.acoustics.domain

import com.soniclog.acoustics.data.model.CalibrationTier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoiseEvidenceEngineTest {

    @Test
    fun sha256HashChain_verifiesValidChain_andDetectsEveryTamperVector() {
        val start = 1_735_000_000_000L
        val chain = DemoAcousticSimulator.buildDemoEvidenceChainedRecords(start, recordCount = 12)

        val validResult = NoiseEvidenceEngine.verifyHashChain(chain)
        assertTrue("Untampered chain must verify cleanly", validResult.isValid)
        assertEquals(12, validResult.totalRecords)
        assertEquals(64, validResult.rootHashHex.length)

        // Tamper 1: Alter a single dB reading by 0.1 dB at index 5
        val tamperedDb = chain.toMutableList()
        tamperedDb[5] = tamperedDb[5].copy(laeqDb = tamperedDb[5].laeqDb + 0.1)
        val resDb = NoiseEvidenceEngine.verifyHashChain(tamperedDb)
        assertFalse("0.1 dB edit MUST break SHA-256 verification", resDb.isValid)
        assertEquals(5, resDb.brokenAtIndex)

        // Tamper 2: Alter timestamp at index 3
        val tamperedTs = chain.toMutableList()
        tamperedTs[3] = tamperedTs[3].copy(timestampMs = tamperedTs[3].timestampMs + 1000L)
        val resTs = NoiseEvidenceEngine.verifyHashChain(tamperedTs)
        assertFalse(resTs.isValid)
        assertEquals(3, resTs.brokenAtIndex)

        // Tamper 3: Delete an intermediate row (index 4)
        val deletedRow = chain.toMutableList().apply { removeAt(4) }
        val resDel = NoiseEvidenceEngine.verifyHashChain(deletedRow)
        assertFalse(resDel.isValid)
        assertEquals(4, resDel.brokenAtIndex)
    }

    @Test
    fun snoreClassifierAndSessionEvaluator_computeSnoreIndexAndVitalLogJson() {
        // Low-mid 100-500 Hz dominated snore frame -> true
        val snoreBands = FloatArray(30) { b ->
            when {
                b in 6..13 -> 58f
                b >= 19 -> 34f
                else -> 40f
            }
        }
        assertTrue(
            NoiseEvidenceEngine.classifySnoreFrame(
                laeqDb = 56.0,
                thirdOctaveBandsDb = snoreBands,
                ambientFloorDb = 33.0,
                minSnoreDba = 42.0
            )
        )

        // High-frequency hiss / speech without low-mid dominance -> false
        val hissBands = FloatArray(30) { b -> if (b >= 19) 60f else 42f }
        assertFalse(
            NoiseEvidenceEngine.classifySnoreFrame(
                laeqDb = 58.0,
                thirdOctaveBandsDb = hissBands,
                ambientFloorDb = 33.0,
                minSnoreDba = 42.0
            )
        )

        // Evaluate 4-hour demo overnight snore session
        val start = 1_735_000_000_000L
        val snoreRecords = DemoAcousticSimulator.buildDemoSnoreChainedRecords(start, recordCount = 48)
        val summary = NoiseEvidenceEngine.evaluateSnoreSession(snoreRecords)
        val chainRes = NoiseEvidenceEngine.verifyHashChain(snoreRecords)

        assertTrue(chainRes.isValid)
        assertTrue("Must detect discrete snore events", summary.snoreEventsCount >= 10)
        assertTrue("Snore index events/hr > 2.0", summary.snoreIndexPerHr > 2.0)
        assertTrue("Quiet ratio should be strictly between 0 and 100%", summary.quietRatioPct in 10.0..90.0)

        // Verify VitalLog Sleep Context JSON export format & ZERO-audio flag
        val jsonDoc = NoiseEvidenceEngine.buildVitalLogSnoreJson(
            sessionTitle = "Night Test",
            startedAtMs = start,
            endedAtMs = snoreRecords.last().timestampMs,
            calibrationTier = CalibrationTier.DEMO_SIMULATOR,
            snore = summary,
            chain = chainRes
        )
        val parsed = JSONObject(jsonDoc.content)
        assertEquals("soniclog_sleep_acoustics_v1", parsed.getString("schema"))
        assertFalse("JSON must explicitly guarantee audioStored=false", parsed.getBoolean("audioStored"))
        assertTrue(parsed.getBoolean("zeroInternetVerified"))
        assertTrue(parsed.getBoolean("sha256ChainValid"))
        assertEquals(summary.snoreEventsCount, parsed.getInt("snoreEventsCount"))

        // Verify CSV formula-injection guard
        val csvDoc = NoiseEvidenceEngine.buildEvidenceCsv("=CMD|evil", snoreRecords.take(2))
        assertTrue("Leading '=' in CSV title must be quoted/prefixed", csvDoc.content.contains("\"'=CMD|evil\""))
    }

    @Test
    fun demoAcousticSimulator_allSixScenariosRunCleanlyThroughRealDsp() {
        val sim = DemoAcousticSimulator(48000)

        fun runScenario(sc: com.soniclog.acoustics.data.model.DemoScenario): Pair<SplSnapshot, SpectrumAnalysisResult> {
            sim.reset()
            val spl = SplAndDosimeterEngine(48000)
            val buf = FloatArray(8192)
            var snap = spl.processFrame(FloatArray(0))
            var offset = 0
            repeat(4) {
                val frame = sim.nextFrame(sc, 2048)
                snap = spl.processFrame(frame)
                frame.copyInto(buf, offset)
                offset += frame.size
            }
            val spec = SpectrumDspEngine.analyze(buf, 48000, 4096)
            return snap to spec
        }

        val (officeSpl, _) = runScenario(com.soniclog.acoustics.data.model.DemoScenario.QUIET_OFFICE)
        val (trafficSpl, _) = runScenario(com.soniclog.acoustics.data.model.DemoScenario.STREET_TRAFFIC)
        val (concertSpl, _) = runScenario(com.soniclog.acoustics.data.model.DemoScenario.CONCERT_CLUB)
        val (_, coilSpec) = runScenario(com.soniclog.acoustics.data.model.DemoScenario.COIL_WHINE_18_4KHZ)
        val (clapSpl, _) = runScenario(com.soniclog.acoustics.data.model.DemoScenario.ROOM_CLAP_RT60)
        val (snoreSpl, _) = runScenario(com.soniclog.acoustics.data.model.DemoScenario.OVERNIGHT_SNORE)

        assertTrue("Concert (${concertSpl.laeqDb}) > Traffic (${trafficSpl.laeqDb}) > Office (${officeSpl.laeqDb})",
            concertSpl.laeqDb > trafficSpl.laeqDb && trafficSpl.laeqDb > officeSpl.laeqDb)
        assertTrue("18.4 kHz Coil Whine demo must trigger ultrasonic detector", coilSpec.ultrasonic.detected)
        assertEquals(18400.0, coilSpec.ultrasonic.peakFreqHz, 30.0)
        assertTrue(clapSpl.laeqDb.isFinite() && snoreSpl.laeqDb.isFinite())
    }
}

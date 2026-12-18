package com.soniclog.acoustics.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalFileParserTest {

    @Test
    fun parsesUmik1HeaderAndInterpolatesLogarithmically() {
        val raw = """
            "Sens Factor =-1.25dB, SERNO: 7009999 MiniDSP UMIK-1"
            * Calibration table
            100.0   -2.00   0.0
            1000.0   0.00   0.0
            10000.0 +2.00   0.0
        """.trimIndent()

        val parsed = CalFileParser.parse(raw)
        assertEquals(-1.25, parsed.sensitivityOffsetDb, 0.001)
        assertEquals(3, parsed.points.size)
        assertTrue(parsed.name.contains("UMIK-1"))

        // Geometric midpoint of 100 Hz and 1000 Hz is 316.228 Hz -> midpoint of -2.0 and 0.0 = -1.0 dB
        assertEquals(-1.0, parsed.correctionDbAt(316.227766), 0.02)
        assertEquals(0.0, parsed.correctionDbAt(1000.0), 0.001)
        assertEquals(1.0, parsed.correctionDbAt(3162.27766), 0.02)

        // Flat clamping below min and above max frequency
        assertEquals(-2.0, parsed.correctionDbAt(20.0), 0.001)
        assertEquals(2.0, parsed.correctionDbAt(20000.0), 0.001)

        // Round-trip serialization
        val csv = parsed.serializePointsCsv()
        val restored = CalFileParser.deserializePointsCsv(parsed.name, csv, parsed.sensitivityOffsetDb)
        assertEquals(parsed.points.size, restored.points.size)
        assertEquals(-1.0, restored.correctionDbAt(316.227766), 0.03)
    }

    @Test
    fun handlesCommaTabSeparators_duplicateFreqs_andBuiltInSample() {
        val raw = """
            # Dayton UMM-6 format
            500, +1.0
            500, +3.0
            bad line ignored
            2000	-1.5
        """.trimIndent()
        val parsed = CalFileParser.parse(raw, "UMM-6")
        assertEquals(2, parsed.points.size)
        assertEquals(2.0, parsed.correctionDbAt(500.0), 0.01) // averaged duplicate
        assertEquals(-1.5, parsed.correctionDbAt(2000.0), 0.01)

        val sample = CalFileParser.parse(CalFileParser.builtInSampleUmik1CalText())
        assertTrue(sample.points.size >= 14)
        assertEquals(0.0, sample.correctionDbAt(1000.0), 0.01)
    }
}

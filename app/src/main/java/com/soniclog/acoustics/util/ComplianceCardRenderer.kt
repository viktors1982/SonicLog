package com.soniclog.acoustics.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import com.soniclog.acoustics.data.local.TelemetrySessionEntity
import com.soniclog.acoustics.data.model.SessionKind
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Renders a crisp 1080×1350 OLED Pure Black + Hot Pink (#EC4899) Acoustic Compliance Card PNG:
 * - Hero LAeq / Daily Dose % / Calibration Tier badge
 * - IEC 61672 stats grid (LCpeak, L10/L50/L90, 8h TWA, Lmax/Lmin)
 * - 30-band ISO 266 average 1/3-octave RTA spectrum preview
 * - Overnight Snore Telemetry summary (if snore session) + SHA-256 Chain Root Hash
 */
object ComplianceCardRenderer {

    fun renderSessionCard(
        context: Context,
        session: TelemetrySessionEntity,
        avgThirdOctaveBandsDb: FloatArray
    ): File {
        val width = 1080
        val height = 1350
        val bmp = createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        canvas.drawColor(Color.BLACK)
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                intArrayOf("#190612".toColorInt(), Color.BLACK, "#0D0309".toColorInt()),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val hotPink = "#EC4899".toColorInt()
        val pinkBright = "#F472B6".toColorInt()
        val emerald = "#10B981".toColorInt()
        val amber = "#F59E0B".toColorInt()
        val sky = "#38BDF8".toColorInt()
        val redAlert = "#EF4444".toColorInt()
        val muted = "#94A3B8".toColorInt()

        val cardFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = "#0E070C".toColorInt() }
        val cardStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#3B152A".toColorInt()
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }

        // Header
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = hotPink
            textSize = 34f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.14f
        }
        canvas.drawText("SONICLOG // ACOUSTIC COMPLIANCE", 64f, 88f, brandPaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 23f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val windowLabel = "${FormatUtils.formatTimestamp(session.startedAtMs)}  ·  ZERO AUDIO STORED  ·  0 INTERNET"
        canvas.drawText(windowLabel, 64f, 128f, subPaint)

        // Hero Card: LAeq + Dose Ring
        val heroRect = RectF(64f, 160f, width - 64f, 455f)
        canvas.drawRoundRect(heroRect, 28f, 28f, cardFill)
        canvas.drawRoundRect(heroRect, 28f, 28f, cardStroke)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 28f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val maxTitleWidth = heroRect.width() - 64f
        val rawTitle = session.title.ifBlank { "Acoustic Telemetry Session" }
        val fittedCount = titlePaint.breakText(rawTitle, true, maxTitleWidth, null)
        val displayTitle = if (fittedCount < rawTitle.length && fittedCount > 1) {
            rawTitle.take(fittedCount - 1) + "…"
        } else {
            rawTitle
        }
        canvas.drawText(displayTitle, 96f, 212f, titlePaint)

        val tierPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pinkBright
            textSize = 20f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText(
            "TIER: ${session.calibrationTier.name}  ·  STD: ${session.standard.name}",
            96f,
            246f,
            tierPaint
        )

        val heroNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 86f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val safeLaeq = if (session.laeqDb.isFinite()) session.laeqDb.coerceIn(0.0, 150.0) else 0.0
        val laeqStr = String.format(Locale.US, "%.1f", safeLaeq)
        canvas.drawText(laeqStr, 96f, 362f, heroNumPaint)

        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = hotPink
            textSize = 30f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val laeqWidth = heroNumPaint.measureText(laeqStr)
        canvas.drawText("dBA LAeq", 96f + laeqWidth + 18f, 362f, unitPaint)

        val subMetricPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText(
            String.format(Locale.US, "Offset %+.1f dB  ·  %d chained records", session.calibrationOffsetDb, session.sampleCount),
            96f,
            418f,
            subMetricPaint
        )

        // Dose Ring on right side of Hero Card
        val ringCx = width - 210f
        val ringCy = 328f
        val ringR = 88f
        val ringOval = RectF(ringCx - ringR, ringCy - ringR, ringCx + ringR, ringCy + ringR)
        val ringTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#2D1120".toColorInt()
            style = Paint.Style.STROKE
            strokeWidth = 20f
        }
        canvas.drawArc(ringOval, 0f, 360f, false, ringTrack)

        val doseFrac = (session.dosePct / 100.0).toFloat().coerceIn(0f, 1f)
        val doseColor = when {
            session.dosePct >= 100.0 -> redAlert
            session.dosePct >= 50.0 -> amber
            else -> emerald
        }
        val ringArc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = doseColor
            style = Paint.Style.STROKE
            strokeWidth = 20f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(ringOval, -90f, doseFrac * 360f, false, ringArc)

        val safeDosePct = if (session.dosePct.isFinite()) session.dosePct.coerceAtLeast(0.0) else 0.0
        val doseLabel = when {
            safeDosePct >= 10_000.0 -> ">9999%"
            safeDosePct >= 100.0 -> String.format(Locale.US, "%.0f%%", safeDosePct)
            else -> String.format(Locale.US, "%.1f%%", safeDosePct)
        }
        val ringValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = when {
                doseLabel.length >= 6 -> 24f
                doseLabel.length == 5 -> 29f
                else -> 34f
            }
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText(doseLabel, ringCx, ringCy + 8f, ringValPaint)
        val ringSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 18f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText("DAILY DOSE", ringCx, ringCy + 36f, ringSubPaint)

        // 2x2 Acoustic Stats Grid
        val gridW = (width - 128f - 24f) / 2f
        val gridH = 148f
        val cards = listOf(
            Triple(
                "PEAK & RANGE",
                String.format(Locale.US, "%.1f dBC", session.lcPeakDb),
                String.format(Locale.US, "Lmax %.1f · Lmin %.1f dBA", session.lMaxDb, session.lMinDb) to hotPink
            ),
            Triple(
                "PERCENTILES (L10/L50/L90)",
                String.format(Locale.US, "%.0f / %.0f / %.0f", session.l10Db, session.l50Db, session.l90Db),
                "Intrusive · Median · Floor (dBA)" to sky
            ),
            Triple(
                "8-HOUR TWA",
                String.format(Locale.US, "%.1f dBA", session.twa8hDb),
                String.format(Locale.US, "Criterion %.0f dBA / %.0f dB ER", session.standard.criterionDb, session.standard.exchangeRateDb) to amber
            ),
            if (session.kind == SessionKind.OVERNIGHT_SNORE) {
                Triple(
                    "SNORE TELEMETRY",
                    String.format(Locale.US, "%.1f /hr", session.snoreIndexPerHr),
                    String.format(Locale.US, "%d events · Quiet %.0f%%", session.snoreEventsCount, session.quietRatioPct) to emerald
                )
            } else {
                Triple(
                    "CHAIN INTEGRITY",
                    if (session.chainValid) "VERIFIED" else "ALERT",
                    "SHA-256 Tamper-Evident Log" to if (session.chainValid) emerald else redAlert
                )
            }
        )

        val kLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 20f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        val kValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 38f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val kFootPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 20f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        for (idx in cards.indices) {
            val col = idx % 2
            val row = idx / 2
            val left = 64f + col * (gridW + 24f)
            val top = 486f + row * (gridH + 22f)
            val rect = RectF(left, top, left + gridW, top + gridH)
            canvas.drawRoundRect(rect, 22f, 22f, cardFill)
            canvas.drawRoundRect(rect, 22f, 22f, cardStroke)

            val (label, value, footPair) = cards[idx]
            kLabelPaint.color = footPair.second
            canvas.drawText(label, left + 26f, top + 40f, kLabelPaint)
            canvas.drawText(value, left + 26f, top + 92f, kValPaint)
            canvas.drawText(footPair.first.take(36), left + 26f, top + 128f, kFootPaint)
        }

        // Section 3: 30-Band ISO 266 Average 1/3-Octave Spectrum Card
        val rtaRect = RectF(64f, 836f, width - 64f, 1148f)
        canvas.drawRoundRect(rtaRect, 26f, 26f, cardFill)
        canvas.drawRoundRect(rtaRect, 26f, 26f, cardStroke)

        kLabelPaint.color = pinkBright
        canvas.drawText("ISO 266 1/3-OCTAVE AVERAGE SPECTRUM (25 Hz – 20 kHz)", 92f, 882f, kLabelPaint)

        val plotRect = RectF(96f, 906f, width - 96f, 1094f)
        val bandCount = minOf(30, avgThirdOctaveBandsDb.size)
        val barSpacing = 6f
        val barWidth = (plotRect.width() - barSpacing * (bandCount - 1)) / bandCount.coerceAtLeast(1)
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        for (i in 0 until bandCount) {
            val db = avgThirdOctaveBandsDb[i].coerceIn(15f, 115f)
            val frac = ((db - 15f) / 100f).coerceIn(0.03f, 1f)
            val x = plotRect.left + i * (barWidth + barSpacing)
            val topY = plotRect.bottom - frac * plotRect.height()
            barPaint.color = when {
                db >= 85f -> redAlert
                db >= 70f -> amber
                else -> hotPink
            }
            canvas.drawRoundRect(RectF(x, topY, x + barWidth, plotRect.bottom), 4f, 4f, barPaint)
        }

        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 17f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val labelIndices = listOf(0 to "25Hz", 6 to "100Hz", 13 to "500Hz", 16 to "1k", 22 to "4k", 28 to "16k")
        for ((bi, lbl) in labelIndices) {
            val x = plotRect.left + bi * (barWidth + barSpacing)
            canvas.drawText(lbl, x, plotRect.bottom + 28f, axisPaint)
        }

        // Section 4: SHA-256 Chain Root Hash Box
        val hashRect = RectF(64f, 1172f, width - 64f, 1264f)
        canvas.drawRoundRect(hashRect, 18f, 18f, cardFill)
        canvas.drawRoundRect(hashRect, 18f, 18f, cardStroke)

        val hashTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (session.chainValid) emerald else redAlert
            textSize = 19f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText(
            if (session.chainValid) "SHA-256 CHAIN ROOT (VERIFIED)" else "SHA-256 CHAIN ROOT (INTEGRITY ALERT)",
            90f,
            1208f,
            hashTitle
        )
        val hashVal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#E2E8F0".toColorInt()
            textSize = 18f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText(session.rootHashHex.take(64), 90f, 1242f, hashVal)

        // Footer
        val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#64748B".toColorInt()
            textSize = 20f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText("Log Suite · SonicLog v1.0.0 · Local-First Acoustic Engineering Lab", 64f, 1312f, footPaint)

        val outDir = File(context.cacheDir, "cards").apply { mkdirs() }
        val file = File(outDir, "SonicLog_Compliance_${session.id}.png")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bmp.recycle()
        return file
    }
}

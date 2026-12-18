package com.soniclog.acoustics.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soniclog.acoustics.domain.EdcPoint
import com.soniclog.acoustics.ui.theme.SonicColors
import java.util.Locale

/**
 * 250-degree precision OLED SPL Arc Gauge with Hot Pink -> Amber -> Red thresholds.
 */
@Composable
fun SplArcGauge(
    currentDb: Double,
    unitLabel: String,
    timeCode: String,
    laeqDb: Double,
    modifier: Modifier = Modifier
) {
    val fraction = ((currentDb - 20.0) / 100.0).toFloat().coerceIn(0f, 1f)
    val gaugeColor = SonicColors.forSplDb(currentDb)
    val trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)

    Box(
        modifier = modifier.size(216.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(216.dp)) {
            val strokePx = 18.dp.toPx()
            val inset = strokePx / 2f + 6f
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
            val topLeft = Offset(inset, inset)

            // Background arc track (145° to +250° sweep)
            drawArc(
                color = trackColor,
                startAngle = 145f,
                sweepAngle = 250f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Active Hot Pink / status arc
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        SonicColors.Emerald,
                        SonicColors.HotPink,
                        SonicColors.Amber,
                        SonicColors.RedAlert
                    )
                ),
                startAngle = 145f,
                sweepAngle = (fraction * 250f).coerceAtLeast(3f),
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = String.format(Locale.US, "%.1f", currentDb.coerceIn(0.0, 150.0)),
                fontSize = 44.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = gaugeColor
            )
            Text(
                text = "$unitLabel ($timeCode)",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                color = SonicColors.PinkBright
            )
            Text(
                text = String.format(Locale.US, "LAeq %.1f", laeqDb),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Rolling SPL History Strip Canvas with 85 dBA (EU/NIOSH) & 90 dBA (OSHA) reference lines.
 */
@Composable
fun SplHistoryStripCanvas(
    historyDb: List<Float>,
    criterionDb: Double,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(92.dp)
    ) {
        val minDb = 20f
        val maxDb = 115f
        val span = maxDb - minDb

        fun yForDb(db: Float): Float {
            val f = ((db - minDb) / span).coerceIn(0f, 1f)
            return size.height * (1f - f)
        }

        // Horizontal grid lines at 40, 60, 80, 100 dB
        for (lvl in listOf(40f, 60f, 80f, 100f)) {
            val y = yForDb(lvl)
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }

        // Criterion dashed threshold line (85 or 90 dBA)
        val critY = yForDb(criterionDb.toFloat())
        drawLine(
            color = SonicColors.Amber.copy(alpha = 0.85f),
            start = Offset(0f, critY),
            end = Offset(size.width, critY),
            strokeWidth = 2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
        )

        if (historyDb.size < 2) return@Canvas

        val linePath = Path()
        val fillPath = Path()
        val dx = size.width / (historyDb.size - 1).coerceAtLeast(1)

        historyDb.forEachIndexed { idx, db ->
            val x = idx * dx
            val y = yForDb(db)
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, size.height)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(size.width, size.height)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(SonicColors.HotPink.copy(alpha = 0.35f), Color.Transparent)
            )
        )
        drawPath(
            path = linePath,
            color = SonicColors.HotPink,
            style = Stroke(width = 3f, cap = StrokeCap.Round)
        )
    }
}

/**
 * 30-Band ISO 266 1/3-Octave RTA Canvas (25 Hz – 20 kHz) with floating Peak-Hold markers.
 */
@Composable
fun ThirdOctaveRtaCanvas(
    bandsDb: FloatArray,
    peakHoldDb: List<Float>,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(176.dp)
    ) {
        val minDb = 15f
        val maxDb = 115f
        val span = maxDb - minDb
        val n = minOf(30, bandsDb.size).coerceAtLeast(1)

        for (lvl in listOf(30f, 50f, 70f, 90f)) {
            val y = size.height * (1f - ((lvl - minDb) / span))
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }

        val gap = 3.dp.toPx()
        val barW = ((size.width - gap * (n - 1)) / n).coerceAtLeast(2f)

        for (i in 0 until n) {
            val db = bandsDb[i].coerceIn(minDb, maxDb)
            val frac = ((db - minDb) / span).coerceIn(0.02f, 1f)
            val x = i * (barW + gap)
            val topY = size.height * (1f - frac)
            val barColor = when {
                db >= 85f -> SonicColors.RedAlert
                db >= 70f -> SonicColors.Amber
                i >= 27 -> SonicColors.Sky // 12.5-20 kHz high-frequency / ultrasonic edge
                else -> SonicColors.HotPink
            }
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, topY),
                size = Size(barW, size.height - topY),
                cornerRadius = CornerRadius(3f, 3f)
            )

            // Peak hold cap
            val pk = peakHoldDb.getOrNull(i) ?: db
            val pkFrac = ((pk.coerceIn(minDb, maxDb) - minDb) / span).coerceIn(0.02f, 1f)
            val pkY = size.height * (1f - pkFrac)
            drawLine(
                color = SonicColors.PinkGlow,
                start = Offset(x, pkY),
                end = Offset(x + barW, pkY),
                strokeWidth = 2.5f
            )
        }
    }
}

/**
 * Scrolling Live Waterfall Spectrogram Canvas (48 time rows × 30 ISO 1/3-octave frequency columns).
 */
@Composable
fun WaterfallSpectrogramCanvas(
    rows: List<FloatArray>,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(144.dp)
    ) {
        drawRect(color = Color(0xFF060205))
        if (rows.isEmpty()) return@Canvas

        val maxRows = 48
        val cols = 30
        val cellW = size.width / cols
        val cellH = size.height / maxRows

        // Draw newest row at the top scrolling downward
        val count = rows.size.coerceAtMost(maxRows)
        for (rIdx in 0 until count) {
            val row = rows[rows.size - 1 - rIdx]
            val y = rIdx * cellH
            for (c in 0 until minOf(cols, row.size)) {
                val norm = ((row[c] - 20f) / 80f).coerceIn(0f, 1f)
                val color = spectrogramColor(norm)
                drawRect(
                    color = color,
                    topLeft = Offset(c * cellW, y),
                    size = Size(cellW + 0.8f, cellH + 0.8f)
                )
            }
        }
    }
}

private fun spectrogramColor(norm: Float): Color = when {
    norm < 0.20f -> Color(0xFF0A0208).copy(alpha = 1f)
    norm < 0.45f -> Color(
        red = 0.25f + (norm - 0.20f) * 2.2f,
        green = 0.04f,
        blue = 0.22f + (norm - 0.20f) * 1.4f
    )
    norm < 0.72f -> Color(
        red = 0.80f + (norm - 0.45f) * 0.7f,
        green = 0.14f + (norm - 0.45f) * 1.2f,
        blue = 0.56f - (norm - 0.45f) * 0.9f
    )
    else -> Color(
        red = 1.0f,
        green = (0.48f + (norm - 0.72f) * 1.85f).coerceAtMost(1f),
        blue = (0.32f + (norm - 0.72f) * 2.4f).coerceAtMost(1f)
    )
}

/**
 * ISO 3382 Schroeder Energy Decay Curve (EDC) Canvas with -5 / -25 / -35 dB reference markers.
 */
@Composable
fun SchroederEdcCanvas(
    edcPoints: List<EdcPoint>,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(148.dp)
    ) {
        val minDb = -60.0
        val maxDb = 0.0
        fun yForDb(db: Double): Float {
            val f = ((db - minDb) / (maxDb - minDb)).coerceIn(0.0, 1.0)
            return size.height * (1f - f.toFloat())
        }

        for (db in listOf(-10.0, -20.0, -30.0, -40.0, -50.0)) {
            val y = yForDb(db)
            drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }

        // ISO 3382 T20/T30 regression gates (-5 dB, -25 dB, -35 dB)
        for ((db, col) in listOf(-5.0 to SonicColors.Emerald, -25.0 to SonicColors.Amber, -35.0 to SonicColors.Sky)) {
            val y = yForDb(db)
            drawLine(
                color = col.copy(alpha = 0.75f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.6f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
            )
        }

        if (edcPoints.size < 2) return@Canvas
        val maxT = edcPoints.last().timeSec.coerceAtLeast(0.05)
        val path = Path()
        edcPoints.forEachIndexed { idx, p ->
            val x = ((p.timeSec / maxT).coerceIn(0.0, 1.0) * size.width).toFloat()
            val y = yForDb(p.levelDb)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = SonicColors.HotPink,
            style = Stroke(width = 3.5f, cap = StrokeCap.Round)
        )
    }
}

/**
 * YIN Instrument Tuner Cents Deviation Bar (-50¢ .. 0¢ .. +50¢).
 */
@Composable
fun PitchCentsMeterCanvas(
    cents: Double,
    detected: Boolean,
    modifier: Modifier = Modifier
) {
    val track = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(26.dp)
    ) {
        val midX = size.width / 2f
        val cy = size.height / 2f

        // Track
        drawLine(track, Offset(12f, cy), Offset(size.width - 12f, cy), strokeWidth = 6f, cap = StrokeCap.Round)
        // Center 0¢ marker
        drawLine(SonicColors.Emerald, Offset(midX, 2f), Offset(midX, size.height - 2f), strokeWidth = 3f)

        if (!detected) return@Canvas
        val norm = (cents / 50.0).toFloat().coerceIn(-1f, 1f)
        val needleX = midX + norm * (size.width / 2f - 16f)
        val indicatorColor = when {
            kotlin.math.abs(cents) <= 5.0 -> SonicColors.Emerald
            kotlin.math.abs(cents) <= 18.0 -> SonicColors.Amber
            else -> SonicColors.HotPink
        }
        drawCircle(color = indicatorColor, radius = 9f, center = Offset(needleX, cy))
    }
}

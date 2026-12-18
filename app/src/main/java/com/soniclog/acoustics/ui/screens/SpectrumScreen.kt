package com.soniclog.acoustics.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soniclog.acoustics.R
import com.soniclog.acoustics.SonicLogContainer
import com.soniclog.acoustics.data.model.DemoScenario
import com.soniclog.acoustics.data.model.FftSize
import com.soniclog.acoustics.data.model.WindowFunction
import com.soniclog.acoustics.data.prefs.SonicLogSettings
import com.soniclog.acoustics.ui.components.PitchCentsMeterCanvas
import com.soniclog.acoustics.ui.components.ThirdOctaveRtaCanvas
import com.soniclog.acoustics.ui.components.WaterfallSpectrogramCanvas
import com.soniclog.acoustics.ui.labelRes
import com.soniclog.acoustics.ui.theme.SonicColors
import com.soniclog.acoustics.util.FormatUtils
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun SpectrumScreen(
    container: SonicLogContainer,
    settings: SonicLogSettings,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val live by container.acousticController.state.collectAsStateWithLifecycle()
    val spectrum = live.spectrum
    val bands = spectrum?.thirdOctaveBandsDb ?: FloatArray(30) { 18f }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.spectrum_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = SonicColors.PinkBright
                )
                if (!live.isRunning) {
                    Button(
                        onClick = { container.acousticController.startDemoScenario(DemoScenario.COIL_WHINE_18_4KHZ) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(stringResource(R.string.action_demo_coil_whine), fontSize = 11.sp)
                    }
                }
            }
        }

        // FFT & Window Configuration
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FftSize.entries.forEach { sz ->
                    FilterChip(
                        selected = settings.fftSize == sz,
                        onClick = { scope.launch { container.settingsRepository.setFftSize(sz) } },
                        label = { Text("FFT ${sz.samples}", fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                    )
                }
                WindowFunction.entries.forEach { wf ->
                    FilterChip(
                        selected = settings.windowFunction == wf,
                        onClick = { scope.launch { container.settingsRepository.setWindowFunction(wf) } },
                        label = { Text(stringResource(wf.labelRes()), fontSize = 11.sp) }
                    )
                }
            }
        }

        // 30-Band ISO 266 1/3-Octave RTA Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, SonicColors.HotPink.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.GraphicEq, null, tint = SonicColors.HotPink, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.rta_card_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        OutlinedButton(
                            onClick = { container.acousticController.resetRtaPeakHold() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Filled.Refresh, null, Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.action_clear_peaks), fontSize = 10.sp)
                        }
                    }

                    ThirdOctaveRtaCanvas(
                        bandsDb = bands,
                        peakHoldDb = live.rtaPeakHoldDb
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        listOf("25Hz", "100", "400", "1k", "4k", "12.5k", "20k").forEach { lbl ->
                            Text(
                                text = lbl,
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Peak: ${FormatUtils.formatFreq(spectrum?.peakFreqHz ?: 0.0)} (${FormatUtils.formatDb(spectrum?.peakDb ?: 0.0)} dB)",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = SonicColors.PinkBright
                        )
                        Text(
                            text = if (settings.activeCalProfileName.isNotBlank()) ".cal: ${settings.activeCalProfileName.take(18)}" else "Flat MEMS",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Live Waterfall Spectrogram
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.waterfall_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    WaterfallSpectrogramCanvas(rows = live.spectrogramRows)
                    Text(
                        text = "25 Hz ─────────────────────────────── 20 kHz (1/3-Octave Thermal Map)",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 16-22 kHz Ultrasonic / Coil-Whine / Switching PSU Detector
        item {
            val ultra = spectrum?.ultrasonic
            val detected = ultra?.detected == true
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, if (detected) SonicColors.Amber else MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.Warning,
                                null,
                                tint = if (detected) SonicColors.Amber else SonicColors.Sky,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.ultrasonic_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Surface(
                            color = (if (detected) SonicColors.Amber else SonicColors.Emerald).copy(alpha = 0.18f),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Text(
                                text = ultra?.classification ?: "Idle",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = if (detected) SonicColors.Amber else SonicColors.Emerald
                            )
                        }
                    }
                    Text(
                        text = String.format(
                            Locale.US,
                            "Peak: %s (%.1f dB) · Floor: %.1f dB · Prominence: +%.1f dB",
                            FormatUtils.formatFreq(ultra?.peakFreqHz ?: 0.0),
                            ultra?.peakDb ?: 0.0,
                            ultra?.floorDb ?: 0.0,
                            ultra?.prominenceDb ?: 0.0
                        ),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // Acoustic RPM & 50/60 Hz Harmonic Tachometer
        item {
            val rpm = spectrum?.rpm
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Speed, null, tint = SonicColors.Sky, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.rpm_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = rpm?.mainsHumDetectedHz?.let { "AC ${it} Hz HUM" } ?: "No Mains Hum",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (rpm?.mainsHumDetectedHz != null) SonicColors.Amber else SonicColors.Emerald
                        )
                    }

                    Text(
                        text = String.format(
                            Locale.US,
                            "%.0f RPM  (Peak %s ÷ %d blades)",
                            rpm?.estimatedRpm ?: 0.0,
                            FormatUtils.formatFreq(rpm?.dominantFreqHz ?: 0.0),
                            settings.rpmBladeCount
                        ),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = SonicColors.Sky
                    )

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(1, 2, 3, 4, 5, 7, 9, 11).forEach { blades ->
                            FilterChip(
                                selected = settings.rpmBladeCount == blades,
                                onClick = { scope.launch { container.settingsRepository.setRpmBladeCount(blades) } },
                                label = { Text("${blades}B", fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                            )
                        }
                    }
                }
            }
        }

        // YIN Fundamental Pitch & Instrument Tuner
        item {
            val pitch = spectrum?.pitch
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.MusicNote, null, tint = SonicColors.HotPink, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.tuner_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = String.format(Locale.US, "Conf %.0f%%", (pitch?.confidence ?: 0.0) * 100.0),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Text(
                            text = if (pitch?.detected == true) pitch.noteName else "--",
                            fontSize = 36.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = if (pitch?.detected == true) SonicColors.HotPink else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = if (pitch?.detected == true) FormatUtils.formatFreq(pitch.fundamentalHz) else "-- Hz",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = if (pitch?.detected == true) {
                                    String.format(Locale.US, "%+.1f ¢", pitch.centsDeviation)
                                } else "0.0 ¢",
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = SonicColors.Emerald
                            )
                        }
                    }

                    PitchCentsMeterCanvas(
                        cents = pitch?.centsDeviation ?: 0.0,
                        detected = pitch?.detected == true
                    )
                }
            }
        }
    }
}

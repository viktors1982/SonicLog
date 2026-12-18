package com.soniclog.acoustics.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soniclog.acoustics.R
import com.soniclog.acoustics.SonicLogContainer
import com.soniclog.acoustics.data.model.DemoScenario
import com.soniclog.acoustics.data.model.DosimeterStandard
import com.soniclog.acoustics.data.model.FrequencyWeighting
import com.soniclog.acoustics.data.model.SessionKind
import com.soniclog.acoustics.data.model.TimeWeighting
import com.soniclog.acoustics.data.prefs.SonicLogSettings
import com.soniclog.acoustics.service.AcousticTelemetryService
import com.soniclog.acoustics.ui.components.SplArcGauge
import com.soniclog.acoustics.ui.components.SplHistoryStripCanvas
import com.soniclog.acoustics.ui.labelRes
import com.soniclog.acoustics.ui.theme.SonicColors
import com.soniclog.acoustics.util.FormatUtils
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun MeterDoseScreen(
    container: SonicLogContainer,
    settings: SonicLogSettings,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val live by container.acousticController.state.collectAsStateWithLifecycle()

    val micDeniedMsg = stringResource(R.string.msg_mic_permission_denied)

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            container.acousticController.startLiveMicrophone()
        } else {
            scope.launch { snackbarHostState.showSnackbar(micDeniedMsg) }
        }
    }

    val bgPermissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] ?: container.acousticController.hasRecordAudioPermission()
        if (micOk) {
            AcousticTelemetryService.start(
                context = context,
                title = "Background Noise Dosimeter",
                kind = SessionKind.DOSIMETER_EVIDENCE
            )
        } else {
            scope.launch { snackbarHostState.showSnackbar(micDeniedMsg) }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header & Calibration Tier Badge
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.meter_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = SonicColors.PinkBright
                        )
                        Surface(
                            color = SonicColors.HotPink.copy(alpha = 0.16f),
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, SonicColors.HotPink.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "0 INTERNET · ZERO PCM",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = SonicColors.PinkBright
                            )
                        }
                    }

                    // Calibration Tier & Active Audio Path Badge
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Filled.VerifiedUser,
                                    contentDescription = null,
                                    tint = SonicColors.HotPink,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(live.calibrationTier.labelRes()),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Text(
                                text = "${live.activeAudioSourceLabel} · ${String.format(Locale.US, "%+.1f dB", live.effectiveCalibrationOffsetDb)}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Live Mic / Stop / Background Service Controls
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (live.isRunning && !live.isDemoMode) {
                                if (live.isForegroundServiceActive) {
                                    AcousticTelemetryService.stop(context)
                                } else {
                                    container.acousticController.stopCapture()
                                }
                            } else if (container.acousticController.hasRecordAudioPermission()) {
                                container.acousticController.startLiveMicrophone()
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        modifier = Modifier.weight(1.3f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (live.isRunning && !live.isDemoMode) SonicColors.RedAlert else SonicColors.HotPink
                        )
                    ) {
                        Icon(
                            if (live.isRunning && !live.isDemoMode) Icons.Filled.MicOff else Icons.Filled.Mic,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (live.isRunning && !live.isDemoMode) {
                                stringResource(R.string.action_stop_mic)
                            } else {
                                stringResource(R.string.action_start_mic)
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            if (live.isForegroundServiceActive) {
                                AcousticTelemetryService.stop(context)
                            } else {
                                val perms = buildList {
                                    add(Manifest.permission.RECORD_AUDIO)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }.toTypedArray()
                                bgPermissionsLauncher.launch(perms)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            if (live.isForegroundServiceActive) Icons.Filled.Stop else Icons.Filled.NotificationsActive,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (live.isForegroundServiceActive) {
                                stringResource(R.string.action_stop_bg)
                            } else {
                                stringResource(R.string.action_bg_dosimeter)
                            },
                            fontSize = 11.sp
                        )
                    }
                }
            }

            // Hero SPL Arc Gauge + History Strip Card
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, SonicColors.HotPink.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SplArcGauge(
                            currentDb = live.spl.instantWeightedDb,
                            unitLabel = settings.frequencyWeighting.unitLabel,
                            timeCode = settings.timeWeighting.shortCode,
                            laeqDb = live.spl.laeqDb
                        )

                        // Weighting chips row
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FrequencyWeighting.entries.forEach { fw ->
                                FilterChip(
                                    selected = settings.frequencyWeighting == fw,
                                    onClick = { scope.launch { container.settingsRepository.setFrequencyWeighting(fw) } },
                                    label = { Text(fw.unitLabel, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            TimeWeighting.entries.forEach { tw ->
                                FilterChip(
                                    selected = settings.timeWeighting == tw,
                                    onClick = { scope.launch { container.settingsRepository.setTimeWeighting(tw) } },
                                    label = { Text(stringResource(tw.labelRes()), fontSize = 11.sp) }
                                )
                            }
                        }

                        SplHistoryStripCanvas(
                            historyDb = live.splHistoryDb,
                            criterionDb = settings.dosimeterStandard.criterionDb
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "dBA %.1f · dBC %.1f · dBZ %.1f",
                                    live.spl.instantDba, live.spl.instantDbc, live.spl.instantDbz
                                ),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = FormatUtils.formatDurationSec(live.spl.elapsedSeconds),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = SonicColors.PinkBright
                            )
                        }
                    }
                }
            }

            // IEC 61672 Live Statistics Grid (LAeq, LCpeak, Lmax/Lmin, L10/L50/L90)
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.meter_stats_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            OutlinedButton(
                                onClick = { container.acousticController.resetDosimeterAndPeaks() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Filled.Refresh, null, Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.action_reset), fontSize = 11.sp)
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile("LAeq", "${FormatUtils.formatDb(live.spl.laeqDb)} dBA", SonicColors.HotPink, Modifier.weight(1f))
                            MetricTile("LCpeak", "${FormatUtils.formatDb(live.spl.lcPeakDb)} dBC", SonicColors.Amber, Modifier.weight(1f))
                            MetricTile("Lmax / Lmin", "${FormatUtils.formatDb(live.spl.lMaxDb, 0)} / ${FormatUtils.formatDb(live.spl.lMinDb, 0)}", SonicColors.Sky, Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile("L10 (Peak 10%)", "${FormatUtils.formatDb(live.spl.l10Db)} dB", SonicColors.PinkBright, Modifier.weight(1f))
                            MetricTile("L50 (Median)", "${FormatUtils.formatDb(live.spl.l50Db)} dB", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                            MetricTile("L90 (Floor)", "${FormatUtils.formatDb(live.spl.l90Db)} dB", SonicColors.Emerald, Modifier.weight(1f))
                        }
                    }
                }
            }

            // NIOSH / EU / Latvia vs OSHA Noise Dosimeter Card
            item {
                val doseColor = SonicColors.forDosePct(live.spl.dosePct)
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, doseColor.copy(alpha = 0.55f))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.dosimeter_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DosimeterStandard.entries.forEach { std ->
                                FilterChip(
                                    selected = settings.dosimeterStandard == std,
                                    onClick = { scope.launch { container.settingsRepository.setDosimeterStandard(std) } },
                                    label = { Text(stringResource(std.labelRes()), fontSize = 11.sp) }
                                )
                            }
                        }

                        LinearProgressIndicator(
                            progress = { (live.spl.dosePct / 100.0).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(10.dp),
                            color = doseColor,
                            trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                        )

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile(
                                label = stringResource(R.string.dosimeter_daily_dose),
                                value = "${FormatUtils.formatDb(live.spl.dosePct, 2)} %",
                                valueColor = doseColor,
                                modifier = Modifier.weight(1f)
                            )
                            MetricTile(
                                label = stringResource(R.string.dosimeter_twa_8h),
                                value = "${FormatUtils.formatDb(live.spl.twa8hDb)} dBA",
                                valueColor = SonicColors.PinkBright,
                                modifier = Modifier.weight(1f)
                            )
                            MetricTile(
                                label = stringResource(R.string.dosimeter_safe_time),
                                value = FormatUtils.formatSafeHours(live.spl.remainingSafeExposureHours),
                                valueColor = SonicColors.Emerald,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 1-Tap Live Acoustic Demo Simulator Scenarios
            item {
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
                                Icon(Icons.Filled.PlayCircle, null, tint = SonicColors.HotPink, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.demo_sim_live_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (live.isDemoMode) {
                                OutlinedButton(
                                    onClick = { container.acousticController.stopCapture() },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                ) {
                                    Text(stringResource(R.string.action_stop_demo), fontSize = 11.sp)
                                }
                            }
                        }
                        Text(
                            text = stringResource(R.string.demo_sim_live_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DemoScenario.entries.forEach { scenario ->
                                FilterChip(
                                    selected = live.isDemoMode && live.activeDemoScenario == scenario,
                                    onClick = { container.acousticController.startDemoScenario(scenario) },
                                    label = { Text(stringResource(scenario.labelRes()), fontSize = 11.sp) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = valueColor,
                maxLines = 1
            )
        }
    }
}

package com.soniclog.acoustics.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soniclog.acoustics.BuildConfig
import com.soniclog.acoustics.R
import com.soniclog.acoustics.SonicLogContainer
import com.soniclog.acoustics.data.model.AppThemeMode
import com.soniclog.acoustics.data.prefs.SonicLogSettings
import com.soniclog.acoustics.domain.CalFileParser
import com.soniclog.acoustics.ui.labelRes
import com.soniclog.acoustics.ui.theme.SonicColors
import com.soniclog.acoustics.util.AppLanguage
import com.soniclog.acoustics.util.AppLocaleManager
import com.soniclog.acoustics.widget.SonicLogGlanceWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun SettingsScreen(
    container: SonicLogContainer,
    settings: SonicLogSettings,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val isLatvian = remember(context.resources.configuration) { AppLocaleManager.isLatvianActive(context) }

    val zeroInternetVerified = remember { container.verifyZeroInternetPermission() }
    val vitalLogInstalled = remember {
        container.isPackageInstalled("com.vitallog.health") || container.isPackageInstalled("com.vitallog.health.debug")
    }
    val calProfiles by container.repository.calProfilesDescFlow.collectAsStateWithLifecycle(emptyList())
    var currentLanguage by remember { mutableStateOf(AppLocaleManager.getCurrentLanguage(context)) }
    val loghubMissingMsg = stringResource(R.string.settings_loghub_missing)

    val calFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(512_000) }
                }.getOrNull()
            }
            if (raw.isNullOrBlank()) {
                snackbarHostState.showSnackbar("Unable to read .cal file")
            } else {
                val parsed = CalFileParser.parse(raw, fallbackName = "Imported USB-C .cal")
                if (parsed.points.size < 2) {
                    snackbarHostState.showSnackbar("Invalid .cal table (need >=2 freq-dB rows)")
                } else {
                    withContext(Dispatchers.IO) {
                        container.repository.saveCalProfile(parsed, uri.lastPathSegment ?: "mic.cal", activateImmediately = true)
                    }
                    snackbarHostState.showSnackbar("Activated ${parsed.name} (${parsed.points.size} pts)")
                }
            }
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
            item {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = SonicColors.PinkBright
                )
            }

            // 1. Guided Calibration Offset (-20..+20 dB) & UNPROCESSED Audio Path
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, SonicColors.HotPink.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Tune, null, tint = SonicColors.HotPink, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.cal_section_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = stringResource(R.string.cal_section_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = String.format(Locale.US, "Calibration Offset: %+.1f dB", settings.calibrationOffsetDb),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = SonicColors.HotPink
                        )
                        Slider(
                            value = settings.calibrationOffsetDb.toFloat(),
                            onValueChange = { v ->
                                val snapped = (kotlin.math.round(v * 2.0) / 2.0)
                                scope.launch { container.settingsRepository.setCalibrationOffsetDb(snapped) }
                            },
                            valueRange = -20f..20f
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch { container.settingsRepository.setCalibrationOffsetDb(settings.calibrationOffsetDb - 0.5) }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("-0.5 dB", fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                            OutlinedButton(
                                onClick = {
                                    scope.launch { container.settingsRepository.setCalibrationOffsetDb(0.0) }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("0.0 dB", fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                            OutlinedButton(
                                onClick = {
                                    scope.launch { container.settingsRepository.setCalibrationOffsetDb(settings.calibrationOffsetDb + 0.5) }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("+0.5 dB", fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.cal_prefer_unprocessed), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    stringResource(R.string.cal_prefer_unprocessed_desc),
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = settings.preferUnprocessedAudio,
                                onCheckedChange = { enabled ->
                                    scope.launch { container.settingsRepository.setPreferUnprocessedAudio(enabled) }
                                }
                            )
                        }
                    }
                }
            }

            // 2. USB-C .cal Measurement Microphone Profile Manager (Dayton UMM-6 / MiniDSP UMIK-1)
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
                            text = stringResource(R.string.cal_file_section_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { calFilePicker.launch(arrayOf("text/*", "application/octet-stream", "*/*")) },
                                modifier = Modifier.weight(1.1f)
                            ) {
                                Icon(Icons.Filled.FileOpen, null, Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.cal_import_btn), fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val parsed = CalFileParser.parse(
                                            CalFileParser.builtInSampleUmik1CalText(),
                                            fallbackName = "MiniDSP UMIK-1 (Sample)"
                                        )
                                        withContext(Dispatchers.IO) {
                                            container.repository.saveCalProfile(parsed, "umik1_sample.cal", activateImmediately = true)
                                        }
                                        snackbarHostState.showSnackbar("Activated sample UMIK-1 .cal profile")
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.cal_load_sample_btn), fontSize = 11.sp)
                            }
                        }

                        if (settings.activeCalProfileId > 0L) {
                            OutlinedButton(
                                onClick = { scope.launch { container.settingsRepository.setActiveCalProfile(0L, "") } },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Disable Active .cal (${settings.activeCalProfileName})", fontSize = 11.sp)
                            }
                        }

                        calProfiles.forEach { prof ->
                            val isActive = settings.activeCalProfileId == prof.id
                            Surface(
                                color = if (isActive) SonicColors.HotPink.copy(alpha = 0.14f) else MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                                shape = MaterialTheme.shapes.small,
                                border = BorderStroke(1.dp, if (isActive) SonicColors.HotPink else MaterialTheme.colorScheme.outline)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(prof.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            String.format(
                                                Locale.US,
                                                "%d pts · %.0f–%.0f Hz · Sens %+.2f dB",
                                                prof.pointCount, prof.minFreqHz, prof.maxFreqHz, prof.sensitivityOffsetDb
                                            ),
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (!isActive) {
                                        OutlinedButton(
                                            onClick = { scope.launch { container.settingsRepository.setActiveCalProfile(prof.id, prof.name) } },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) { Text("Use", fontSize = 10.sp) }
                                    }
                                    IconButton(onClick = { scope.launch { container.repository.deleteCalProfile(prof.id) } }) {
                                        Icon(Icons.Filled.Delete, null, Modifier.size(16.dp), tint = SonicColors.Slate)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. 1-Tap Acoustic Demo Simulator Dataset
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.PlayCircle, null, tint = SonicColors.HotPink)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.demo_section_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            text = stringResource(R.string.demo_section_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            container.repository.loadDemoSessionsAndArtifacts(isLatvian)
                                        }
                                        runCatching { SonicLogGlanceWidget.refreshAll(context) }
                                        snackbarHostState.showSnackbar("Acoustic demo dataset populated")
                                    }
                                },
                                modifier = Modifier.weight(1.2f)
                            ) {
                                Text(stringResource(R.string.demo_load_btn), fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { container.repository.clearAllData() }
                                        runCatching { SonicLogGlanceWidget.refreshAll(context) }
                                        snackbarHostState.showSnackbar("All local SonicLog records cleared")
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.demo_clear_btn), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            // 4. Triple-Layer Zero-Internet Self-Audit
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, if (zeroInternetVerified) SonicColors.Emerald else SonicColors.RedAlert)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Security, null, tint = SonicColors.Emerald, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.privacy_audit_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        AuditRow("Manifest tools:node=\"remove\" (INTERNET & NETWORK)", true)
                        AuditRow("Runtime PackageManager Self-Audit (0 INTERNET)", zeroInternetVerified)
                        AuditRow("ZERO Voice / PCM Audio Disk Persistence", true)
                        AuditRow("VitalLog Sleep Synergy Installed", vitalLogInstalled)
                    }
                }
            }

            // 5. Theme, Bilingual Language Switcher & LogHub Auto-Updater
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AppThemeMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = settings.themeMode == mode,
                                    onClick = { scope.launch { container.settingsRepository.setThemeMode(mode) } },
                                    label = { Text(stringResource(mode.labelRes()), fontSize = 11.sp) }
                                )
                            }
                        }

                        Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppLanguage.entries.forEach { lang ->
                                FilterChip(
                                    selected = currentLanguage == lang,
                                    onClick = {
                                        currentLanguage = lang
                                        AppLocaleManager.setLanguage(context, lang)
                                    },
                                    label = { Text(stringResource(lang.labelRes()), fontSize = 11.sp) }
                                )
                            }
                        }

                        // LogHub Zero-Internet Suite Auto-Updater Trigger
                        OutlinedButton(
                            onClick = {
                                val hubIntent = Intent("com.loghub.suite.ACTION_CHECK_UPDATES").apply {
                                    putExtra("extra_package_id", context.packageName)
                                    putExtra("extra_auto_check", true)
                                }
                                val launched = runCatching {
                                    if (hubIntent.resolveActivity(context.packageManager) != null) {
                                        context.startActivity(hubIntent)
                                        true
                                    } else false
                                }.getOrDefault(false)
                                if (!launched) {
                                    scope.launch { snackbarHostState.showSnackbar(loghubMissingMsg) }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Filled.SystemUpdate, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.settings_updates_loghub), fontSize = 12.sp)
                        }

                        Text(
                            text = "SonicLog v${BuildConfig.VERSION_NAME} (${BuildConfig.APPLICATION_ID}) · 0 INTERNET",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditRow(label: String, passed: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = if (passed) SonicColors.Emerald else SonicColors.Slate,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            fontSize = 11.sp,
            color = if (passed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

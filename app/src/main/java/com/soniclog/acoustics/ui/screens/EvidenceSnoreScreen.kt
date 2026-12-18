package com.soniclog.acoustics.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioManager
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soniclog.acoustics.R
import com.soniclog.acoustics.SonicLogContainer
import com.soniclog.acoustics.data.local.TelemetrySessionEntity
import com.soniclog.acoustics.data.model.EarSide
import com.soniclog.acoustics.data.model.SessionKind
import com.soniclog.acoustics.data.model.SignalWaveform
import com.soniclog.acoustics.domain.ExportDocument
import com.soniclog.acoustics.service.AcousticTelemetryService
import com.soniclog.acoustics.ui.labelRes
import com.soniclog.acoustics.ui.theme.SonicColors
import com.soniclog.acoustics.util.AppLocaleManager
import com.soniclog.acoustics.util.ComplianceCardRenderer
import com.soniclog.acoustics.util.FormatUtils
import com.soniclog.acoustics.widget.SonicLogGlanceWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.pow

@Composable
fun EvidenceSnoreScreen(
    container: SonicLogContainer,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val isLatvian = remember(context.resources.configuration) { AppLocaleManager.isLatvianActive(context) }

    val live by container.acousticController.state.collectAsStateWithLifecycle()
    val sessions by container.repository.sessionsDescFlow.collectAsStateWithLifecycle(emptyList())
    val tinnitusMatches by container.repository.tinnitusMatchesDescFlow.collectAsStateWithLifecycle(emptyList())

    // Tinnitus Matcher State
    var tinnitusNorm by remember { mutableFloatStateOf(0.75f) } // ~5600 Hz on log 250..16000
    var tinnitusGainDbfs by remember { mutableDoubleStateOf(-36.0) }
    var tinnitusEar by remember { mutableStateOf(EarSide.BOTH) }
    val isTinnitusPlaying by container.acousticController.signalPlayer.isPlayingFlow.collectAsStateWithLifecycle()

    val tinnitusFreqHz = remember(tinnitusNorm) {
        250.0 * (16000.0 / 250.0).pow(tinnitusNorm.toDouble())
    }

    var pendingStartKind by remember { mutableStateOf<SessionKind?>(null) }
    val micDeniedMsg = stringResource(R.string.msg_mic_permission_denied)

    val fgPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] ?: container.acousticController.hasRecordAudioPermission()
        val kind = pendingStartKind
        pendingStartKind = null
        if (micOk && kind != null) {
            val title = if (kind == SessionKind.OVERNIGHT_SNORE) {
                "Overnight Snore Telemetry"
            } else {
                "SHA-256 Noise Evidence Log"
            }
            AcousticTelemetryService.start(context, title, kind)
        } else if (!micOk) {
            scope.launch { snackbarHostState.showSnackbar(micDeniedMsg) }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (container.acousticController.signalPlayer.isPlaying) {
                container.acousticController.signalPlayer.stop()
            }
        }
    }

    fun shareDocument(doc: ExportDocument) {
        scope.launch {
            val uri = withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                val f = File(dir, doc.fileName)
                f.writeText(doc.content, Charsets.UTF_8)
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = doc.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, doc.fileName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, doc.fileName))
        }
    }

    fun shareCompliancePng(session: TelemetrySessionEntity) {
        scope.launch {
            val uri = withContext(Dispatchers.IO) {
                val avgBands = container.repository.computeAverageBandsForSession(session.id)
                val file = ComplianceCardRenderer.renderSessionCard(context, session, avgBands)
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "SonicLog Compliance Card")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share OLED Compliance Card"))
        }
    }

    fun requestSessionStart(kind: SessionKind) {
        // If demo mode is currently active, record live directly from the active DSP stream!
        if (live.isDemoMode && live.isRunning) {
            val title = if (kind == SessionKind.OVERNIGHT_SNORE) {
                "Demo Overnight Snore Capture"
            } else {
                "Demo SHA-256 Evidence Capture"
            }
            container.acousticController.startTelemetrySession(title, kind)
            return
        }
        pendingStartKind = kind
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        fgPermLauncher.launch(perms)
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
                    text = stringResource(R.string.evidence_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = SonicColors.PinkBright
                )
            }

            // Privacy Guarantee Banner (ZERO voice/PCM audio stored)
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, SonicColors.Emerald.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Security, null, tint = SonicColors.Emerald)
                        Column {
                            Text(
                                text = stringResource(R.string.evidence_zero_audio_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = SonicColors.Emerald
                            )
                            Text(
                                text = stringResource(R.string.evidence_zero_audio_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Active Recording Controls
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(
                        1.dp,
                        if (live.isRecordingSession) SonicColors.HotPink else MaterialTheme.colorScheme.outline
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (live.isRecordingSession) {
                            Text(
                                text = "● RECORDING: ${live.recordingSessionTitle}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = SonicColors.HotPink
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Chained records: %d · Snore frames: %d · Live LAeq %.1f dBA",
                                    live.recordingRecordCount,
                                    live.recordingSnoreEvents,
                                    live.spl.laeqDb
                                ),
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Button(
                                onClick = {
                                    scope.launch {
                                        if (live.isForegroundServiceActive) {
                                            AcousticTelemetryService.stop(context)
                                        } else {
                                            container.acousticController.stopAndSaveTelemetrySession()
                                        }
                                        snackbarHostState.showSnackbar("SHA-256 session finalized & saved")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = SonicColors.RedAlert)
                            ) {
                                Icon(Icons.Filled.Stop, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_stop_save), fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { requestSessionStart(SessionKind.DOSIMETER_EVIDENCE) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Filled.FiberManualRecord, null, Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_start_evidence), fontSize = 11.sp)
                                }
                                Button(
                                    onClick = { requestSessionStart(SessionKind.OVERNIGHT_SNORE) },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = SonicColors.Violet)
                                ) {
                                    Icon(Icons.Filled.Bedtime, null, Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_start_snore), fontSize = 11.sp)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            container.repository.loadDemoSessionsAndArtifacts(isLatvian)
                                        }
                                        runCatching { SonicLogGlanceWidget.refreshAll(context) }
                                        snackbarHostState.showSnackbar("Loaded demo SHA-256 Evidence, Overnight Snore, RT60 & UMIK-1 .cal")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(R.string.action_load_demo_sessions), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            // Saved SHA-256 Hash-Chained Sessions
            if (sessions.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.evidence_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(sessions, key = { it.id }) { session ->
                    SessionEvidenceCard(
                        session = session,
                        onVerifyChain = {
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    container.repository.verifySessionIntegrity(session.id)
                                }
                                snackbarHostState.showSnackbar(
                                    if (res.isValid) {
                                        "SHA-256 Chain VERIFIED (${res.totalRecords} records, root ${res.rootHashHex.take(12)}…)"
                                    } else {
                                        "CHAIN TAMPER ALERT: ${res.failureReason}"
                                    }
                                )
                            }
                        },
                        onShareMarkdown = {
                            scope.launch {
                                val doc = withContext(Dispatchers.IO) {
                                    container.repository.buildSessionMarkdownExport(session)
                                }
                                shareDocument(doc)
                            }
                        },
                        onShareCsv = {
                            scope.launch {
                                val doc = withContext(Dispatchers.IO) {
                                    container.repository.buildSessionCsvExport(session)
                                }
                                shareDocument(doc)
                            }
                        },
                        onSharePng = { shareCompliancePng(session) },
                        onShareVitalLogJson = {
                            scope.launch {
                                val doc = withContext(Dispatchers.IO) {
                                    container.repository.buildVitalLogSnoreExport(session)
                                }
                                shareDocument(doc)
                            }
                        },
                        onDelete = {
                            scope.launch {
                                withContext(Dispatchers.IO) { container.repository.deleteSession(session.id) }
                                runCatching { SonicLogGlanceWidget.refreshAll(context) }
                            }
                        }
                    )
                }
            }

            // Tinnitus Frequency Matcher & Pure-Tone Screening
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
                            Icon(Icons.Filled.Hearing, null, tint = SonicColors.HotPink, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.tinnitus_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Surface(
                            color = SonicColors.Amber.copy(alpha = 0.14f),
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, SonicColors.Amber.copy(alpha = 0.5f))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Warning, null, tint = SonicColors.Amber, modifier = Modifier.size(16.dp))
                                Text(
                                    text = stringResource(R.string.tinnitus_disclaimer),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Text(
                            text = "Pitch: ${FormatUtils.formatFreq(tinnitusFreqHz)}  ·  Level: ${FormatUtils.formatDb(tinnitusGainDbfs, 0)} dBFS",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = SonicColors.PinkBright
                        )
                        Slider(
                            value = tinnitusNorm,
                            onValueChange = { v ->
                                tinnitusNorm = v
                                val f = 250.0 * (16000.0 / 250.0).pow(v.toDouble())
                                if (isTinnitusPlaying) {
                                    container.acousticController.signalPlayer.updateParameters(
                                        SignalWaveform.SINE, f, tinnitusGainDbfs, tinnitusEar
                                    )
                                }
                            },
                            valueRange = 0f..1f
                        )
                        Slider(
                            value = tinnitusGainDbfs.toFloat(),
                            onValueChange = { g ->
                                tinnitusGainDbfs = g.toDouble()
                                if (isTinnitusPlaying) {
                                    container.acousticController.signalPlayer.updateParameters(
                                        SignalWaveform.SINE, tinnitusFreqHz, tinnitusGainDbfs, tinnitusEar
                                    )
                                }
                            },
                            valueRange = -54f..-14f
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            EarSide.entries.forEach { side ->
                                FilterChip(
                                    selected = tinnitusEar == side,
                                    onClick = {
                                        tinnitusEar = side
                                        if (isTinnitusPlaying) {
                                            container.acousticController.signalPlayer.updateParameters(
                                                SignalWaveform.SINE, tinnitusFreqHz, tinnitusGainDbfs, side
                                            )
                                        }
                                    },
                                    label = { Text(stringResource(side.labelRes()), fontSize = 11.sp) }
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (isTinnitusPlaying) {
                                        container.acousticController.signalPlayer.stop()
                                    } else {
                                        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                                        val volPct = if (am != null) {
                                            val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                            (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / maxV
                                        } else 0
                                        if (volPct >= 70) {
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    context.getString(R.string.msg_high_volume_warning, volPct)
                                                )
                                            }
                                        }
                                        container.acousticController.signalPlayer.start(
                                            scope = scope,
                                            waveform = SignalWaveform.SINE,
                                            frequencyHz = tinnitusFreqHz,
                                            gainDbfs = tinnitusGainDbfs,
                                            earSide = tinnitusEar
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isTinnitusPlaying) SonicColors.RedAlert else SonicColors.HotPink
                                )
                            ) {
                                Icon(if (isTinnitusPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (isTinnitusPlaying) stringResource(R.string.action_stop_tone) else stringResource(R.string.action_play_match), fontSize = 11.sp)
                            }

                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            container.repository.saveTinnitusMatch(
                                                frequencyHz = tinnitusFreqHz,
                                                relativeLevelDbfs = tinnitusGainDbfs,
                                                earSide = tinnitusEar
                                            )
                                        }
                                        snackbarHostState.showSnackbar("Logged tinnitus frequency match")
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.tinnitus_log_btn), fontSize = 11.sp)
                            }
                        }

                        tinnitusMatches.take(4).forEach { tm ->
                            Surface(
                                color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${FormatUtils.formatFreq(tm.frequencyHz)} · ${FormatUtils.formatDb(tm.relativeLevelDbfs, 0)} dBFS · ${tm.earSide.name}",
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    IconButton(onClick = { scope.launch { container.repository.deleteTinnitusMatch(tm.id) } }) {
                                        Icon(Icons.Filled.Delete, null, Modifier.size(15.dp), tint = SonicColors.Slate)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionEvidenceCard(
    session: TelemetrySessionEntity,
    onVerifyChain: () -> Unit,
    onShareMarkdown: () -> Unit,
    onShareCsv: () -> Unit,
    onSharePng: () -> Unit,
    onShareVitalLogJson: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, if (session.chainValid) MaterialTheme.colorScheme.outline else SonicColors.RedAlert)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(session.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "${FormatUtils.formatTimestamp(session.startedAtMs)} · ${session.sampleCount} pts · ${session.calibrationTier.name}",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, null, Modifier.size(18.dp), tint = SonicColors.Slate)
                }
            }

            Text(
                text = String.format(
                    Locale.US,
                    "LAeq %.1f dBA · Peak %.1f dBC · Dose %.1f%% · L10/50/90: %.0f/%.0f/%.0f",
                    session.laeqDb, session.lcPeakDb, session.dosePct,
                    session.l10Db, session.l50Db, session.l90Db
                ),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = SonicColors.PinkBright
            )

            if (session.kind == SessionKind.OVERNIGHT_SNORE) {
                Text(
                    text = String.format(
                        Locale.US,
                        "Snore Index: %.1f events/hr (%d events) · Quiet Ratio: %.0f%%",
                        session.snoreIndexPerHr, session.snoreEventsCount, session.quietRatioPct
                    ),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SonicColors.Sky
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    if (session.chainValid) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                    null,
                    tint = if (session.chainValid) SonicColors.Emerald else SonicColors.RedAlert,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "SHA-256: ${session.rootHashHex.take(18)}…",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (session.chainValid) SonicColors.Emerald else SonicColors.RedAlert
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(onClick = onVerifyChain, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                    Icon(Icons.Filled.Verified, null, Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Verify SHA-256", fontSize = 10.sp)
                }
                OutlinedButton(onClick = onSharePng, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                    Icon(Icons.Filled.Image, null, Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("PNG Card", fontSize = 10.sp)
                }
                OutlinedButton(onClick = onShareMarkdown, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                    Icon(Icons.Filled.Share, null, Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Markdown", fontSize = 10.sp)
                }
                OutlinedButton(onClick = onShareCsv, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                    Text("CSV", fontSize = 10.sp)
                }
                if (session.kind == SessionKind.OVERNIGHT_SNORE) {
                    OutlinedButton(onClick = onShareVitalLogJson, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("VitalLog JSON", fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

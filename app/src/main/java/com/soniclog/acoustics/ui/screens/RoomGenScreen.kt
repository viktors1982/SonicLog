package com.soniclog.acoustics.ui.screens

import android.Manifest
import android.content.Context
import android.media.AudioManager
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
import androidx.compose.material.icons.filled.Architecture
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Waves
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
import androidx.compose.runtime.mutableIntStateOf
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
import com.soniclog.acoustics.R
import com.soniclog.acoustics.SonicLogContainer
import com.soniclog.acoustics.audio.AudioDeviceInspector
import com.soniclog.acoustics.data.model.SignalWaveform
import com.soniclog.acoustics.domain.RoomAcousticsEngine
import com.soniclog.acoustics.domain.RoomModeType
import com.soniclog.acoustics.ui.components.SchroederEdcCanvas
import com.soniclog.acoustics.ui.labelRes
import com.soniclog.acoustics.ui.theme.SonicColors
import com.soniclog.acoustics.util.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

@Composable
fun RoomGenScreen(
    container: SonicLogContainer,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val live by container.acousticController.state.collectAsStateWithLifecycle()
    val savedRooms by container.repository.roomMeasurementsDescFlow.collectAsStateWithLifecycle(emptyList())

    // Room Mode & Sabine/Eyring Simulator State
    var roomLengthM by remember { mutableFloatStateOf(5.2f) }
    var roomWidthM by remember { mutableFloatStateOf(4.1f) }
    var roomHeightM by remember { mutableFloatStateOf(2.7f) }
    var panelCount by remember { mutableIntStateOf(4) }

    val reverbSim = remember(roomLengthM, roomWidthM, roomHeightM, panelCount) {
        RoomAcousticsEngine.simulateReverberation(
            lengthM = roomLengthM.toDouble(),
            widthM = roomWidthM.toDouble(),
            heightM = roomHeightM.toDouble(),
            panelCount = panelCount
        )
    }
    val roomModes = remember(roomLengthM, roomWidthM, roomHeightM) {
        RoomAcousticsEngine.calculateRoomModes(
            lengthM = roomLengthM.toDouble(),
            widthM = roomWidthM.toDouble(),
            heightM = roomHeightM.toDouble(),
            minFreqHz = 20.0,
            maxFreqHz = 300.0
        )
    }

    // Signal Generator State
    var selectedWaveform by remember { mutableStateOf(SignalWaveform.SINE) }
    var freqSliderNorm by remember { mutableFloatStateOf(0.566f) } // ~1000 Hz on log 20..20000
    var genGainDbfs by remember { mutableDoubleStateOf(-18.0) }
    val isGenPlaying by container.acousticController.signalPlayer.isPlayingFlow.collectAsStateWithLifecycle()

    val genFreqHz = remember(freqSliderNorm) {
        20.0 * (20000.0 / 20.0).pow(freqSliderNorm.toDouble())
    }

    val micDeniedMsg = stringResource(R.string.msg_mic_permission_denied)
    val rt60MicPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (!live.isRunning || live.isDemoMode) {
                container.acousticController.startLiveMicrophone()
            }
            container.acousticController.armRt60ClapCapture()
        } else {
            scope.launch { snackbarHostState.showSnackbar(micDeniedMsg) }
        }
    }

    // USB-C UAC & AudioDeviceInfo Hardware Inspector
    var hardwareInfo by remember { mutableStateOf(AudioDeviceInspector.inspect(context)) }

    DisposableEffect(Unit) {
        onDispose {
            // Leave signal generator cleanly stopped when navigating away if playing
            if (container.acousticController.signalPlayer.isPlaying) {
                container.acousticController.signalPlayer.stop()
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
                    text = stringResource(R.string.room_gen_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = SonicColors.PinkBright
                )
            }

            // 1. ISO 3382 RT60 Impulse / Clap Capture + Schroeder EDC Curve
            item {
                val rt = live.latestRt60Result
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, SonicColors.HotPink.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Waves, null, tint = SonicColors.HotPink, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.rt60_card_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (container.acousticController.hasRecordAudioPermission()) {
                                        if (!live.isRunning || live.isDemoMode) {
                                            container.acousticController.startLiveMicrophone()
                                        }
                                        container.acousticController.armRt60ClapCapture()
                                    } else {
                                        rt60MicPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                },
                                modifier = Modifier.weight(1.1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (live.isRt60Armed) SonicColors.Amber else SonicColors.HotPink
                                )
                            ) {
                                Text(
                                    text = if (live.isRt60Armed) stringResource(R.string.rt60_listening_clap) else stringResource(R.string.rt60_arm_clap),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            OutlinedButton(
                                onClick = { container.acousticController.runDemoRt60Impulse(reverbSim.eyringRt60Sec.coerceIn(0.25, 1.8)) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.rt60_demo_clap), fontSize = 11.sp)
                            }
                        }

                        SchroederEdcCanvas(edcPoints = rt?.edcCurve.orEmpty())

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("EDT: ${FormatUtils.formatDb(rt?.edtSec ?: 0.0, 2)}s", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = SonicColors.Emerald)
                            Text("T20: ${FormatUtils.formatDb(rt?.t20Sec ?: 0.0, 2)}s", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = SonicColors.Amber)
                            Text("T30: ${FormatUtils.formatDb(rt?.t30Sec ?: 0.0, 2)}s", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = SonicColors.HotPink, fontWeight = FontWeight.Bold)
                            Text("SNR: ${FormatUtils.formatDb(rt?.snrDb ?: 0.0, 0)}dB", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = SonicColors.Sky)
                        }

                        if (rt != null && rt.valid) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            container.repository.saveRoomMeasurement(
                                                roomName = String.format(Locale.US, "Room %.1f×%.1f×%.1fm", roomLengthM, roomWidthM, roomHeightM),
                                                lengthM = roomLengthM.toDouble(),
                                                widthM = roomWidthM.toDouble(),
                                                heightM = roomHeightM.toDouble(),
                                                rt60 = rt,
                                                sabineSec = reverbSim.sabineRt60Sec,
                                                eyringSec = reverbSim.eyringRt60Sec
                                            )
                                        }
                                        snackbarHostState.showSnackbar("Saved ISO 3382 RT60 measurement")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.Save, null, Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.rt60_save_btn), fontSize = 11.sp)
                            }
                        }

                        if (savedRooms.isNotEmpty()) {
                            savedRooms.take(4).forEach { m ->
                                Surface(
                                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(m.roomName, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                String.format(
                                                    Locale.US,
                                                    "T30 %.2fs · T20 %.2fs · EDT %.2fs · Eyring %.2fs",
                                                    m.t30Sec, m.t20Sec, m.edtSec, m.eyringRt60Sec
                                                ),
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(onClick = { scope.launch { container.repository.deleteRoomMeasurement(m.id) } }) {
                                            Icon(Icons.Filled.Delete, null, Modifier.size(16.dp), tint = SonicColors.Slate)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Rectangular Room Mode Calculator (20-300 Hz) & Sabine / Eyring Panel Simulator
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
                            Icon(Icons.Filled.Architecture, null, tint = SonicColors.Sky, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.room_modes_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Text(
                            text = String.format(
                                Locale.US,
                                "L %.1fm × W %.1fm × H %.1fm  (V = %.1f m³)  ·  Panels: %d",
                                roomLengthM, roomWidthM, roomHeightM, reverbSim.volumeM3, panelCount
                            ),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = SonicColors.PinkBright
                        )

                        DimSlider("L", roomLengthM, 2.0f..12.0f) { roomLengthM = it }
                        DimSlider("W", roomWidthM, 2.0f..10.0f) { roomWidthM = it }
                        DimSlider("H", roomHeightM, 2.0f..5.0f) { roomHeightM = it }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Panels ($panelCount)", fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(82.dp))
                            Slider(
                                value = panelCount.toFloat(),
                                onValueChange = { panelCount = it.toInt() },
                                valueRange = 0f..24f,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Sabine: ${FormatUtils.formatDb(reverbSim.sabineRt60Sec, 2)}s", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = SonicColors.Sky)
                            Text("Eyring: ${FormatUtils.formatDb(reverbSim.eyringRt60Sec, 2)}s", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = SonicColors.HotPink, fontWeight = FontWeight.Bold)
                            Text("f_S: ${FormatUtils.formatDb(reverbSim.schroederFreqHz, 0)} Hz", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = SonicColors.Amber)
                        }
                        Text(
                            text = "ᾱ = ${FormatUtils.formatDb(reverbSim.averageAlpha, 2)} · Bolt Ratio: ${if (reverbSim.boltRatioOk) "GOOD" else "COINCIDENT MODES RISK"} · ${roomModes.size} modes (20–300 Hz)",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (reverbSim.boltRatioOk) SonicColors.Emerald else SonicColors.Amber
                        )

                        // First 12 resonant modes chips
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            roomModes.take(14).forEach { mode ->
                                val col = when (mode.type) {
                                    RoomModeType.AXIAL -> SonicColors.HotPink
                                    RoomModeType.TANGENTIAL -> SonicColors.Amber
                                    RoomModeType.OBLIQUE -> SonicColors.Sky
                                }
                                Surface(
                                    color = col.copy(alpha = 0.14f),
                                    shape = MaterialTheme.shapes.small,
                                    border = BorderStroke(1.dp, col.copy(alpha = 0.5f))
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                                        Text(
                                            String.format(Locale.US, "%.1f Hz", mode.frequencyHz),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            color = col
                                        )
                                        Text(
                                            "${mode.notation} ${mode.type.name.take(3)}",
                                            fontSize = 9.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Pure-Kotlin AudioTrack Signal Generator + Acoustic Loopback Latency Estimator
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
                            text = stringResource(R.string.siggen_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )

                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SignalWaveform.entries.forEach { wf ->
                                FilterChip(
                                    selected = selectedWaveform == wf,
                                    onClick = {
                                        selectedWaveform = wf
                                        if (isGenPlaying) {
                                            container.acousticController.signalPlayer.updateParameters(wf, genFreqHz, genGainDbfs)
                                        }
                                    },
                                    label = { Text(stringResource(wf.labelRes()), fontSize = 11.sp) }
                                )
                            }
                        }

                        Text(
                            text = "Freq: ${FormatUtils.formatFreq(genFreqHz)}  ·  Gain: ${FormatUtils.formatDb(genGainDbfs, 0)} dBFS",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = SonicColors.PinkBright
                        )
                        Slider(
                            value = freqSliderNorm,
                            onValueChange = { v ->
                                freqSliderNorm = v
                                val f = 20.0 * (20000.0 / 20.0).pow(v.toDouble())
                                if (isGenPlaying) {
                                    container.acousticController.signalPlayer.updateParameters(selectedWaveform, f, genGainDbfs)
                                }
                            },
                            valueRange = 0f..1f
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(125.0 to "125Hz", 440.0 to "440Hz", 1000.0 to "1kHz", 8000.0 to "8kHz", 18400.0 to "18.4k").forEach { (hz, lbl) ->
                                OutlinedButton(
                                    onClick = {
                                        freqSliderNorm = (ln(hz / 20.0) / ln(20000.0 / 20.0)).toFloat().coerceIn(0f, 1f)
                                        if (isGenPlaying) {
                                            container.acousticController.signalPlayer.updateParameters(selectedWaveform, hz, genGainDbfs)
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text(lbl, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }

                        Slider(
                            value = genGainDbfs.toFloat(),
                            onValueChange = { g ->
                                genGainDbfs = g.toDouble()
                                if (isGenPlaying) {
                                    container.acousticController.signalPlayer.updateParameters(selectedWaveform, genFreqHz, genGainDbfs)
                                }
                            },
                            valueRange = -48f..-3f
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (isGenPlaying) {
                                        container.acousticController.signalPlayer.stop()
                                    } else {
                                        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                                        val volPct = if (am != null) {
                                            val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                            (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / maxV
                                        } else 0
                                        if (volPct >= 75 && (genFreqHz >= 8000.0 || genGainDbfs >= -12.0)) {
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    context.getString(R.string.msg_high_volume_warning, volPct)
                                                )
                                            }
                                        }
                                        container.acousticController.signalPlayer.start(scope, selectedWaveform, genFreqHz, genGainDbfs)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isGenPlaying) SonicColors.RedAlert else SonicColors.HotPink
                                )
                            ) {
                                Icon(if (isGenPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (isGenPlaying) stringResource(R.string.action_stop_tone) else stringResource(R.string.action_play_tone), fontSize = 12.sp)
                            }

                            OutlinedButton(
                                onClick = { container.acousticController.runLoopbackLatencyTest() },
                                enabled = !live.isLatencyTesting,
                                modifier = Modifier.weight(1.1f)
                            ) {
                                Icon(Icons.Filled.Timer, null, Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    if (live.isLatencyTesting) "Measuring…" else stringResource(R.string.action_loopback_latency),
                                    fontSize = 11.sp
                                )
                            }
                        }

                        live.latestLatencyResult?.let { lat ->
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Round-Trip Latency: %.1f ms (%d samples) — %s",
                                    lat.latencyMs, lat.lagSamples, lat.note
                                ),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (lat.valid) SonicColors.Emerald else SonicColors.Amber
                            )
                        }
                    }
                }
            }

            // 4. USB-C UAC Audio Path Inspector (AudioDeviceInfo)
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
                                Icon(Icons.Filled.Usb, null, tint = SonicColors.Sky, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.uac_inspector_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            IconButton(onClick = { hardwareInfo = AudioDeviceInspector.inspect(context) }) {
                                Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
                            }
                        }

                        Text(
                            text = "UNPROCESSED Source: ${if (hardwareInfo.supportsUnprocessed) "SUPPORTED" else "FALLBACK ONLY"} · Native Out: ${hardwareInfo.nativeOutputSampleRateHz} Hz / ${hardwareInfo.nativeOutputFramesPerBuffer}f",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (hardwareInfo.supportsUnprocessed) SonicColors.Emerald else SonicColors.Amber
                        )

                        Text(
                            text = stringResource(R.string.uac_honest_bt_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        (hardwareInfo.inputDevices + hardwareInfo.outputDevices).take(8).forEach { dev ->
                            Surface(
                                color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                                    Text(
                                        text = "${if (dev.isInput) "[IN]" else "[OUT]"} ${dev.productName} · ${dev.typeName}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (dev.isUsbAudio) SonicColors.HotPink else MaterialTheme.colorScheme.onSurface
                                    )
                                    val rates = if (dev.sampleRatesHz.isEmpty()) "System default" else dev.sampleRatesHz.joinToString("/") { "${it / 1000}k" }
                                    val chans = if (dev.channelCounts.isEmpty()) "Auto" else dev.channelCounts.joinToString(",")
                                    val encs = if (dev.encodings.isEmpty()) "PCM" else dev.encodings.take(3).joinToString(", ")
                                    Text(
                                        text = "SR: $rates · Ch: $chans · $encs",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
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
private fun DimSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label ${String.format(Locale.US, "%.1fm", value)}", fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(64.dp))
        Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.weight(1f))
    }
}

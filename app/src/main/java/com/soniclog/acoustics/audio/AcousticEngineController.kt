package com.soniclog.acoustics.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.soniclog.acoustics.data.model.CalibrationTier
import com.soniclog.acoustics.data.model.DemoScenario
import com.soniclog.acoustics.data.model.SessionKind
import com.soniclog.acoustics.data.prefs.SonicLogSettings
import com.soniclog.acoustics.data.repository.SonicRepository
import com.soniclog.acoustics.domain.AudioSignalGeneratorPlayer
import com.soniclog.acoustics.domain.DemoAcousticSimulator
import com.soniclog.acoustics.domain.HashChainedRecord
import com.soniclog.acoustics.domain.LoopbackLatencyResult
import com.soniclog.acoustics.domain.NoiseEvidenceEngine
import com.soniclog.acoustics.domain.ParsedCalProfile
import com.soniclog.acoustics.domain.PureSignalSynthesizer
import com.soniclog.acoustics.domain.RoomAcousticsEngine
import com.soniclog.acoustics.domain.Rt60AnalysisResult
import com.soniclog.acoustics.domain.SpectrumAnalysisResult
import com.soniclog.acoustics.domain.SpectrumDspEngine
import com.soniclog.acoustics.domain.SplAndDosimeterEngine
import com.soniclog.acoustics.domain.SplSnapshot
import com.soniclog.acoustics.widget.SonicLogGlanceWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

data class LiveAcousticState(
    val isRunning: Boolean = false,
    val isDemoMode: Boolean = false,
    val isForegroundServiceActive: Boolean = false,
    val activeDemoScenario: DemoScenario = DemoScenario.QUIET_OFFICE,
    val activeAudioSourceLabel: String = "IDLE",
    val supportsUnprocessed: Boolean = false,
    val calibrationTier: CalibrationTier = CalibrationTier.UNCALIBRATED_FALLBACK,
    val sampleRate: Int = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE,
    val spl: SplSnapshot = SplSnapshot(
        instantWeightedDb = 0.0,
        instantDba = 0.0,
        instantDbc = 0.0,
        instantDbz = 0.0,
        laeqDb = 0.0,
        lceqDb = 0.0,
        lzeqDb = 0.0,
        lcPeakDb = 0.0,
        lMaxDb = 0.0,
        lMinDb = 0.0,
        l10Db = 0.0,
        l50Db = 0.0,
        l90Db = 0.0,
        twa8hDb = 0.0,
        dosePct = 0.0,
        remainingSafeExposureHours = Double.POSITIVE_INFINITY,
        elapsedSeconds = 0.0,
        sampleCount = 0L
    ),
    val splHistoryDb: List<Float> = emptyList(),
    val spectrum: SpectrumAnalysisResult? = null,
    val rtaPeakHoldDb: List<Float> = List(30) { 0f },
    val spectrogramRows: List<FloatArray> = emptyList(),
    val isRecordingSession: Boolean = false,
    val recordingSessionKind: SessionKind = SessionKind.DOSIMETER_EVIDENCE,
    val recordingSessionTitle: String = "",
    val recordingStartedAtMs: Long = 0L,
    val recordingRecordCount: Int = 0,
    val recordingSnoreEvents: Int = 0,
    val isRt60Armed: Boolean = false,
    val latestRt60Result: Rt60AnalysisResult? = null,
    val isLatencyTesting: Boolean = false,
    val latestLatencyResult: LoopbackLatencyResult? = null,
    val statusMessage: String? = null
)

/**
 * Central real-time acoustic DSP pipeline controller.
 * Reads live PCM frames strictly in RAM (NEVER writes voice/PCM audio to disk) OR runs
 * the built-in 6-scenario Acoustic Demo Simulator through the identical DSP engines.
 */
class AcousticEngineController(
    private val appContext: Context,
    private val repository: SonicRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val splEngine = SplAndDosimeterEngine(SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE)
    private val demoSimulator = DemoAcousticSimulator(SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE)
    val signalPlayer = AudioSignalGeneratorPlayer(SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE)

    private val _state = MutableStateFlow(
        LiveAcousticState(
            supportsUnprocessed = AudioDeviceInspector.inspect(appContext).supportsUnprocessed
        )
    )
    val state: StateFlow<LiveAcousticState> = _state.asStateFlow()

    @Volatile
    private var latestSettings: SonicLogSettings = SonicLogSettings()

    @Volatile
    private var activeCalProfile: ParsedCalProfile? = null

    private var captureJob: Job? = null
    private val fftRingBuffer = FloatArray(8192)
    private var fftRingPos = 0
    private val splHistory = ArrayDeque<Float>(120)
    private val spectrogramHistory = ArrayDeque<FloatArray>(48)
    private val rtaPeakHold = FloatArray(30) { 0f }

    // Armed ISO 3382 clap capture state
    @Volatile
    private var rt60Armed = false
    private var rt60Capturing = false
    private val rt60CaptureBuf = FloatArray(SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE * 2) // 2.0 s capture
    private var rt60CaptureIdx = 0

    // Active SHA-256 evidence / overnight snore telemetry recording state (numbers only, ZERO PCM!)
    private val sessionLock = Any()
    private var activeRecords = mutableListOf<HashChainedRecord>()
    private var lastRecordEmitMs = 0L
    private var activeSessionTitle = ""
    private var activeSessionKind = SessionKind.DOSIMETER_EVIDENCE
    private var activeSessionStartMs = 0L
    private var activeSessionActive = false

    init {
        scope.launch {
            repository.settingsRepository.settingsFlow.collect { s ->
                latestSettings = s
                activeCalProfile = repository.getActiveParsedCalProfile()
                refreshCalibrationTierLabel()
            }
        }
    }

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun setForegroundServiceActive(active: Boolean) {
        _state.update { it.copy(isForegroundServiceActive = active) }
    }

    fun startLiveMicrophone(): Boolean {
        if (!hasRecordAudioPermission()) {
            _state.update { it.copy(statusMessage = "RECORD_AUDIO permission required for live microphone") }
            return false
        }
        stopCaptureInternal()

        val inspection = AudioDeviceInspector.inspect(appContext)
        val preferUnprocessed = latestSettings.preferUnprocessedAudio && inspection.supportsUnprocessed

        val (record, usedSource, usedFloat) = openAudioRecord(preferUnprocessed)
        if (record == null) {
            _state.update {
                it.copy(
                    isRunning = false,
                    activeAudioSourceLabel = "UNAVAILABLE",
                    statusMessage = "Unable to initialize AudioRecord on this device"
                )
            }
            return false
        }

        val sourceLabel = when (usedSource) {
            MediaRecorder.AudioSource.UNPROCESSED -> "UNPROCESSED"
            MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION (Fallback)"
            else -> "MIC (Fallback)"
        }
        val tier = computeCalibrationTier(
            isDemo = false,
            usedUnprocessed = usedSource == MediaRecorder.AudioSource.UNPROCESSED
        )

        _state.update {
            it.copy(
                isRunning = true,
                isDemoMode = false,
                supportsUnprocessed = inspection.supportsUnprocessed,
                activeAudioSourceLabel = sourceLabel,
                calibrationTier = tier,
                statusMessage = null
            )
        }

        captureJob = scope.launch(Dispatchers.Default) {
            val frameSize = 2048
            val floatBuf = FloatArray(frameSize)
            val shortBuf = ShortArray(frameSize)
            try {
                record.startRecording()
                while (isActive) {
                    val read = if (usedFloat) {
                        record.read(floatBuf, 0, frameSize, AudioRecord.READ_BLOCKING)
                    } else {
                        val r = record.read(shortBuf, 0, frameSize)
                        if (r > 0) {
                            for (i in 0 until r) floatBuf[i] = shortBuf[i] / 32768f
                        }
                        r
                    }
                    if (read > 0) {
                        val slice = if (read == frameSize) floatBuf else floatBuf.copyOf(read)
                        processIncomingPcmFrame(
                            frame = slice,
                            isDemo = false,
                            usedUnprocessed = usedSource == MediaRecorder.AudioSource.UNPROCESSED
                        )
                    } else {
                        delay(15L)
                    }
                }
            } finally {
                runCatching { record.stop() }
                runCatching { record.release() }
                _state.update { it.copy(isRunning = false, activeAudioSourceLabel = "IDLE") }
            }
        }
        return true
    }

    fun startDemoScenario(scenario: DemoScenario) {
        stopCaptureInternal()
        demoSimulator.reset()
        splEngine.reset()
        splHistory.clear()
        spectrogramHistory.clear()
        rtaPeakHold.fill(0f)

        _state.update {
            it.copy(
                isRunning = true,
                isDemoMode = true,
                activeDemoScenario = scenario,
                activeAudioSourceLabel = "DEMO_SIMULATOR",
                calibrationTier = CalibrationTier.DEMO_SIMULATOR,
                statusMessage = null
            )
        }

        // If the user selects Room Clap RT60 demo, also populate an immediate synthetic Schroeder curve
        if (scenario == DemoScenario.ROOM_CLAP_RT60) {
            val synth = RoomAcousticsEngine.synthesizeSyntheticImpulse(targetRt60Sec = 0.72)
            val rt = RoomAcousticsEngine.analyzeImpulseRt60(synth)
            _state.update { it.copy(latestRt60Result = rt, isRt60Armed = false) }
        }

        captureJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                val frame = demoSimulator.nextFrame(scenario, 2048)
                processIncomingPcmFrame(frame = frame, isDemo = true, usedUnprocessed = false)
                delay(42L) // ~48000 Hz / 2048 samples = 42.6 ms real-time cadence
            }
        }
    }

    fun stopCapture() {
        stopCaptureInternal()
        _state.update {
            it.copy(
                isRunning = false,
                isDemoMode = false,
                activeAudioSourceLabel = "IDLE"
            )
        }
    }

    fun resetDosimeterAndPeaks() {
        splEngine.reset()
        splHistory.clear()
        rtaPeakHold.fill(0f)
        _state.update {
            it.copy(
                splHistoryDb = emptyList(),
                rtaPeakHoldDb = List(30) { 0f }
            )
        }
    }

    fun resetRtaPeakHold() {
        rtaPeakHold.fill(0f)
        _state.update { it.copy(rtaPeakHoldDb = List(30) { 0f }) }
    }

    fun armRt60ClapCapture() {
        rt60Armed = true
        rt60Capturing = false
        rt60CaptureIdx = 0
        _state.update { it.copy(isRt60Armed = true, statusMessage = "Armed: clap sharply near mic") }
    }

    fun runDemoRt60Impulse(targetRt60Sec: Double = 0.65) {
        scope.launch {
            val synth = RoomAcousticsEngine.synthesizeSyntheticImpulse(targetRt60Sec = targetRt60Sec)
            val res = RoomAcousticsEngine.analyzeImpulseRt60(synth)
            _state.update { it.copy(latestRt60Result = res, isRt60Armed = false) }
        }
    }

    /**
     * Runs an acoustic loopback round-trip latency test (speaker -> mic, or synthetic fallback if demo/no mic).
     */
    fun runLoopbackLatencyTest() {
        if (_state.value.isLatencyTesting) return
        _state.update { it.copy(isLatencyTesting = true) }

        scope.launch(Dispatchers.Default) {
            val sr = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE
            val probe = PureSignalSynthesizer.buildLatencyProbeBurst(sr, durationMs = 20)

            val result: LoopbackLatencyResult = if (!hasRecordAudioPermission() || _state.value.isDemoMode) {
                // Honest simulated loopback demonstration when mic permission is absent or in demo mode
                delay(260L)
                val syntheticLagSamples = (sr * 0.0462).toInt() // 46.2 ms typical Android speaker->mic round-trip
                val buf = FloatArray(sr / 2)
                for (i in probe.indices) {
                    if (syntheticLagSamples + i < buf.size) buf[syntheticLagSamples + i] = probe[i] * 0.7f
                }
                PureSignalSynthesizer.estimateLoopbackLatency(probe, buf, sr).copy(
                    note = "Demo loopback simulation (grant mic & stop demo for hardware test)"
                )
            } else {
                val wasRunning = _state.value.isRunning && !_state.value.isDemoMode
                if (wasRunning) stopCaptureInternal()

                val (rec, _, useFloat) = openAudioRecord(latestSettings.preferUnprocessedAudio)
                val outcome = if (rec == null) {
                    LoopbackLatencyResult(false, 0.0, 0, 0.0, "Could not open mic for loopback test")
                } else {
                    val captureSamples = sr / 2 // 500 ms capture
                    val captured = FloatArray(captureSamples)
                    val shortTmp = ShortArray(1024)
                    try {
                        rec.startRecording()
                        // Launch probe emission immediately after recording begins
                        val emitJob = launch(Dispatchers.Default) {
                            delay(25L)
                            signalPlayer.playProbeBurstOnce(probe)
                        }
                        var offset = 0
                        while (offset < captureSamples) {
                            val toRead = minOf(1024, captureSamples - offset)
                            val r = if (useFloat) {
                                rec.read(captured, offset, toRead, AudioRecord.READ_BLOCKING)
                            } else {
                                val srCount = rec.read(shortTmp, 0, toRead)
                                if (srCount > 0) {
                                    for (i in 0 until srCount) captured[offset + i] = shortTmp[i] / 32768f
                                }
                                srCount
                            }
                            if (r <= 0) break
                            offset += r
                        }
                        emitJob.join()
                        PureSignalSynthesizer.estimateLoopbackLatency(probe, captured, sr)
                    } finally {
                        runCatching { rec.stop() }
                        runCatching { rec.release() }
                    }
                }
                if (wasRunning) startLiveMicrophone()
                outcome
            }

            _state.update {
                it.copy(
                    isLatencyTesting = false,
                    latestLatencyResult = result
                )
            }
        }
    }

    /**
     * Starts recording a privacy-first SHA-256 hash-chained telemetry session (ZERO voice/PCM audio stored).
     */
    fun startTelemetrySession(title: String, kind: SessionKind) {
        val now = System.currentTimeMillis()
        synchronized(sessionLock) {
            activeRecords = mutableListOf()
            activeSessionTitle = title.ifBlank {
                if (kind == SessionKind.OVERNIGHT_SNORE) "Overnight Snore Telemetry" else "Noise Compliance Evidence"
            }
            activeSessionKind = kind
            activeSessionStartMs = now
            lastRecordEmitMs = 0L
            activeSessionActive = true
        }
        _state.update {
            it.copy(
                isRecordingSession = true,
                recordingSessionKind = kind,
                recordingSessionTitle = activeSessionTitle,
                recordingStartedAtMs = now,
                recordingRecordCount = 0,
                recordingSnoreEvents = 0
            )
        }
    }

    /**
     * Finalizes and persists the active SHA-256 hash-chained telemetry session into Room SQLite.
     */
    suspend fun stopAndSaveTelemetrySession(): Long? {
        val recordsCopy: List<HashChainedRecord>
        val title: String
        val kind: SessionKind
        val startMs: Long
        synchronized(sessionLock) {
            if (!activeSessionActive) return null
            activeSessionActive = false
            recordsCopy = activeRecords.toList()
            title = activeSessionTitle
            kind = activeSessionKind
            startMs = activeSessionStartMs
            activeRecords = mutableListOf()
        }

        _state.update {
            it.copy(
                isRecordingSession = false,
                recordingRecordCount = 0,
                recordingSnoreEvents = 0
            )
        }

        if (recordsCopy.isEmpty()) return null
        val settings = latestSettings
        val currentState = _state.value
        val id = repository.saveCompletedChainedSession(
            title = title,
            kind = kind,
            startedAtMs = startMs,
            endedAtMs = System.currentTimeMillis().coerceAtLeast(startMs + 1000L),
            standard = settings.dosimeterStandard,
            calibrationTier = currentState.calibrationTier,
            calibrationOffsetDb = settings.calibrationOffsetDb,
            calProfileName = settings.activeCalProfileName.takeIf { it.isNotBlank() },
            records = recordsCopy
        )
        runCatching { SonicLogGlanceWidget.refreshAll(appContext) }
        return id
    }

    private fun stopCaptureInternal() {
        captureJob?.cancel()
        captureJob = null
    }

    private fun processIncomingPcmFrame(
        frame: FloatArray,
        isDemo: Boolean,
        usedUnprocessed: Boolean
    ) {
        val settings = latestSettings
        val calProfile = activeCalProfile

        // 1. IEC 61672 SPL & Dosimeter processing
        val spl = splEngine.processFrame(
            samples = frame,
            calibrationOffsetDb = settings.calibrationOffsetDb,
            frequencyWeighting = settings.frequencyWeighting,
            timeWeighting = settings.timeWeighting,
            standard = settings.dosimeterStandard
        )

        // 2. Append to rolling 8192-sample FFT ring buffer
        for (s in frame) {
            fftRingBuffer[fftRingPos] = s
            fftRingPos = (fftRingPos + 1) % fftRingBuffer.size
        }

        // Unwrap contiguous FFT window
        val fftN = settings.fftSize.samples
        val contiguous = FloatArray(fftN)
        val start = (fftRingPos - fftN + fftRingBuffer.size) % fftRingBuffer.size
        val firstLen = minOf(fftN, fftRingBuffer.size - start)
        fftRingBuffer.copyInto(contiguous, 0, start, start + firstLen)
        if (firstLen < fftN) {
            fftRingBuffer.copyInto(contiguous, firstLen, 0, fftN - firstLen)
        }

        val spectrum = SpectrumDspEngine.analyze(
            samples = contiguous,
            sampleRate = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE,
            fftSize = fftN,
            window = settings.windowFunction,
            calibrationOffsetDb = settings.calibrationOffsetDb,
            calProfile = calProfile,
            rpmBladeCount = settings.rpmBladeCount
        )

        // 3. Update peak-hold bars & spectrogram waterfall history
        for (b in 0 until 30) {
            val v = spectrum.thirdOctaveBandsDb[b]
            rtaPeakHold[b] = if (v >= rtaPeakHold[b]) v else (rtaPeakHold[b] - 0.35f).coerceAtLeast(v)
        }
        if (splHistory.size >= 120) splHistory.removeFirst()
        splHistory.addLast(spl.instantWeightedDb.toFloat())

        if (spectrogramHistory.size >= 48) spectrogramHistory.removeFirst()
        spectrogramHistory.addLast(spectrum.thirdOctaveBandsDb.copyOf())

        // 4. Armed ISO 3382 Clap / Impulse RT60 Capture
        var completedRt60: Rt60AnalysisResult? = null
        if (rt60Armed) {
            if (!rt60Capturing) {
                // Trigger when sharp transient peak exceeds -18 dBFS (~102 dB peak or strong clap)
                var maxAbs = 0f
                for (s in frame) {
                    val a = abs(s)
                    if (a > maxAbs) maxAbs = a
                }
                if (maxAbs >= 0.14f) {
                    rt60Capturing = true
                    rt60CaptureIdx = 0
                }
            }
            if (rt60Capturing) {
                val copyLen = minOf(frame.size, rt60CaptureBuf.size - rt60CaptureIdx)
                frame.copyInto(rt60CaptureBuf, rt60CaptureIdx, 0, copyLen)
                rt60CaptureIdx += copyLen
                if (rt60CaptureIdx >= rt60CaptureBuf.size) {
                    rt60Armed = false
                    rt60Capturing = false
                    completedRt60 = RoomAcousticsEngine.analyzeImpulseRt60(rt60CaptureBuf.copyOf())
                }
            }
        }

        // 5. Append numerical SHA-256 hash-chained record if evidence/snore logging is active
        var recCount = 0
        var snoreCount = 0
        val nowMs = System.currentTimeMillis()
        synchronized(sessionLock) {
            if (activeSessionActive) {
                val intervalMs = (settings.evidenceIntervalSec * 1000L).coerceAtLeast(1000L)
                if (lastRecordEmitMs == 0L || (nowMs - lastRecordEmitMs) >= intervalMs) {
                    lastRecordEmitMs = nowMs
                    val prevHash = activeRecords.lastOrNull()?.recordHashHex ?: NoiseEvidenceEngine.GENESIS_HASH
                    val isSnore = NoiseEvidenceEngine.classifySnoreFrame(
                        laeqDb = spl.instantDba,
                        thirdOctaveBandsDb = spectrum.thirdOctaveBandsDb,
                        ambientFloorDb = spl.l90Db.coerceIn(25.0, 55.0),
                        minSnoreDba = settings.snoreThresholdDb
                    )
                    val record = NoiseEvidenceEngine.buildChainedRecord(
                        sequenceIndex = activeRecords.size,
                        timestampMs = nowMs,
                        laeqDb = spl.instantDba,
                        lceqDb = spl.instantDbc,
                        lzeqDb = spl.instantDbz,
                        lcPeakDb = spl.lcPeakDb,
                        snoreFlag = isSnore,
                        bandLevelsCsv = NoiseEvidenceEngine.formatBandsCsv(spectrum.thirdOctaveBandsDb),
                        prevHashHex = prevHash
                    )
                    activeRecords += record
                }
                recCount = activeRecords.size
                snoreCount = activeRecords.count { it.snoreFlag }
            }
        }

        val tier = computeCalibrationTier(isDemo = isDemo, usedUnprocessed = usedUnprocessed)
        _state.update { cur ->
            cur.copy(
                calibrationTier = tier,
                spl = spl,
                splHistoryDb = splHistory.toList(),
                spectrum = spectrum,
                rtaPeakHoldDb = rtaPeakHold.toList(),
                spectrogramRows = spectrogramHistory.toList(),
                recordingRecordCount = if (cur.isRecordingSession) recCount else 0,
                recordingSnoreEvents = if (cur.isRecordingSession) snoreCount else 0,
                isRt60Armed = rt60Armed,
                latestRt60Result = completedRt60 ?: cur.latestRt60Result
            )
        }
    }

    private fun refreshCalibrationTierLabel() {
        _state.update { cur ->
            val usedUnproc = cur.activeAudioSourceLabel == "UNPROCESSED"
            cur.copy(calibrationTier = computeCalibrationTier(cur.isDemoMode, usedUnproc))
        }
    }

    private fun computeCalibrationTier(isDemo: Boolean, usedUnprocessed: Boolean): CalibrationTier {
        if (isDemo) return CalibrationTier.DEMO_SIMULATOR
        if (activeCalProfile != null && activeCalProfile!!.points.size >= 2) {
            return CalibrationTier.USB_CAL_PROFILE
        }
        if (abs(latestSettings.calibrationOffsetDb) >= 0.05) {
            return CalibrationTier.USER_OFFSET
        }
        return if (usedUnprocessed) {
            CalibrationTier.UNCALIBRATED_UNPROCESSED
        } else {
            CalibrationTier.UNCALIBRATED_FALLBACK
        }
    }

    @SuppressLint("MissingPermission")
    private fun openAudioRecord(preferUnprocessed: Boolean): Triple<AudioRecord?, Int, Boolean> {
        val sr = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE
        val sources = buildList {
            if (preferUnprocessed) add(MediaRecorder.AudioSource.UNPROCESSED)
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            add(MediaRecorder.AudioSource.MIC)
        }
        val encodings = listOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)

        for (src in sources) {
            for (enc in encodings) {
                val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, enc)
                if (minBuf <= 0) continue
                val bufBytes = maxOf(minBuf * 2, if (enc == AudioFormat.ENCODING_PCM_FLOAT) 16384 else 8192)
                val rec = runCatching {
                    AudioRecord.Builder()
                        .setAudioSource(src)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setSampleRate(sr)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .setEncoding(enc)
                                .build()
                        )
                        .setBufferSizeInBytes(bufBytes)
                        .build()
                }.getOrNull()
                if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                    return Triple(rec, src, enc == AudioFormat.ENCODING_PCM_FLOAT)
                }
                rec?.release()
            }
        }
        return Triple(null, -1, false)
    }
}

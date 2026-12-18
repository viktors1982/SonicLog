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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

data class LiveAcousticState(
    val isRunning: Boolean = false,
    val isDemoMode: Boolean = false,
    val isForegroundServiceActive: Boolean = false,
    val activeDemoScenario: DemoScenario = DemoScenario.QUIET_OFFICE,
    val activeAudioSourceLabel: String = "IDLE",
    val supportsUnprocessed: Boolean = false,
    val calibrationTier: CalibrationTier = CalibrationTier.UNCALIBRATED_FALLBACK,
    val effectiveCalibrationOffsetDb: Double = 0.0,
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
    private val captureMutex = Mutex()
    private val captureTokenGen = AtomicLong(0L)
    private val dspLock = Any()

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

    // Armed ISO 3382 clap capture state (guarded by dspLock)
    @Volatile
    private var rt60Armed = false
    private var rt60Capturing = false
    private val rt60CaptureBuf = FloatArray(SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE * 2) // 2.0 s capture
    private var rt60CaptureIdx = 0

    // Active SHA-256 evidence / overnight snore telemetry recording state (numbers only, ZERO PCM!)
    private val sessionLock = Any()
    private var activeRecords = mutableListOf<HashChainedRecord>()
    private var intervalStartMs = 0L
    private var activeSessionTitle = ""
    private var activeSessionKind = SessionKind.DOSIMETER_EVIDENCE
    private var activeSessionStartMs = 0L
    private var activeSessionActive = false

    // True interval-integrated accumulators (prevents missing intermittent spikes/snore bursts between ticks)
    private var intervalSumSqA = 0.0
    private var intervalSumSqC = 0.0
    private var intervalSumSqZ = 0.0
    private var intervalSamples = 0L
    private var intervalMaxAbsC = 0.0
    private val intervalBandPowerSums = DoubleArray(30)
    private var intervalBandFrames = 0
    private var intervalSnoreDetected = false

    init {
        scope.launch {
            combine(
                repository.settingsRepository.settingsFlow,
                repository.calProfilesDescFlow
            ) { s, _ -> s }.collect { s ->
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

    fun effectiveCalibrationOffsetDb(
        settings: SonicLogSettings = latestSettings,
        calProfile: ParsedCalProfile? = activeCalProfile
    ): Double {
        val calSens = if (calProfile != null && calProfile.points.size >= 2) {
            calProfile.sensitivityOffsetDb
        } else 0.0
        return (settings.calibrationOffsetDb + calSens).coerceIn(-40.0, 40.0)
    }

    fun startLiveMicrophone(): Boolean {
        if (!hasRecordAudioPermission()) {
            _state.update { it.copy(statusMessage = "RECORD_AUDIO permission required for live microphone") }
            return false
        }

        val token = captureTokenGen.incrementAndGet()
        scope.launch(Dispatchers.Default) {
            captureMutex.withLock {
                if (captureTokenGen.get() != token) return@withLock
                stopCaptureLocked()

                val inspection = AudioDeviceInspector.inspect(appContext)
                val preferUnprocessed = latestSettings.preferUnprocessedAudio && inspection.supportsUnprocessed
                val (record, usedSource, usedFloat) = openAudioRecord(preferUnprocessed)
                if (record == null) {
                    _state.update {
                        it.copy(
                            isRunning = false,
                            isDemoMode = false,
                            activeAudioSourceLabel = "UNAVAILABLE",
                            statusMessage = "Unable to initialize AudioRecord on this device"
                        )
                    }
                    return@withLock
                }

                synchronized(dspLock) {
                    fftRingBuffer.fill(0f)
                    fftRingPos = 0
                }

                val sourceLabel = when (usedSource) {
                    MediaRecorder.AudioSource.UNPROCESSED -> "UNPROCESSED"
                    MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION (Fallback)"
                    else -> "MIC (Fallback)"
                }
                val usedUnproc = usedSource == MediaRecorder.AudioSource.UNPROCESSED
                val tier = computeCalibrationTier(isDemo = false, usedUnprocessed = usedUnproc)

                _state.update {
                    it.copy(
                        isRunning = true,
                        isDemoMode = false,
                        supportsUnprocessed = inspection.supportsUnprocessed,
                        activeAudioSourceLabel = sourceLabel,
                        calibrationTier = tier,
                        effectiveCalibrationOffsetDb = effectiveCalibrationOffsetDb(),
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
                                    usedUnprocessed = usedUnproc
                                )
                            } else {
                                delay(15L)
                            }
                        }
                    } finally {
                        runCatching { record.stop() }
                        runCatching { record.release() }
                        // Only clear running state if no newer capture session replaced this one
                        if (captureTokenGen.get() == token) {
                            _state.update { it.copy(isRunning = false, activeAudioSourceLabel = "IDLE") }
                        }
                    }
                }
            }
        }
        return true
    }

    fun startDemoScenario(scenario: DemoScenario) {
        val token = captureTokenGen.incrementAndGet()
        scope.launch(Dispatchers.Default) {
            captureMutex.withLock {
                if (captureTokenGen.get() != token) return@withLock
                stopCaptureLocked()

                synchronized(dspLock) {
                    demoSimulator.reset()
                    splEngine.reset()
                    fftRingBuffer.fill(0f)
                    fftRingPos = 0
                    splHistory.clear()
                    spectrogramHistory.clear()
                    rtaPeakHold.fill(0f)
                }

                _state.update {
                    it.copy(
                        isRunning = true,
                        isDemoMode = true,
                        activeDemoScenario = scenario,
                        activeAudioSourceLabel = "DEMO_SIMULATOR",
                        calibrationTier = CalibrationTier.DEMO_SIMULATOR,
                        effectiveCalibrationOffsetDb = effectiveCalibrationOffsetDb(),
                        splHistoryDb = emptyList(),
                        spectrogramRows = emptyList(),
                        rtaPeakHoldDb = List(30) { 0f },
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
                    try {
                        while (isActive) {
                            val frame = demoSimulator.nextFrame(scenario, 2048)
                            processIncomingPcmFrame(frame = frame, isDemo = true, usedUnprocessed = false)
                            delay(42L) // ~48000 Hz / 2048 samples = 42.6 ms real-time cadence
                        }
                    } finally {
                        if (captureTokenGen.get() == token) {
                            _state.update {
                                it.copy(
                                    isRunning = false,
                                    isDemoMode = false,
                                    activeAudioSourceLabel = "IDLE"
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun stopCapture() {
        val token = captureTokenGen.incrementAndGet()
        scope.launch(Dispatchers.Default) {
            captureMutex.withLock {
                stopCaptureLocked()
                if (captureTokenGen.get() == token) {
                    _state.update {
                        it.copy(
                            isRunning = false,
                            isDemoMode = false,
                            activeAudioSourceLabel = "IDLE"
                        )
                    }
                }
            }
        }
    }

    fun resetDosimeterAndPeaks() {
        synchronized(dspLock) {
            splEngine.reset()
            fftRingBuffer.fill(0f)
            fftRingPos = 0
            splHistory.clear()
            rtaPeakHold.fill(0f)
        }
        _state.update {
            it.copy(
                splHistoryDb = emptyList(),
                rtaPeakHoldDb = List(30) { 0f }
            )
        }
    }

    fun resetRtaPeakHold() {
        synchronized(dspLock) {
            rtaPeakHold.fill(0f)
        }
        _state.update { it.copy(rtaPeakHoldDb = List(30) { 0f }) }
    }

    fun armRt60ClapCapture() {
        synchronized(dspLock) {
            rt60Armed = true
            rt60Capturing = false
            rt60CaptureIdx = 0
        }
        _state.update { it.copy(isRt60Armed = true, statusMessage = "Armed: clap sharply near mic") }
    }

    fun runDemoRt60Impulse(targetRt60Sec: Double = 0.65) {
        scope.launch {
            val synth = RoomAcousticsEngine.synthesizeSyntheticImpulse(targetRt60Sec = targetRt60Sec)
            val res = RoomAcousticsEngine.analyzeImpulseRt60(synth)
            synchronized(dspLock) {
                rt60Armed = false
                rt60Capturing = false
            }
            _state.update { it.copy(latestRt60Result = res, isRt60Armed = false) }
        }
    }

    /**
     * Runs an acoustic loopback round-trip latency test (speaker -> mic, or synthetic fallback if demo/no mic).
     * Properly suspends & releases active live mic capture, pre-loads a MODE_STATIC AudioTrack probe,
     * timestamps capture vs emission, and subtracts the exact emit offset from cross-correlation lag.
     */
    fun runLoopbackLatencyTest() {
        if (_state.value.isLatencyTesting) return
        _state.update { it.copy(isLatencyTesting = true) }

        scope.launch(Dispatchers.Default) {
            val sr = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE
            val probeDurationMs = 20
            val probe = PureSignalSynthesizer.buildLatencyProbeBurst(sr, durationMs = probeDurationMs)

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
                var wasRunningLive = false
                val outcome = captureMutex.withLock {
                    wasRunningLive = _state.value.isRunning && !_state.value.isDemoMode
                    if (wasRunningLive) {
                        captureTokenGen.incrementAndGet()
                        stopCaptureLocked()
                    }

                    val probeTrack = signalPlayer.prepareProbeTrack(probe)
                    val (rec, _, useFloat) = openAudioRecord(latestSettings.preferUnprocessedAudio)
                    if (rec == null || probeTrack == null) {
                        runCatching { rec?.release() }
                        runCatching { probeTrack?.release() }
                        LoopbackLatencyResult(false, 0.0, 0, 0.0, "Could not open mic/speaker for loopback test")
                    } else {
                        val captureSamples = sr / 2 // 500 ms capture
                        val captured = FloatArray(captureSamples)
                        val shortTmp = ShortArray(1024)
                        val emitStartNsRef = AtomicLong(0L)
                        try {
                            rec.startRecording()
                            val captureStartNs = System.nanoTime()
                            val emitJob = launch(Dispatchers.Default) {
                                delay(35L)
                                signalPlayer.playPreparedProbeAndWait(
                                    track = probeTrack,
                                    probeDurationMs = probeDurationMs.toLong()
                                ) { playNs ->
                                    emitStartNsRef.set(playNs)
                                }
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
                            val raw = PureSignalSynthesizer.estimateLoopbackLatency(probe, captured, sr)
                            val emitNs = emitStartNsRef.get()
                            val emitOffsetMs = if (emitNs > captureStartNs) {
                                (emitNs - captureStartNs) / 1_000_000.0
                            } else 35.0
                            PureSignalSynthesizer.compensateLoopbackLatency(raw, emitOffsetMs, sr)
                        } finally {
                            runCatching { rec.stop() }
                            runCatching { rec.release() }
                        }
                    }
                }
                if (wasRunningLive) startLiveMicrophone()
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
            intervalStartMs = now
            resetIntervalAccumulatorsLocked()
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
        val effOffset = effectiveCalibrationOffsetDb()
        synchronized(sessionLock) {
            if (!activeSessionActive) return null
            // Flush any partial accumulated interval so short captures still persist a truthful record
            if (intervalSamples > 0L && (activeRecords.isEmpty() || intervalSamples >= SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE / 4)) {
                emitIntervalRecordLocked(System.currentTimeMillis(), effOffset)
            }
            activeSessionActive = false
            recordsCopy = activeRecords.toList()
            title = activeSessionTitle
            kind = activeSessionKind
            startMs = activeSessionStartMs
            activeRecords = mutableListOf()
            resetIntervalAccumulatorsLocked()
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
            calibrationOffsetDb = effOffset,
            calProfileName = settings.activeCalProfileName.takeIf { it.isNotBlank() },
            records = recordsCopy
        )
        runCatching { SonicLogGlanceWidget.refreshAll(appContext) }
        return id
    }

    private suspend fun stopCaptureLocked() {
        val prev = captureJob
        captureJob = null
        prev?.cancelAndJoin()
    }

    private fun resetIntervalAccumulatorsLocked() {
        intervalSumSqA = 0.0
        intervalSumSqC = 0.0
        intervalSumSqZ = 0.0
        intervalSamples = 0L
        intervalMaxAbsC = 0.0
        intervalBandPowerSums.fill(0.0)
        intervalBandFrames = 0
        intervalSnoreDetected = false
    }

    private fun emitIntervalRecordLocked(nowMs: Long, effectiveCalDb: Double) {
        val refDb = SplAndDosimeterEngine.NOMINAL_FULL_SCALE_SPL_DB + effectiveCalDb
        val n = intervalSamples.coerceAtLeast(1L).toDouble()
        val laeq = SplAndDosimeterEngine.powerToSpl(intervalSumSqA / n, refDb)
        val lceq = SplAndDosimeterEngine.powerToSpl(intervalSumSqC / n, refDb)
        val lzeq = SplAndDosimeterEngine.powerToSpl(intervalSumSqZ / n, refDb)
        val lcPeak = (20.0 * log10(intervalMaxAbsC.coerceAtLeast(1e-9)) + refDb).coerceIn(0.0, 150.0)

        val avgBands = if (intervalBandFrames > 0) {
            FloatArray(30) { b ->
                (10.0 * log10((intervalBandPowerSums[b] / intervalBandFrames.toDouble()).coerceAtLeast(1e-12)))
                    .coerceIn(0.0, 150.0)
                    .toFloat()
            }
        } else {
            FloatArray(30) { 0f }
        }

        val prevHash = activeRecords.lastOrNull()?.recordHashHex ?: NoiseEvidenceEngine.GENESIS_HASH
        val record = NoiseEvidenceEngine.buildChainedRecord(
            sequenceIndex = activeRecords.size,
            timestampMs = nowMs,
            laeqDb = laeq,
            lceqDb = lceq,
            lzeqDb = lzeq,
            lcPeakDb = lcPeak,
            snoreFlag = intervalSnoreDetected,
            bandLevelsCsv = NoiseEvidenceEngine.formatBandsCsv(avgBands),
            prevHashHex = prevHash
        )
        activeRecords += record
        resetIntervalAccumulatorsLocked()
        intervalStartMs = nowMs
    }

    private fun processIncomingPcmFrame(
        frame: FloatArray,
        isDemo: Boolean,
        usedUnprocessed: Boolean
    ) {
        val settings = latestSettings
        val calProfile = activeCalProfile
        val effectiveCalDb = effectiveCalibrationOffsetDb(settings, calProfile)

        val spl: SplSnapshot
        val frameMeanSqA: Double
        val frameMeanSqC: Double
        val frameMeanSqZ: Double
        val frameMaxAbsC: Double
        val contiguous: FloatArray
        val fftN = settings.fftSize.samples
        var completedRt60: Rt60AnalysisResult? = null
        val rt60ArmedSnapshot: Boolean

        synchronized(dspLock) {
            // 1. IEC 61672 SPL & Dosimeter processing
            spl = splEngine.processFrame(
                samples = frame,
                calibrationOffsetDb = effectiveCalDb,
                frequencyWeighting = settings.frequencyWeighting,
                timeWeighting = settings.timeWeighting,
                standard = settings.dosimeterStandard
            )
            frameMeanSqA = splEngine.lastFrameMeanSqA
            frameMeanSqC = splEngine.lastFrameMeanSqC
            frameMeanSqZ = splEngine.lastFrameMeanSqZ
            frameMaxAbsC = splEngine.lastFrameMaxAbsC

            // 2. Append to rolling 8192-sample FFT ring buffer & unwrap contiguous window
            for (s in frame) {
                fftRingBuffer[fftRingPos] = s
                fftRingPos = (fftRingPos + 1) % fftRingBuffer.size
            }
            contiguous = FloatArray(fftN)
            val start = (fftRingPos - fftN + fftRingBuffer.size) % fftRingBuffer.size
            val firstLen = minOf(fftN, fftRingBuffer.size - start)
            fftRingBuffer.copyInto(contiguous, 0, start, start + firstLen)
            if (firstLen < fftN) {
                fftRingBuffer.copyInto(contiguous, firstLen, 0, fftN - firstLen)
            }

            // 3. Armed ISO 3382 Clap / Impulse RT60 Capture
            if (rt60Armed) {
                if (!rt60Capturing) {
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
            rt60ArmedSnapshot = rt60Armed
        }

        // 4. Spectrum, 30-band ISO 266 RTA, Ultrasonic, RPM & O(N log N) YIN Pitch (outside dspLock)
        val spectrum = SpectrumDspEngine.analyze(
            samples = contiguous,
            sampleRate = SplAndDosimeterEngine.DEFAULT_SAMPLE_RATE,
            fftSize = fftN,
            window = settings.windowFunction,
            calibrationOffsetDb = effectiveCalDb,
            calProfile = calProfile,
            rpmBladeCount = settings.rpmBladeCount
        )

        val splHistCopy: List<Float>
        val rtaPeakCopy: List<Float>
        val spectroCopy: List<FloatArray>
        synchronized(dspLock) {
            for (b in 0 until 30) {
                val v = spectrum.thirdOctaveBandsDb[b]
                rtaPeakHold[b] = if (v >= rtaPeakHold[b]) v else (rtaPeakHold[b] - 0.35f).coerceAtLeast(v)
            }
            if (splHistory.size >= 120) splHistory.removeFirst()
            splHistory.addLast(spl.instantWeightedDb.toFloat())

            if (spectrogramHistory.size >= 48) spectrogramHistory.removeFirst()
            spectrogramHistory.addLast(spectrum.thirdOctaveBandsDb.copyOf())

            splHistCopy = splHistory.toList()
            rtaPeakCopy = rtaPeakHold.toList()
            spectroCopy = spectrogramHistory.toList()
        }

        // 5. Interval-integrated SHA-256 evidence / overnight snore telemetry (ZERO audio stored!)
        var recCount = 0
        var snoreEventCount = 0
        val nowMs = System.currentTimeMillis()
        synchronized(sessionLock) {
            if (activeSessionActive) {
                val n = frame.size.toLong()
                intervalSumSqA += frameMeanSqA * n
                intervalSumSqC += frameMeanSqC * n
                intervalSumSqZ += frameMeanSqZ * n
                intervalSamples += n
                if (frameMaxAbsC > intervalMaxAbsC) intervalMaxAbsC = frameMaxAbsC

                for (b in 0 until 30) {
                    val bandDb = spectrum.thirdOctaveBandsDb[b].toDouble().coerceIn(0.0, 150.0)
                    intervalBandPowerSums[b] += 10.0.pow(bandDb / 10.0)
                }
                intervalBandFrames++

                // Evaluate snore classifier on EVERY frame so short snore bursts between interval ticks are never missed
                if (NoiseEvidenceEngine.classifySnoreFrame(
                        laeqDb = spl.instantDba,
                        thirdOctaveBandsDb = spectrum.thirdOctaveBandsDb,
                        ambientFloorDb = spl.l90Db.coerceIn(25.0, 55.0),
                        minSnoreDba = settings.snoreThresholdDb
                    )
                ) {
                    intervalSnoreDetected = true
                }

                val intervalMs = (settings.evidenceIntervalSec * 1000L).coerceAtLeast(1000L)
                if ((nowMs - intervalStartMs) >= intervalMs) {
                    emitIntervalRecordLocked(nowMs, effectiveCalDb)
                }
                recCount = activeRecords.size
                snoreEventCount = NoiseEvidenceEngine.countDiscreteSnoreEvents(activeRecords)
            }
        }

        val tier = computeCalibrationTier(isDemo = isDemo, usedUnprocessed = usedUnprocessed)
        _state.update { cur ->
            cur.copy(
                calibrationTier = tier,
                effectiveCalibrationOffsetDb = effectiveCalDb,
                spl = spl,
                splHistoryDb = splHistCopy,
                spectrum = spectrum,
                rtaPeakHoldDb = rtaPeakCopy,
                spectrogramRows = spectroCopy,
                recordingRecordCount = if (cur.isRecordingSession) recCount else 0,
                recordingSnoreEvents = if (cur.isRecordingSession) snoreEventCount else 0,
                isRt60Armed = rt60ArmedSnapshot,
                latestRt60Result = completedRt60 ?: cur.latestRt60Result
            )
        }
    }

    private fun refreshCalibrationTierLabel() {
        _state.update { cur ->
            val usedUnproc = cur.activeAudioSourceLabel == "UNPROCESSED"
            cur.copy(
                calibrationTier = computeCalibrationTier(cur.isDemoMode, usedUnproc),
                effectiveCalibrationOffsetDb = effectiveCalibrationOffsetDb()
            )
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

# SonicLog — Acoustic DSP Research, Mathematics & Architecture

## 1. Suite Alignment & Architecture Overview
SonicLog (`com.soniclog.acoustics`) is the 9th native Android application in the **Log Suite**, adhering strictly to suite-wide engineering standards:
- **Stack:** Kotlin `2.0.21`, AGP `8.9.1`, KSP `2.0.21-1.0.28`, Jetpack Compose BOM `2025.01.00`, Material 3 OLED Pure Black (`#000000`) + Hot Pink (`#EC4899`), Room `2.7.1` (WAL + exported schema JSON in `app/schemas/`), DataStore `1.1.1`, WorkManager `2.10.0`, Jetpack Glance `1.1.1`, `compileSdk = targetSdk = 36`, `minSdk = 26`.
- **Zero-Internet Isolation:** Enforced at manifest merge (`tools:node="remove"`), runtime (`PackageManager` audit in `SonicLogApp`), and CI merged-manifest inspection.
- **Zero Audio Disk Persistence:** All `AudioRecord` frames live strictly in short-lived RAM buffers inside `AcousticEngineController`; only numerical decibel and spectral telemetry reach SQLite.

## 2. IEC 61672-1 Digital Frequency Weighting (`SplAndDosimeterEngine.kt`)
Standard IEC 61672-1:2013 defines analog A- and C-weighting transfer functions using four nominal pole frequencies:
$$f_1 = 20.598997\text{ Hz},\quad f_2 = 107.65265\text{ Hz},\quad f_3 = 737.86223\text{ Hz},\quad f_4 = 12194.217\text{ Hz}$$

At $f_s = 48000\text{ Hz}$, naive bilinear transformation of the high-frequency double pole $f_4$ maps double zeros to Nyquist ($z = -1$), creating up to `-6.4 dB` frequency-warping error at `16 kHz`. SonicLog solves this analytically with a 3-stage Direct-Form II Transposed biquad cascade:
1. Bilinear 2nd-order HP stage at $f_1$ (shared by A and C).
2. Bilinear 2nd-order HP pair at $(f_2, f_3)$ (A-weighting only).
3. Matched double-pole / double-zero high-frequency low-pass stage ($p = 0.1780, q = 0.1500$ at $48\text{ kHz}$; pre-warped bilinear fallback for arbitrary rates), analytically normalized so $|H(e^{j 2\pi \cdot 1000 / f_s})| = 1.000$ (`0.000 dB` at `1000 Hz`).

Resulting accuracy across `31.5 Hz – 16 kHz` at `48 kHz`: **maximum absolute deviation `≤ 0.035 dB`** (well inside IEC 61672-1 Class 1 tolerances).

### Time Weighting & Noise Dosimetry
- Exponential squared-pressure integration: Fast ($\tau = 125\text{ ms}$), Slow ($\tau = 1000\text{ ms}$), Impulse ($\tau_{\text{rise}} = 35\text{ ms}$, $\tau_{\text{decay}} = 1500\text{ ms}$).
- Statistical percentiles follow the international acoustic exceedance convention: $L_{10}$ (exceeded 10% of the time, 90th ascending percentile) $\ge L_{50} \ge L_{90}$ (residual floor, exceeded 90% of the time).
- Allowed exposure duration $T(L) = T_c / 2^{(L - L_c)/q}$ supporting both **EU / Latvia / NIOSH** ($L_c = 85\text{ dBA}, q = 3\text{ dB}$) and **OSHA** ($L_c = 90\text{ dBA}, q = 5\text{ dB}$), with 8-hour TWA $\text{TWA}_{8\text{h}} = L_c + \frac{q}{\log_{10} 2} \log_{10}(D / 100)$.

## 3. Spectral Analysis, Ultrasonic Detection & YIN Pitch (`SpectrumDspEngine.kt`)
- Iterative Cooley-Tukey Radix-2 FFT (`4096` or `8192` samples) with Hann or 4-term Blackman-Harris windowing and coherent/ENBW normalization.
- **ISO 266 30-Band 1/3-Octave RTA (`25 Hz – 20 kHz`)** integrates fractional bin overlap across $[f_c / 2^{1/6}, f_c \cdot 2^{1/6}]$ and applies log-frequency interpolated `.cal` microphone corrections (`CalFileParser.kt`).
- **16–22 kHz Ultrasonic / Coil-Whine Detector** estimates the median noise floor in the ultrasonic band and applies parabolic sub-bin interpolation to report peak frequency and dB prominence.
- **YIN Pitch Tracker** implements de Cheveigné & Kawahara's (2002) difference function accelerated to $O(N \log N)$ via Radix-2 FFT cross-correlation and prefix-sum energies, cumulative mean normalized difference function (CMNDF), threshold-0.15 first-minimum picking, and parabolic lag refinement for accurate fundamental frequency (`50–2000 Hz`) and cents (`-50..+50¢`).

## 4. ISO 3382 Room Acoustics & Signal Synthesis (`RoomAcousticsEngine.kt`, `AudioSignalGenerator.kt`)
- **Schroeder Backward Integration:** Locates the impulse peak, estimates tail noise floor, applies Lundeby-style truncation to avoid tail noise inflation, integrates $E[n] = \sum_{k=n}^{N-1} h^2[k]$ backward, and performs linear least-squares regression over `0..-10 dB` (EDT), `-5..-25 dB` (T20), and `-5..-35 dB` (T30).
- **Room Modes & Sabine/Eyring:** Computes all rectangular resonant frequencies $f_{p,q,r} = \frac{c}{2}\sqrt{(p/L)^2 + (q/W)^2 + (r/H)^2}$ in `20–300 Hz`, Schroeder frequency $f_S = 2000\sqrt{RT_{60}/V}$, and Sabine vs Eyring absorption curves.
- **Signal Generator & Loopback Latency:** Synthesizes Sine, Square, Sawtooth, White, Paul Kellet Pink (-3 dB/oct), Brown (-6 dB/oct), Log Sweep, and asymmetric Polarity Pulse waveforms, plus cross-correlation round-trip latency estimation on a 20 ms linear chirp probe.

## 5. Tamper-Evident SHA-256 Evidence & Snore Telemetry (`NoiseEvidenceEngine.kt`)
- Each saved record hashes a canonical UTF-8 payload linking `sequenceIndex | timestampMs | LAeq | LCeq | LZeq | LCpeak | snoreFlag | 30-band CSV | prevHashHex` via SHA-256 starting from a 64-zero genesis hash. Any single-bit alteration, timestamp shift, or row deletion is deterministically flagged at the exact broken index.
- Overnight snore classification evaluates 100–500 Hz pharyngeal energy prominence (`≥ +6 dB` above 2–8 kHz HF) and aggregates contiguous snore bursts into discrete events, Snore Index (`events/hr`), quiet ratio `%`, and an offline `soniclog_sleep_acoustics_v1` JSON summary for VitalLog.

## 6. Android Audio Honesty (`AudioDeviceInspector.kt`)
- Queries `AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED` at runtime and uses `MediaRecorder.AudioSource.UNPROCESSED` where available, gracefully falling back to `VOICE_RECOGNITION` (then `MIC`).
- Enumerates USB-C UAC and system audio paths via public `AudioDeviceInfo` APIs only, explicitly refusing to spoof non-root Bluetooth codec readouts (LDAC/aptX/LC3 are guarded behind `@hide` system APIs on stock Android).

# SonicLog — Local-First Acoustic Engineering, IEC 61672 SPL & DSP Lab

**Zero subscriptions · Zero cloud · 0 `INTERNET` permission · ZERO voice/PCM audio stored on disk · Hot Pink `#EC4899` OLED Pure Black · IEC 61672 A/C/Z SPL & EU/NIOSH/OSHA Dosimeter · 30-Band ISO 266 1/3-Octave RTA & Waterfall Spectrogram · 16–22 kHz Ultrasonic / Coil-Whine Detector · Acoustic RPM Tachometer · YIN Pitch Tuner · ISO 3382 Schroeder RT60 & Room Modes · Pure-Kotlin Signal Generator · USB-C UAC Inspector · SHA-256 Noise Evidence & Overnight Snore Telemetry · VitalLog & LogHub Synergy**

[English](#english) · [Latviešu](#latviešu) · [Research & Architecture](docs/RESEARCH_AND_DESIGN.md) · [Privacy Policy](PRIVACY.md)

> Native Android application built with **Kotlin 2.0**, **Jetpack Compose (Material 3 + OLED Pure Black `#000000` + Hot Pink `#EC4899`)**, **Room SQLite 2.7.1 (WAL mode + exported schema)**, **Jetpack Glance (`1.1.1`)**, **DataStore (`1.1.1`)**, and **WorkManager (`2.10.0`)**. Targeting **Android 16 (`compileSdk / targetSdk 36`)** down to **Android 8.0 (API 26)**, with live **English (`en`) + Latvian (`lv`)** localization.

---

## English

### Why SonicLog?
Smartphone sound meters typically inject ad SDKs, hide 1/3-octave RTA or RT60 behind recurring subscriptions, ignore OS microphone AGC/filtering, or record raw audio files to disk. **SonicLog v1.0.0** is the **9th app in the Log Suite** — a 100% offline, strictly honest pure-Kotlin acoustic measurement lab with **triple-layer zero-internet enforcement** (`tools:node="remove"`, runtime `PackageManager` self-audit, and CI merged-manifest verification) and **zero voice/PCM disk persistence**.

### Core Scientific & Acoustic DSP Capabilities

#### 1. IEC 61672 Calibrated SPL Meter & EU / NIOSH / OSHA Noise Dosimeter
- **Analytically Matched Biquad IIR Weighting Cascades (`48,000 Hz`)** — **A-weighting (`dBA`)**, **C-weighting (`dBC`)**, and **Z-weighting (`dBZ`, flat)** matched to the official IEC 61672-1:2013 reference table within `±0.04 dB` across `31.5 Hz – 16 kHz`.
- **Exponential Time Weighting** — **Fast (`125 ms`)**, **Slow (`1000 ms`)**, and **Impulse (`35 ms` rise / `1500 ms` decay)**.
- **Full Integrating Statistics** — Running $L_{Aeq}$, $L_{Cpeak}$, $L_{max}$, $L_{min}$, statistical percentiles ($L_{10}$, $L_{50}$, $L_{90}$), 8-hour TWA, Daily Noise Dose `%`, and **Remaining Safe Exposure Time**.
- **Configurable Exposure Standards** — **EU / Latvia / NIOSH (`85 dBA` criterion, `3 dB` exchange rate)** vs **OSHA (`90 dBA` criterion, `5 dB` exchange rate)**.
- **Honest Audio Path & Calibration Transparency** — Checks `AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED` and selects `AudioSource.UNPROCESSED` when supported, falling back cleanly to `VOICE_RECOGNITION` while displaying the active Calibration Tier badge (`Uncalibrated MEMS [UNPROCESSED/FALLBACK]` / `User Reference Offset (±dB)` / `USB-C .cal Mic Profile`).
- **Guided Calibration & `.cal` Parser** — `-20.0 .. +20.0 dB` reference offset plus Dayton UMM-6 / MiniDSP UMIK-1 `.cal` frequency-dB table parser applied logarithmically across all 30 1/3-octave RTA bands.

#### 2. FFT Spectrum, 30-Band ISO 266 RTA, Spectrogram, Ultrasonic & Pitch Lab
- **Pure-Kotlin Radix-2 FFT (`4096` / `8192`)** with **Hann** and **4-Term Blackman-Harris** windows.
- **30-Band ISO 266 1/3-Octave RTA (`25 Hz – 20 kHz`)** with floating peak-hold markers + live **Waterfall Spectrogram** Compose Canvas.
- **16–22 kHz Ultrasonic / Coil-Whine / Switching-PSU Detector** — sub-bin parabolic peak detection and prominence above ultrasonic noise floor.
- **Acoustic RPM & Harmonic Tachometer** — detects 50/60 Hz AC mains hum and calculates rotating fan/pump blade-pass speed (`RPM = freq × 60 / blades`).
- **YIN Fundamental Pitch & Instrument Tuner** — accurate $O(N \log N)$ FFT-accelerated fundamental frequency (`50–2000 Hz`), musical note (`A4`, `C4`, etc.), and `-50..+50¢` cents deviation bar.

#### 3. ISO 3382 Room Acoustics (RT60), Room Modes & Signal Generator
- **Impulse / Clap Capture & Schroeder Backward Integration** — computes **EDT, T20, T30 (RT60)** decay times, SNR, and interactive Energy Decay Curve (EDC) Canvas.
- **Rectangular Room Mode Calculator (`20–300 Hz`)** — Axial, Tangential, and Oblique resonant modes, Schroeder frequency ($f_S$), and Bolt room-ratio evaluation.
- **Sabine & Eyring Reverberation Panel Simulator** — models broadband acoustic absorption panels in real time.
- **Pure-Kotlin `AudioTrack` Signal Generator** — Sine, Square, Sawtooth, White Noise, Pink Noise (Paul Kellet 7-state filter), Brown Noise, Log Sweep (`20 Hz – 20 kHz`), and Polarity Pulse + **Acoustic Loopback Round-Trip Latency Estimator**.
- **USB-C UAC Audio Path Inspector** — inspects sample rates, channel counts, PCM encodings, and device types via public `AudioDeviceInfo` APIs (explicitly noting that non-root Bluetooth LDAC/aptX/LC3 codec readout is restricted to Android `@hide` APIs).

#### 4. Privacy-First SHA-256 Noise Evidence, Overnight Snore & Tinnitus Matcher
- **Tamper-Evident SHA-256 Hash-Chained Noise Evidence** — persists ONLY numerical decibel + 30-band 1/3-octave telemetry in Room SQLite (**ZERO voice/PCM audio stored on disk!**) with one-tap chain integrity verification and exports to **Markdown Compliance Report**, formula-safe **CSV**, and **`1080×1350` OLED Compliance Card PNG**.
- **Overnight Snore & Acoustic Sleep Telemetry** — optional user-started microphone foreground service detecting rhythmic 100–500 Hz snore signatures (zero voice audio saved!), computing **Snore Index (`events/hr`)**, peak dBA, quiet ratio `%`, and exporting an offline JSON summary ready for **VitalLog** sleep context.
- **Tinnitus Frequency Matcher** — interactive pure-tone pitch & level matcher with prominent non-medical-device disclaimer.
- **1-Tap Acoustic Demo Simulator & Glance Widget** — 6 live synthetic scenarios (*Quiet Office, Street Traffic, Concert/Club, Room Clap RT60, Overnight Snore, 18.4 kHz Coil Whine*) + home-screen **Jetpack Glance** widget + **LogHub** updates.

### Building & Testing
```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease
```

---

## Latviešu

**SonicLog v1.0.0** ir 9. lietotne **Log Suite** ekosistēmā — 100% bezsaistes, bez-abonementu akustikas un DSP inženierijas laboratorija ar **0 `INTERNET` atļauju**, **0 saglabātu balss/PCM audio failu** un **Hot Pink `#EC4899` OLED** dizainu:

- **IEC 61672 SPL mērītājs un ES / LV / NIOSH / OSHA dozimetrs** — analītiski precīzi **A (`dBA`), C (`dBC`), Z (`dBZ`)** biquad IIR filtri (`48 kHz`), **Fast / Slow / Impulse** laika svēršana, $L_{Aeq}$, $L_{Cpeak}$, $L_{10}/L_{50}/L_{90}$, 8h TWA, dienas trokšņa deva `%` un atlikušais drošais ekspozīcijas laiks.
- **30 joslu ISO 266 1/3-oktāvas RTA, ūdenskrituma spektrogramma un YIN skaņotājs** — Radix-2 FFT (`4096`/`8192`, Hanna un Blackman-Harris logi), **16–22 kHz ultraskaņas / spoļu sīkoņas detektors**, 50/60 Hz tīkla fona un ventilatoru **RPM tahometrs**, kā arī precīzs YIN pamatfrekvences skaņotājs (`-50..+50¢`).
- **ISO 3382 telpas akustika (RT60), modas un signālu ģenerators** — plaukšķa impulsa Šrēdera integrācija (**EDT, T20, T30**), taisnstūra telpas modas (`20–300 Hz`), **Sabīna / Eiringa** akustisko paneļu simulators, 8 signālu ģenerators, cilpas aiztures mērītājs un **USB-C UAC** `AudioDeviceInfo` inspektors.
- **Privātuma SHA-256 trokšņa pierādījumi un nakts krākšanas telemetrija** — Room SQLite datubāzē tiek glabāti tikai skaitliski dB un 1/3-oktāvas dati ar kriptogrāfisku SHA-256 ķēdi (Markdown, CSV, `1080×1350` PNG atbilstības karte un **VitalLog** miega JSON eksports), tinnīta toņa pieskaņošana, 1 klikšķa demo simulators, **Glance** logrīks un **LogHub** atjauninājumi.

# SonicLog Privacy Policy & Zero-Internet Guarantee

**Effective Date:** 2026  
**Package ID:** `com.soniclog.acoustics`

## 1. Triple-Layer Zero-Internet Guarantee (`0 INTERNET`)
SonicLog **never requests `android.permission.INTERNET` or `android.permission.ACCESS_NETWORK_STATE`**. Zero-internet isolation is enforced across three independent layers:
1. **Manifest Merge Strip:** Both `INTERNET` and `ACCESS_NETWORK_STATE` carry `tools:node="remove"` in `app/src/main/AndroidManifest.xml`, stripping any network permission even if a transitive dependency attempts to introduce one.
2. **Runtime Self-Audit:** On cold start (`SonicLogApp.onCreate`) and inside the Calibration & Settings Privacy Audit card, SonicLog verifies the installed APK's `PackageInfo.requestedPermissions` via Android `PackageManager`.
3. **CI Build Gate:** `.github/workflows/android-ci.yml` inspects every merged `AndroidManifest.xml` (Debug & Release) and fails the build if `INTERNET` or `ACCESS_NETWORK_STATE` appears.

SonicLog cannot transmit acoustic telemetry, sessions, calibration profiles, crash logs, or analytics to any server.

## 2. ZERO Voice or PCM Audio Storage on Disk
When you grant the optional `RECORD_AUDIO` permission and explicitly start the live microphone or background telemetry service, SonicLog reads PCM audio frames strictly into volatile RAM buffers to compute numerical IEC 61672 decibel levels, 30-band ISO 266 1/3-octave energies, FFT/YIN pitch metrics, and Schroeder RT60 decay curves.
- **No `.wav`, `.pcm`, `.m4a`, `.opus`, or voice recordings are ever created or persisted to internal or external storage.**
- Saved Noise Evidence and Overnight Snore sessions store **only numerical acoustic metadata** (timestamps, $L_{Aeq}$, $L_{Ceq}$, $L_{Zeq}$, $L_{Cpeak}$, 30 1/3-octave band levels, snore boolean flags, and SHA-256 chain hashes) inside an app-private Room SQLite database (`allowBackup="false"`, excluded from Android cloud backup and device transfer via `backup_rules.xml` and `data_extraction_rules.xml`).

## 3. Optional Permissions & Foreground Service
- **`RECORD_AUDIO`**: Required only for live microphone measurement. The built-in 6-scenario **Acoustic Demo Simulator** and room mode / Sabine / Eyring calculators work without granting microphone access.
- **`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`**: Used solely when you explicitly start a background noise dosimeter or overnight snore telemetry session, displaying a persistent notification with a 1-tap Stop & Save action.

## 4. Non-Medical & Calibration Honesty Disclaimer
- Uncalibrated smartphone MEMS microphones exhibit unit-to-unit variance and OS hardware limits; SonicLog visibly labels every measurement with its active calibration tier (`Uncalibrated MEMS [UNPROCESSED/FALLBACK]`, `User Reference Offset`, or `USB-C .cal Mic Profile`).
- Overnight Snore Telemetry and the Tinnitus Frequency Matcher are **informational engineering tools only** and are **not medical devices** or clinical diagnoses.

## 5. User-Controlled Offline Exports & Suite Synergy
Data leaves SonicLog only when you explicitly invoke the Android share sheet for a Markdown Compliance Report, formula-safe CSV table, `1080×1350` OLED Compliance Card PNG, or offline VitalLog Sleep Context JSON. Checking for app updates delegates locally via intent to **LogHub** (`com.loghub.suite.ACTION_CHECK_UPDATES`).

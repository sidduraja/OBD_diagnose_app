# OBD Telemetry & Diagnostics

Universal Android (Kotlin) OBD-II telemetry, diagnostics, and benchmarking app paired with a Python analysis engine.

## What's Inside
- **`android/`** — Native Android app (Kotlin 2.0, Room, MPAndroidChart, ViewBinding, R8 shrinking enabled on `release`)
  - **Overview:** Auto-detected vehicle header, link health (latency, Hz, drop rate), live **Fuel Usage graph** (`L/h` & `km/L`), RPM & Voltage rolling charts, `₹` trip & idling fuel economics, `0–60` / `0–100 km/h` timers, Demo Sim & CSV Replay (`1x`/`2x`/`5x`), Save/Share/Upload CSV.
  - **Explorer:** Automatic Mode `0100`–`01C0` PID bitmap discovery with color-coded live level meters (**Engine Load**, **Throttle**, **Brakes Est. Decel**, **RPM**, **Speed**, **Coolant**, **Voltage**, **Fuel Trim**, and all discovered PIDs) + searchable **Raw TX/RX Data Log** with optional VIN redaction.
  - **Diag:** Mode `0101` readiness, Mode `02` freeze frame, Mode `03`/`07`/`0A` DTCs (ECU header tagged), Mode `04` clear behind confirmation dialog, Mode `05`/`06`/`09`, fault-injection simulator switches (`SimFaultBus`), and live Pearson `r` sensor correlation.
  - **Trips:** In-gear benchmark testing (`G1`–`G6` ratio estimation, `0→30`, `20→60`, `30→80`, `40→100`, `60→100 km/h` pulls, per-gear stats), 30-day fuel spend (`₹`), and editable Room trip history.
  - **More:** Offline rule-based **AI Mechanic** (+ optional OpenAI-compatible API), **Upgrade Advisor**, **Repair/Mod History**, **Cloud CSV** (save to `Downloads/ObdDiagnostics/`, share, HTTP POST/PUT upload, remote GET download + replay), and **Settings** (vehicle profile override, tokens, VIN redaction).
- **`engine/`** — Companion Python package (`obd_engine`) for offline CSV analysis and decoding.

## Safety Note
- Default diagnostics are **read-only**. Mode `04` (clear DTCs) requires explicit confirmation. Mode `08` (actuator control) is disabled by default.
- Do not operate the app while driving.
- Brake intensity (`CALC`) and gear estimation (`EST`) are derived from speed/RPM; real ABS pressure requires manufacturer-specific UDS modules.

## Build Locally
1. Open `android/` in **Android Studio** (API 26+ target device or emulator).
2. Let Gradle sync and click **Run**.
3. **Demo Sim** is enabled by default so every feature works offline without an ELM327 adapter.

## Automated GitHub APK Builds
Pushing to `main` builds a downloadable debug APK artifact via GitHub Actions (`.github/workflows/android-apk.yml`).
To publish a downloadable GitHub Release APK:
```bash
git tag v1.0.0
git push origin v1.0.0
```

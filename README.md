# ECM-AX10 Audio

Audio-only Android recorder for the **Sony ECM-AX10** spatial microphone. Records without Sony’s Spatial Audio Video Tool / camera workflow.

Bring-up target: **Samsung Galaxy S10e** (USB host / OTG) + ECM-AX10.

## Status (MVP)

| Path | Status |
| --- | --- |
| Device detect (VID `054C` / PID `102F`) + USB permission | Working |
| Sample-rate picker (device-supported only; AX10 → Default + 48 kHz) | Working — **no resampling** |
| Bit depth picker (Default / 16 / 24 / 32-float) | Working for WAV capture path |
| Channel picker (Ambisonic / Binaural / Stereo / Mono) | UI + validation |
| Format picker (WAV / M4A / Opus; **no MP3**) | Working; invalid Ambisonic+lossy blocked |
| **2ch AudioRecord → WAV / M4A / Opus** | **Working end-to-end** |
| Ambisonic 4ch UAC2 isochronous → AmbiX WAV | **Stubbed**: descriptor probe + exclusive interface claim compile; iso IN transfer not implemented yet |
| Level meters + record/stop + foreground service | Working |
| MediaStore save under `Music/ECM-AX10` | Working |

## Requirements

- Android Studio Ladybug+ or JDK 17 + Android SDK 35
- Phone with **USB host (OTG)** — Galaxy S10e confirmed for bring-up
- ECM-AX10 on USB-C (bus-powered)

## Build

```bash
./gradlew :app:assembleDebug
```

Windows:

```powershell
.\gradlew.bat :app:assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Install on Galaxy S10e

1. Enable **Developer options** → **USB debugging**.
2. Connect the phone with a data cable (or deploy wirelessly).
3. Install:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

4. Unplug the PC cable if needed, attach **ECM-AX10** via USB-C / OTG.
5. Open **ECM-AX10 Audio**, grant **Microphone** (and notifications on Android 13+).
6. When prompted, grant **USB access** to the mic.
7. For a first recording: set channel to **Stereo** or **Binaural**, format **WAV**, tap **Record** / **Stop**.
8. Files land in the phone’s music library under **ECM-AX10** (`AX10_YYYYMMDD_HHMMSS_<mode>.wav`).

Hardware switch tips:

- **SPATIAL** — Ambisonic / binaural paths (Ambisonic app capture still needs the UAC2 iso module).
- **STEREO** — conventional 2ch.

## Architecture

Matches the project plan:

- `capture/` — `AudioRecordCapture` (2ch HAL) + `UsbUac2Capture` (Ambisonic exclusive USB; iso stub)
- `encode/` — `WavWriter`, `AacEncoder`, `OpusEncoder` (MediaCodec; no LAME/MP3)
- `device/` — AX10 profile, USB monitor, `FormatValidator`
- `session/` — recording state machine + Compose UI binding
- `service/` — microphone foreground service while recording

## USB identity

Confirmed on a Windows host with the mic attached:

- Vendor ID: `0x054C` (Sony)
- Product ID: `0x102F` (ECM-AX10)

## License

MIT (see `LICENSE`).

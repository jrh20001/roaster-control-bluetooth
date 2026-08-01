# RoastLink CORE — Coffee Roaster Control

BLE control tools for the FreshRoast SR800 coffee roaster with RoastLink CORE hardware. Includes an Android app and Python CLI tools.

## What it does

Controls and monitors the FreshRoast SR800 coffee roaster through a RoastLink CORE Bluetooth Low Energy (BLE) adapter. Provides real-time temperature readings, heater/fan control, and roast session logging.

## Components

```
RoastLink CORE ──BLE──▶ ╔══════════════════════╗
                         ║  Android App (v2.1)  ║
                         ║  (Kotlin/Java)       ║
                         ╚══════════════════════╝
                         ╔══════════════════════╗
                         ║  Python CLI Tools    ║
                         ║  (bleak/bleak)       ║
                         ╚══════════════════════╝
```

### Android App (`v2.1/`)

Native Android application written in Kotlin that connects to the RoastLink CORE via BLE. Features:

- Real-time temperature display (BT and ET)
- Heater percentage control (0-100%)
- Fan speed control (0-100%)
- Roast session recording and CSV export
- Profile management

### Python Tools (`python/`)

BLE command-line tools for Linux/macOS using the `bleak` library:

| Tool | Purpose |
|------|---------|
| `ble_probe_read.py` | Polls RoastLink CORE via BLE READ once per second, displays live table |
| `ble_probe_xread.py` | Polls using XREAD extension for extended sensor data |
| `info_poller.py` | Polls and logs all sensor info to a file |
| `main.py` | Entry point placeholder |

### Firmware (`roastlink-corev3-v1.1.1.bin`)

Pre-built firmware binary for the RoastLink CORE ESP32 board.

## Installation

### Android App

```bash
cd v2.1
./gradlew assembleDebug
# APK at: v2.1/app/build/outputs/apk/debug/app-debug.apk
```

Or open the `v2.1/` directory in Android Studio and build from there.

### Python Tools

```bash
cd python
uv sync  # or: pip install bleak
```

## Usage

### Python CLI

```bash
# Poll temperature data once per second
python3 ble_probe_read.py

# Poll with extended sensor data
python3 ble_probe_xread.py

# Log all sensor data to file
python3 info_poller.py
```

### Android App

1. Install the APK on your Android device
2. Power on the RoastLink CORE (attached to FreshRoast SR800)
3. Open the app — it auto-connects to the nearest RoastLink CORE
4. Tap "Start Roast" to begin recording
5. Adjust heater and fan as needed
6. Tap "Stop" to save the roast session as CSV

## BLE Protocol

The RoastLink CORE communicates over BLE using the Nordic UART Service (NUS):

- **Service UUID**: `6e400001-b5a3-f393-e0a9-e50e24dcca9e`
- **RX Characteristic** (write): `6e400002-b5a3-f393-e0a9-e50e24dcca9e`
- **TX Characteristic** (notify): `6e400003-b5a3-f393-e0a9-e50e24dcca9e`

### Telemetry fields

| Field | Description |
|-------|-------------|
| 0 | Heater percentage |
| 1 | Fan percentage |
| 2 | Bean Temperature (BT) |
| 3 | Environmental Temperature (ET) |
| 4 | Elapsed time (seconds) |

See `core_ble_hibean_api.md` and `xread_sensor_extension_api.md` for full protocol documentation.

## Hardware

- **RoastLink CORE**: ESP32-based BLE adapter for FreshRoast SR800
- **FreshRoast SR800**: 1lb capacity electric coffee roaster
- Firmware binary: `roastlink-corev3-v1.1.1.bin`

## Development

- `development-plan.md` — Development roadmap and notes
- `transcript.md` — Development conversation transcript
- `firmware-update.md` — Firmware update instructions
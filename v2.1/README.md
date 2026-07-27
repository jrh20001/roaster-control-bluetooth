# RoastLink CORE Android Control v2.1

Android app for controlling the **FreshRoast SR800** coffee roaster via **Bluetooth LE**
through the **RoastLink CORE** ESP32 module (firmware v1.1.1+).

## v2.1 New Features

- **XREAD protocol support** — reads BT, TH1, TH2, ET, AT, AH sensors
- **Sensor mapping**: BT=chamber/bean temp, TH2=heater temp, AT=ambient temp, ET=env temp, AH=humidity
- **Extended CSV export** with TH1, TH2, ET, AH fields and OK flags
- **Backward compatible** — falls back to legacy READ format if XREAD unavailable

## Features

- **BLE connection** to RoastLink_CORE via Nordic UART Service
- **Wi-Fi WebSocket fallback** at `ws://192.168.50.94:81/`
- **Live temperature graphs** (chamber, heater, ambient + RoR) with dark theme
- **Control graphs** (fan, heater, mode)
- **Fan/Heater adjustment** (0-10 scale)
- **Run/Cool mode toggle**
- **Data logging** with CSV + PNG export to Downloads/RoasterLogs/
- **Bluetooth configuration screen** for device discovery and MAC entry
- **Landscape orientation** matching the server-core web UI

## Build

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME=$HOME/Android/Sdk

./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

## BLE Protocol

| Data Flow | UUID | Details |
|-----------|------|---------|
| NUS Service | `6e400001-b5a3-f393-e0a9-e50e24dcca9e` | Nordic UART Service |
| RX (write) | `6e400002-b5a3-f393-e0a9-e50e24dcca9e` | OT2/OT1 semicolon commands |
| TX (notify) | `6e400003-b5a3-f393-e0a9-e50e24dcca9e` | XREAD or READ responses |

### XREAD Response (v1.1.0+)
```
XREAD;1;U=C;BT=nan;BTOK=0;ET=25.8;ETOK=1;TH1=131.1;TH1OK=1;TH2=28.3;TH2OK=1;AT=27.2;ATOK=1;AH=46.5;AHOK=1
```

| Field | Sensor | Source |
|-------|--------|--------|
| BT | Chamber/Bean temperature | Thermocouple |
| TH2 | Heater temperature | Thermistor GPIO2 |
| TH1 | Heater temperature (raw) | Thermistor GPIO1 |
| ET | Environmental temperature | Thermocouple |
| AT | Ambient temperature | SHT31 |
| AH | Ambient humidity | SHT31 |

### Legacy READ Response
```
counter,at,et,heater%,fan%,flag
```

## Files

| File | Description |
|------|-------------|
| `MainActivity.kt` | Main activity: UI, charts, BLE/XREAD control |
| `bluetooth/BluetoothService.kt` | BLE GATT with XREAD command support |
| `data/RoastSession.kt` | Data model, XREAD parser, logger |
| `data/RoastExporter.kt` | CSV/PNG export to MediaStore |
| `res/layout/activity_main.xml` | Landscape layout (sidebar + graphs) |

## Dependencies

- MPAndroidChart v3.1.0 — real-time temperature + control charts
- AndroidX AppCompat, Core KTX, Activity, ConstraintLayout, Material
- MediaStore API (API 29+) for file export
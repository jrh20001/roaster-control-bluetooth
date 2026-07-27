# Development Plan: SR800 Roaster Control Android App (Bluetooth)

## Overview

A native Android app (Kotlin) that communicates with a FreshRoast SR800 coffee roaster. The roaster has a **RoastLink CORE** ESP32 module on the network at `192.168.50.94` running firmware **v1.1.1** (upgraded from v1.0.5 → v1.1.0 → v1.1.1). The ESP32 already supports **both Wi-Fi (WebSocket)** and **BLE (Bluetooth Low Energy)** — the boot log confirms `✅ BLE advertising as RoastLink_CORE` with `enableBLE=true`.

Mirrors the existing `coffee-roaster-server-core` Dash web app in features and visual design (dark theme, live temp graph, control graph, sidebar with fan/heater controls, run/cool mode, logging + export).

## Hardware Context

| Component | Role | Protocol |
|-----------|------|----------|
| FreshRoast SR800 | Coffee roaster (heater + fan) | Controlled by ESP32 PWM |
| RoastLink CORE (ESP32) | Wi-Fi + BLE controller, 4-ch thermocouple ADC, SSR driver, SHT31, thermistors | **Wi-Fi WebSocket** (port 81) + **BLE NUS** (advertising as `RoastLink_CORE`) |
| PC / Phone | Runs the control UI | Connects via Wi-Fi WebSocket or BLE |

**Key finding from live probing (June 23, 2026, updated July 24, 2026):** The RoastLink CORE was successfully contacted at `http://192.168.50.94/`. It runs firmware v1.1.1, has BLE enabled and advertising, and uses the BLE Nordic UART Service protocol documented below.

## Live-Probed Protocol (RoastLink CORE v1.1.1)

### Wi-Fi WebSocket Protocol
- **Endpoint**: `ws://192.168.50.94:81/`
- **Handshake**: Send `"hello_ui"` on connect
- **Data rate**: ~10 Hz streaming temperature frames

### Temperature Data Frame (received at ~10 Hz)
```json
{"et": 76.4, "bt": 76.4, "et2": 226.9, "et3": 77.9, "at": 77.3, "ah": 51, "t": 367}
```

| Field | Description | Unit |
|-------|-------------|------|
| `et` | Environmental temperature (thermocouple) | °F |
| `bt` | Bean temperature (thermocouple) | °F |
| `et2` | Channel 3 (heater thermocouple near element) | °F |
| `et3` | Channel 4 (auxiliary) | °F |
| `at` | Ambient temperature (SHT31) | °F |
| `ah` | Ambient humidity (SHT31) | % |
| `t` | Elapsed time | seconds |

### Control Echo Frame (after sending a command)
```json
{"fan": 1, "heater": 0, "mirror_enabled": 1}
```
- `fan`: 0-10 scale (display)
- `heater`: 0-10 scale (display)
- `mirror_enabled`: 1 if mirror mode active

### Control Commands (send as WebSocket text frames)
```json
{"command": "fan_pct", "data": 50}
{"command": "heater_pct", "data": 30}
```
- `data`: 0-100 (percent duty cycle; ESP32 internally maps to 0-10 for echo)

### Event Frames
```json
{"type": "start"}
{"type": "stop"}
{"type": "ev", "t": 12345, "label": "Charge"}
{"type": "ping"}
```

### REST API Endpoints
| Endpoint | Method | Description |
|----------|--------|-------------|
| `/` | GET | Web dashboard (full control UI) |
| `/api/settings` | GET/POST | Read/write device configuration |
| `/api/notes` | POST | Save roast notes |
| `/logs/` | GET | List saved logs |
| `/logs/<file>.csv` | GET | Download log CSV |
| `/console` | GET | Serial console (WebSocket-based) |
| `/pid` | GET | Advanced PID settings |

### Settings from `/api/settings` (v1.1.1)
```json
{
  "ok": true,
  "ver": "1.1.1",
  "device": "CORE",
  "enableRDP": true,
  "enableModbus": true,
  "enableSerial": true,
  "enableBLE": true,
  "unitC": true,
  "pidEnabled": false,
  "fanMinDuty": 141,
  "fanPwmFreq": 960,
  "fanSR800": false,
  "heaterSR800": false,
  "calGainET": 1.0,
  "calOffsetET": 0.0,
  "calGainBT": 1.0,
  "calOffsetBT": 0.0,
  "tcTypeBT": 3,
  "tcTypeET": 3,
  "mirrorEnabled": true,
  "pidKp": 1.2,
  "pidKi": 0.02,
  "pidKd": 8.0,
  "pidSampleMs": 1000,
  "pidSetpointC": 200,
  "pidUseBT": false,
  "currentIp": "192.168.50.94"
}
```

### Log CSV Format (from saved roast)
```
Date:16.05.2026\tUnit:F\tCHARGE:00:10\t...\tDROP:08:44\t...
Time1\tTime2\tET\tBT\tET2\tET3\tAT\tAH\tEvent
00:00\t00:00\t72.5\t72.5\t229.8\t75.3\t75.7\t39.6\t
```

### BLE Protocol — Nordic UART Service (NUS)

**Service UUID**: `6e400001-b5a3-f393-e0a9-e50e24dcca9e`
- **RX (write commands)**: `6e400002-b5a3-f393-e0a9-e50e24dcca9e` — requires **write-with-response**
- **TX (notify data)**: `6e400003-b5a3-f393-e0a9-e50e24dcca9e`

#### Legacy READ Command (all firmware versions)
```
TX → RX: READ\n

RX → TX (notify): counter,at,et,heater_pct,fan_pct,flag\r\n

Example: 0,25.4,25.4,0,0,0
```

| Field | Description |
|-------|-------------|
| `counter` | Sample counter (seconds since boot) |
| `at` | Ambient temperature (SHT31) °C |
| `et` | Environmental temperature (thermocouple) °C |
| `heater_pct` | Heater duty cycle % (0-100) |
| `fan_pct` | Fan duty cycle % (0-100) |
| `flag` | Status flags |

#### XREAD Command (firmware v1.1.0+)
```
TX → RX: XREAD\n

RX → TX (notify): XREAD;1;U=C;BT=nan;BTOK=0;ET=25.4;ETOK=1;TH1=120.7;TH1OK=1;TH2=26.8;TH2OK=1;AT=26.6;ATOK=1;AH=48.6;AHOK=1
```

| Field | Description | Unit | OK Flag |
|-------|-------------|------|---------|
| `BT` | **Chamber/Bean temperature** (thermocouple) | °C | `BTOK` |
| `TH2` | **Heater temperature** (thermistor GPIO2) | °C | `TH2OK` |
| `TH1` | Heater temperature (thermistor GPIO1, raw) | °C | `TH1OK` |
| `ET` | Environmental temperature (thermocouple) | °C | `ETOK` |
| `BT` | Bean temperature (thermocouple) — **not used / OPEN** | °C | `BTOK` |
| `AT` | Ambient temperature (SHT31) | °C | `ATOK` |
| `AH` | Ambient humidity (SHT31) | % | `AHOK` |
| `U` | Unit for all temperatures | C/F | — |

**Sensor mapping summary** (Android app v2.1+):
- **BT** = Chamber / Bean temperature (thermocouple) — used as chamber plot
- **TH2** = Heater temperature (thermistor GPIO2) — used as heater plot
- **TH1** = Heater temperature (thermistor GPIO1, raw) — exported to CSV only
- **ET** = Environmental temperature (thermocouple channel 1) — fallback for BT/TH2
- **AT** = Ambient temperature (SHT31) — used as ambient plot
- **AH** = Ambient humidity (SHT31)
- **AH** = Ambient humidity (SHT31 sensor)

#### BLE Control Commands (both formats accepted)
```
JSON:    {"command": "fan_pct", "data": 50}
TC4 raw: DCFAN,50\n

JSON:    {"command": "heater_pct", "data": 30}
TC4 raw: OT1,30\n
```

#### BLE MTU Notes
- Linux (`bluez`) defaults to 23-byte MTU → 20-byte notify payload limit → may truncate XREAD
- Android BLE stack auto-negotiates MTU (typically 512 bytes) → **no truncation on Android**
- Test script at `python/ble_probe.py` confirmed full XREAD response works on Linux with MTU negotiation

### BLE Advertising (Confirmed Working — July 24, 2026)
- **Name**: `RoastLink_CORE`
- **Service UUID**: `6e400001-b5a3-f393-e0a9-e50e24dcca9e` (Nordic UART Service)
- **RX Characteristic (write)**: `6e400002-b5a3-f393-e0a9-e50e24dcca9e` — write-with-response required
- **TX Characteristic (notify)**: `6e400003-b5a3-f393-e0a9-e50e24dcca9e` — notifications
- **Protocol name**: "HiBean" (per firmware strings)
- **Data format**: Comma-separated TC4-style `counter,at,et,heater%,fan%,flag\r\n` (legacy READ)
- **XREAD format** (v1.1.0+): Semicolon-delimited key=value pairs with thermistor channels
- **Android MTU**: Native MTU exchange (typically 512 bytes) — no 23-byte Linux limitation
- **Boot log confirmation**: `[ble] boot init: enableBLE=true bleControllerReady=true` → `✅ BLE advertising as RoastLink_CORE`

## Connection Strategy: Two Options

### Option A: BLE (Preferred) — Direct BLE to RoastLink CORE
- The ESP32 already advertises as `RoastLink_CORE` via BLE
- No additional hardware needed
- The Android app connects directly to the roaster via BLE
- **Need**: Understand the BLE GATT service UUIDs and characteristic layout (requires firmware dump or BLE scanning)
- **Pro**: No internet/Wi-Fi dependency, direct device-to-device, no IP configuration
- **Con**: BLE protocol is unknown (needs reverse engineering of the ESP32 firmware)

### Option B: Wi-Fi WebSocket (Fallback) — Same as existing server-core
- Connect to `ws://192.168.50.94:81/` via Wi-Fi
- Protocol is fully documented and tested (we sent commands successfully)
- The Android app would use Wi-Fi instead of Bluetooth
- **Pro**: Protocol 100% known and working
- **Con**: Requires Wi-Fi network, need to configure IP/device discovery

**Recommended approach**: Develop the app to support **both** — use BLE as primary connection method and fall back to Wi-Fi WebSocket if BLE is unavailable or the user prefers.

### TC4 Serial Protocol (from commands.txt)
- Commands: comma/semicolon delimited, terminated with `\n`
- Commands supported and used:

| Command | Format | Description |
|---------|--------|-------------|
| Fan control | `DCFAN,duty` (0-100) | Ramp-limited fan PWM on IO3 |
| Heater control | `OT1,duty` (0-100) | SSR heater PWM on OT1 |
| Quick fan | `IO3,duty` (0-100) | Direct fan PWM (no ramp) |
| Fan step up | `IO3,UP` | Increment fan |
| Fan step down | `IO3,DOWN` | Decrement fan |
| Heater step up | `OT1,UP` | Increment heater |
| Heater step down | `OT1,DOWN` | Decrement heater |
| Fan step (alt) | `OT2,UP` / `OT2,DOWN` / `OT2,duty` | Alternative fan on OT2 |
| Read sensors | `READ` | Returns `ambient,chan1,chan2,chan3,chan4` |
| PID on/off | `PID,ON` / `PID,OFF` | Enable/disable PID loop |
| Roast start | `PID,START` | Reset timer + activate PID |
| Roast stop | `PID,STOP` | Turn off heater, set fan to auto-cool |
| Reset timer | `RESET` or `Reset` | Reset TC4 timer |
| Units | `UNITS,C` or `UNITS,F` | Set temperature scale |
| Filter | `FILT,lev1,lev2,lev3,lev4` | Digital filtering 0-100% |

### Streaming Data Format (from TC4 Android App)
The TC4 shield continuously streams comma-separated values terminated by `\r\n`:

```
counter,at,et,et_ror,bt,bt_ror,heater,fan
```

| Field | Description |
|-------|-------------|
| counter | Elapsed time in seconds |
| at | Ambient temperature |
| et | Environmental temperature (channel 1) |
| et_ror | Rate of rise for ET |
| bt | Bean temperature (channel 2) |
| bt_ror | Rate of rise for BT |
| heater | Heater duty cycle (0-100%) |
| fan | Fan duty cycle (0-100%) |

Constants starting with `#` are informational messages (e.g. `# PID Roast Start`).

### RoastMaster BLE Protocol (RBP) — Not Used Here
The RBP datasheet in `/docs` describes a **BLE GATT** protocol for Roastmaster iOS only. The TC4+ shield uses **Bluetooth Classic SPP**, not BLE. The RBP reference is provided for future BLE expansion but is **out of scope** for this app.

---

## App Architecture

### Tech Stack
- **Language**: Kotlin
- **Min SDK**: 26 (Android 8.0)
- **Target SDK**: 35 (Android 15)
- **Orientation**: `landscape` (locked)
- **Theme**: Dark theme matching server-core

### Key Dependencies (build.gradle.kts)

```kotlin
// UI
implementation("androidx.appcompat:appcompat:1.7.0")
implementation("androidx.core:core-ktx:1.15.0")
implementation("androidx.activity:activity:1.9.3")
implementation("androidx.constraintlayout:constraintlayout:2.2.1")
implementation("com.google.android.material:material:1.12.0")

// Charts (MPAndroidChart - actively maintained alternative to achartengine)
implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")

// File export
// Built-in: MediaStore API for saving to Pictures/Downloads
```

### Package Structure

```
app/src/main/java/com/roastercontrol/bt/
├── RoasterControlApp.kt           # Application class
├── MainActivity.kt                 # Main roast dashboard (landscape)
├── ui/
│   ├── theme/
│   │   └── Theme.kt                # Dark theme colors matching server-core
│   ├── dashboard/
│   │   ├── DashboardFragment.kt    # Main roast view (sidebar + graphs)
│   │   ├── SidebarControls.kt      # Fan/heater/mode/logging controls
│   │   ├── TempGraphView.kt        # Temperature + ROR line chart
│   │   └── ControlGraphView.kt     # Fan/heater/mode step chart
│   ├── settings/
│   │   ├── SettingsFragment.kt     # BT device picker
│   │   └── DeviceListAdapter.kt    # BT device list adapter
│   └── export/
│       └── ExportFragment.kt       # Export/share dialog
├── bluetooth/
│   ├── BluetoothService.kt         # SPP connection manager (connect/read/write)
│   ├── BluetoothDeviceManager.kt   # Discovery + pairing helper
│   └── ProtocolParser.kt           # Parse TC4 comma-separated streaming data
├── data/
│   ├── RoastSession.kt             # Data model for a roast session
│   ├── RoastLogger.kt              # Log incoming data points (in-memory list)
│   ├── RoastRepository.kt          # Save/load sessions to device storage
│   └── ChartRenderer.kt            # Build chart data from session (for PNG export)
└── util/
    ├── FileExporter.kt             # Save CSV, JSON, PNG to MediaStore / Downloads
    └── TemperatureConverter.kt     # °F ↔ °C conversion
```

### Layout Structure (XML / Jetpack Compose)

**Option A: Jetpack Compose** (preferred — faster iteration, modern)
- Landscape layout with a fixed sidebar (360dp) + expandable graph area
- Sidebar: bean type input, batch size, logging controls, fan/heater steppers, mode toggle, BT connection status
- Graph area: top graph (temp + ROR), bottom graph (control settings)

**Option B: ConstraintLayout in XML** (fallback if Compose adds complexity)
- Same visual structure as Compose but with traditional XML views + MPAndroidChart

**Decision**: Use **Jetpack Compose** with `ConstraintLayout` composables for the landscape dashboard layout.

---

## Implementation Phases

### Phase 1: Project Scaffolding & Bluetooth Service (3-5 hrs)

**1.1 — Android project scaffolding**
- Create Gradle project with AGP 8.7.3, Kotlin 2.1.0
- `build.gradle.kts` with dependencies
- `AndroidManifest.xml` with BLUETOOTH, BLUETOOTH_ADMIN, BLUETOOTH_CONNECT (API 31+), WRITE_EXTERNAL_STORAGE (legacy), READ_EXTERNAL_STORAGE
- App icon (coffee-related), dark theme XML

**1.2 — Bluetooth permission handling**
- Runtime permission requests for:
  - `BLUETOOTH_CONNECT` (API 31+)
  - `BLUETOOTH_SCAN` (API 31+)
  - `ACCESS_FINE_LOCATION` (legacy BT scan requirement)
- Graceful degradation if BT not available

**1.3 — BluetoothDeviceManager**
- Scan for BT classic devices
- List paired devices
- Return discovered devices with name + MAC address
- Adapter for device list UI

**1.4 — BluetoothService (SPP)**
- Connect to TC4+ BT module via RFCOMM
- UUID: `00001101-0000-1000-8000-00805F9B34FB`
- Sends commands (append `\n` automatically)
- Receives streaming data in a background thread
- Buffer incoming bytes, split on `\r\n`
- Emit parsed data lines via Flow/StateFlow to UI
- Auto-reconnect on disconnect
- Connection state: DISCONNECTED, CONNECTING, CONNECTED

**1.5 — ProtocolParser**
- Parse comma-separated lines from TC4
- Format: `counter,at,et,et_ror,bt,bt_ror,heater,fan`
- Validate line (skip lines starting with `#` or fewer than 8 fields)
- Emit `RoasterData` data class: `counter: Int, ambientTemp: Float, envTemp: Float, etRor: Float, beanTemp: Float, btRor: Float, heaterPct: Int, fanPct: Int`
- Handle temperature in °F (from TC4) → convert to °C for display

### Phase 2: Settings Screen — Bluetooth Configuration (2-3 hrs)

**2.1 — SettingsFragment layout**
- Top section: "Bluetooth Connection" with device list (paired + available)
- "Scan for devices" button
- Each device row shows name, MAC address, connection status
- Tap to connect
- Connection status indicator (grey = disconnected, yellow = connecting, green = connected)
- Previously connected device auto-connects on app start (saved to SharedPreferences)

**2.2 — Connection state management**
- Save last-connected device MAC to SharedPreferences
- On app start: attempt auto-connect to last device
- Show toast/status on connect/disconnect

### Phase 3: Dashboard — Live Roast View (5-8 hrs)

**3.1 — SidebarControls composable**
Mirrors the server-core sidebar exactly:

- Bean type text input (full-width, large 32px font)
- Batch size number input
- **Logging section**: START/STOP button with red/green indicator
- **Fan setting**: down arrow | value display (0-10) | up arrow — on click, sends `IO3,UP` / `IO3,DOWN` (or `DCFAN,{pct}`)
- **Heater setting**: down arrow | value display (0-10) | up arrow — on click, sends `OT1,UP` / `OT1,DOWN`
- **Mode toggle**: RUN/COOL display with toggle button — COOL forces fan=100%, heater=0%
- BT connection status (device name + green/grey dot)
- Date-time display
- Export message area

**3.2 — TempGraphView**
- Real-time line chart: chamber temp, environmental temp, heater temp, rate of rise (ROR)
- Y-axis: Temperature °C (0-250°C) — left side
- Y2-axis: Rate of Rise °C/min (0-250) — right side
- X-axis: Time in seconds (rolling window, auto-scroll)
- Dark theme (background #1e1e1e, paper #2d2d2d, text #e0e0e0)
- Legend at top-left
- Minor gridlines every 8 units, major every 60s
- Uses `LineChart` from MPAndroidChart

**3.3 — ControlGraphView**
- Real-time step chart: fan (0-10), heater (0-10), run/cool (0/1)
- Same dark theme
- X-axis shared with temp graph
- Smaller height (proportional to server-core's 800px/400px split)

**3.4 — Update loop**
- Every 1 second (matching server-core's 1000ms interval):
  1. Read latest data from BluetoothService
  2. If logging: add to RoastLogger
  3. Send current fan/heater/mode commands to BT
  4. Update temp graph figure
  5. Update control graph figure

**3.5 — Mode logic**
- RUN mode: fan/heater adjustable by user, commands sent directly
- COOL mode: force fan=100%, heater=0%, disable fan/heater up/down buttons
- On mode toggle: immediately send override commands
- Color: COOL = blue (#64b5f6), RUN = red (#ff5252)

### Phase 4: Data Logging & Export (3-5 hrs)

**4.1 — RoastLogger**
- List of `RoasterDataPoint` data class instances
- Fields: time_sec, ambient_temp, chamber_temp, heater_temp, humidity, fan_setting, heater_setting, run_cool_setting
- Start: clear list, capture bean type + batch size + start timestamp
- Stop: finalize, trigger export

**4.2 — CSV export**
- Write CSV file with column headers matching server-core's format
- Save to `Downloads/RoasterLogs/` directory
- Filename: `YYYYMMDD-HHMM-BeanType-BatchSize.csv`

**4.3 — JSON export**
- Write JSON array matching server-core's JSON format (list of dicts)
- Save alongside CSV

**4.4 — PNG export (chart screenshot)**
- Render the chart panel to a Bitmap
- Use `View.draw()` to capture Compose/MPAndroidChart view
- Save as PNG to `Downloads/RoasterLogs/`
- Filename: `YYYYMMDD-HHMM-BeanType-BatchSize.png`

**4.5 — Share intent**
- After export, show Snackbar with "Saved!" + "Share" action
- Use `FileProvider` to share files via Android share sheet

### Phase 5: Polish & Testing (3-5 hrs)

**5.1 — Verified by real data testing**
- Test with real CSV/JSON data from existing server-core app sessions
- Load `20260611-1711-PERU-250.json` into mock BT parser to verify chart rendering

**5.2 — Mock mode for development**
- Without a real TC4+ shield, app should generate mock temperature curves
- Mock behaves like a roast starting from ambient (25°C), rising to 200°C+ with realistic RoR
- Fan/heater controls affect mock curves (simplified thermal model)

**5.3 — Error handling**
- BT disconnect → show indicator, reconnection attempt UI
- Permission denied → snackbar with explanation
- Storage write failure → toast with error details

**5.4 — Edge cases**
- App rotation (locked to landscape, no re-layout needed)
- App backgrounded → keep BT connection alive (foreground service?)
- Large roast sessions (60 min @ 1Hz = 3600 data points) → lazy export
- Empty data export → show "No data logged" like server-core

---

## Data Model

```kotlin
data class RoasterDataPoint(
    val timeSec: Double,
    val ambientTemp: Float,
    val chamberTemp: Float,
    val heaterTemp: Float,
    val humidity: Int?,
    val fanSetting: Int,
    val heaterSetting: Int,
    val runCoolSetting: String   // "run" or "cool"
)

data class RoastSession(
    val startTime: Long,         // System.currentTimeMillis()
    val beanType: String,
    val batchSize: Int,
    val dataPoints: List<RoasterDataPoint>
)
```

## File Export Structure

```
Downloads/
└── RoasterLogs/
    ├── 20260611-1711-PERU-250.csv
    ├── 20260611-1711-PERU-250.json
    └── 20260611-1711-PERU-250.png
```

Export flow (matching server-core):
1. User stops logging
2. Compute rate of rise (rolling window=10, diff() * 60)
3. Save CSV (all columns)
4. Save JSON (same data)
5. Render export figure (light-themed subplots: temp + ROR top, controls bottom)
6. Save PNG
7. Show message: "Saved to X.json and Y.png"

---

## Visual Design Reference (Server-Core Colors)

| Element | Color | Hex |
|---------|-------|-----|
| Background | Dark grey | `#1e1e1e` |
| Panel/Card | Medium grey | `#2d2d2d` |
| Text | Light grey | `#e0e0e0` |
| Accent (start logging) | Green | `#4CAF50` |
| Stop logging | Red | `#ff5252` |
| Cool mode | Blue | `#64b5f6` |
| Borders | Medium grey | `#444` |
| Button bg | Darker grey | `#333` |
| ROR line | Yellow | `#ffca28` |

Font: Arial, sans-serif, base size 150% (18sp), sidebar buttons 48px equivalent (32sp), input text 32px (24sp)

---

## Protocol Command Mapping

| Server-Core Action | TC4 Command | Notes |
|--------------------|-------------|-------|
| Fan ↑ (0→1) | `IO3,UP` | Sends step up |
| Fan ↓ (1→0) | `IO3,DOWN` | Sends step down |
| Fan = N (0-10 → 0-100%) | `DCFAN,{N*10}` | Normalized to 0-100 |
| Heater ↑ (0→1) | `OT1,UP` | Sends step up |
| Heater ↓ (1→0) | `OT1,DOWN` | Sends step down |
| Heater = N (0-10 → 0-100%) | `OT1,{N*10}` | Normalized to 0-100 |
| Cool mode | `DCFAN,100` + `OT1,0` | Fan 100%, heater 0% |
| Run mode (from cool) | `DCFAN,0` + `OT1,0` | Reset to 0 |
| Start logging | `PID,START` | Optional — resets timer |
| Stop logging | `PID,STOP` | Optional — auto-cool |

Command scaling: The existing server-core uses 0-10 for display but sends 0-100% as `fan_pct`/`heater_pct` (multiply by 10). The TC4 protocol also uses 0-100 for duty cycle. The app display should show 0-10 (matching server-core UX) and convert: `displayValue * 10 = dutyPercent`.

---

## Open Questions (to resolve during development)

1. **OT1 vs OT2 for heater**: Which output port (OT1 or OT2) does the TC4+ use for the SR800 SSR heater? The existing aArtisan sketch typically uses OT1 for heater, IO3 for DC fan, and OT2 is unused. Verify with the actual hardware setup.

2. **Data streaming vs READ polling**: The TC4 streams data continuously when connected. Does the aArtisan sketch on the user's TC4+ stream data at a fixed rate (e.g. every 1s), or does it only respond to `READ` commands? The existing Android app shows continuous streaming — confirm this is the current behavior.

3. **PID or manual mode**: The existing server-core has no PID — it's manual fan/heater control. The TC4 Android app has PID ON/OFF buttons. Which mode is the user running? Assume manual mode unless specified.

4. **aArtisan sketch variant**: Which specific Arduino sketch is flashed on the TC4+? The docs reference several variants (aArtisanQ_PID, standard TC4, Roastlogger mode). The serial command set varies slightly. Confirm which sketch.

---

## Files to Create

```
roaster-control-bluetooth/v2.0/                     # New version directory
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/roastercontrol/bt/
│       │   ├── MainActivity.kt
│       │   ├── RoasterControlApp.kt
│       │   ├── bluetooth/
│       │   │   ├── BluetoothService.kt
│       │   │   ├── BluetoothDeviceManager.kt
│       │   │   └── ProtocolParser.kt
│       │   ├── data/
│       │   │   ├── RoastSession.kt
│       │   │   ├── RoastLogger.kt
│       │   │   ├── RoastRepository.kt
│       │   │   └── ChartRenderer.kt
│       │   ├── ui/
│       │   │   ├── theme/Theme.kt
│       │   │   ├── dashboard/
│       │   │   │   ├── DashboardFragment.kt
│       │   │   │   ├── SidebarControls.kt
│       │   │   │   ├── TempGraphView.kt
│       │   │   │   └── ControlGraphView.kt
│       │   │   ├── settings/
│       │   │   │   ├── SettingsFragment.kt
│       │   │   │   └── DeviceListAdapter.kt
│       │   │   └── export/
│       │   │       └── ExportFragment.kt
│       │   └── util/
│       │       ├── FileExporter.kt
│       │       └── TemperatureConverter.kt
│       └── res/
│           ├── drawable/ic_launcher_foreground.xml
│           ├── drawable/ic_launcher_background.xml
│           ├── mipmap-anydpi-v26/ic_launcher.xml
│           ├── values/themes.xml
│           ├── values/colors.xml
│           └── values/strings.xml
├── build.gradle.kts                                 # Root Gradle
├── settings.gradle.kts
├── gradle.properties
├── gradle/wrapper/gradle-wrapper.properties
└── README.md
```

---

## Estimated Timeline

| Phase | Tasks | Est. Time |
|-------|-------|-----------|
| 1 | Project scaffolding + Bluetooth service | 3-5 hrs |
| 2 | Settings screen (BT configuration) | 2-3 hrs |
| 3 | Dashboard (sidebar, graphs, real-time update) | 5-8 hrs |
| 4 | Data logging + CSV/JSON/PNG export | 3-5 hrs |
| 5 | Polish, mock mode, testing with real data | 3-5 hrs |
| **Total** | | **16-26 hrs** |

---

## v2.1 Firmware Update Plan (Post-Android App)

After the Android app is functional with v1.1.1, the next step is updating the RoastLink CORE firmware from v2.0 to v2.1 to add native support for the XREAD sensor data in the app's data model and export formats.

### v2.1 Firmware Goals
1. **Native XREAD integration** — Ensure XREAD is the primary data path for BLE (not legacy READ)
2. **Thermistor calibration settings** — Add `calGainTH1`, `calOffsetTH1`, `calGainTH2`, `calOffsetTH2` to `/api/settings`
3. **Sensor enable/disable flags** — Per-sensor enable in settings (e.g., `enableTH1`, `enableTH2`, `enableSHT31`)
4. **XREAD version bump** — Increment XREAD format version to 2 with metadata (firmware version, sensor config hash)
5. **BLE MTU negotiation enforcement** — Ensure firmware requests MTU > 200 on connection
6. **WebSocket parity** — Add XREAD-equivalent JSON frame to WebSocket stream for Wi-Fi clients

### v2.1 Data Model Extension (Android App)
```kotlin
data class RoasterDataPoint(
    val timeSec: Double,
    // Legacy / WebSocket
    val ambientTemp: Float,      // AT (SHT31)
    val chamberTemp: Float,      // ET (thermocouple)
    val heaterTemp: Float,       // ET2 (heater thermocouple)
    val humidity: Int?,          // AH (SHT31)
    // XREAD (BLE native)
    val th1: Float?,             // TH1 thermistor (heater)
    val th1Ok: Boolean,
    val th2: Float?,             // TH2 thermistor (chamber/bean)
    val th2Ok: Boolean,
    val et: Float?,              // ET thermocouple
    val etOk: Boolean,
    val bt: Float?,              // BT thermocouple (unused/OPEN)
    val btOk: Boolean,
    val at: Float?,              // AT SHT31
    val atOk: Boolean,
    val ah: Float?,              // AH SHT31
    val ahOk: Boolean,
    val unit: Char,              // 'C' or 'F'
    val fanSetting: Int,
    val heaterSetting: Int,
    val runCoolSetting: String   // "run" or "cool"
)
```

### v2.1 Testing Checklist
- [ ] Android app parses XREAD v2 with all OK flags
- [ ] CSV export includes TH1, TH2, OK columns
- [ ] JSON export includes full XREAD payload
- [ ] WebSocket fallback provides equivalent sensor data
- [ ] Settings screen shows thermistor calibration
- [ ] OTA update from v1.1.1 → v2.1 works via `/update` endpoint

### Diagnostic Script
Use `/home/jerry/projects/roaster-control-bluetooth/python/ble_probe.py` to verify XREAD response after v2.1 flash.
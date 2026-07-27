# RoastLink CORE Firmware: Update & Reverse Engineering

## Device Identity

- **Device**: RoastLink CORE (ESP32-based coffee roaster controller)
- **Current firmware**: v1.0.5 (as of June 2026)
- **Developer**: Pavel Poboruev (build paths: `/Users/pavelpoboruev/...`)
- **Build system**: PlatformIO (ESP32 Arduino framework)
- **BLE stack**: NimBLE (ESP-IDF native BLE stack)

## Current State

```
http://192.168.50.94/
  ├── /             ← Web dashboard (live temp graph, controls, logging)
  ├── /api/settings ← Read/write device configuration (GET/POST)
  ├── /api/notes    ← Save roast notes
  ├── /ota/status   ← OTA update status
  ├── /ota/check    ← Trigger OTA check (download URL)
  ├── /ota/progress ← OTA download progress
  ├── /logs/        ← Saved roast CSV logs
  ├── /console      ← Live serial console
  ├── /pid          ← Advanced PID settings
  ├── /info         ← Device diagnostics
  └── /u            ← OTA update page (upload-only)
```

---

## Method 1: OTA Download (Firmware Available on Update Server)

When the firmware is available on the public OTA server (`ota.roastlink.com`), you can download it without touching the device's USB port.

### Step-by-Step

**1. Check current and latest versions:**
```bash
curl -s http://192.168.50.94/ota/status
```
Returns:
```json
{"ok":true,"mode":"STA","current":"1.0.5","remote":"1.0.6","available":true}
```

**2. Trigger the OTA check to reveal download URLs:**
```bash
curl -s http://192.168.50.94/ota/check
```
Returns:
```
Version: 1.0.6
Manifest: https://ota.roastlink.com/corev3/manifest.json
Remote: 1.0.6
BIN: https://ota.roastlink.com/corev3/roastlink-corev3-v1.0.6.bin
```

**3. Download the firmware binary:**
```bash
curl -s -o roastlink-corev3-v1.0.6.bin \
  "https://ota.roastlink.com/corev3/roastlink-corev3-v1.0.6.bin"
```

**4. Download the manifest for version info:**
```bash
curl -s https://ota.roastlink.com/corev3/manifest.json
```
Returns:
```json
{"version":"1.0.6","bin":"https://ota.roastlink.com/corev3/roastlink-corev3-v1.0.6.bin","sha256":""}
```

### Extract Protocol Strings from Firmware Binary

Once downloaded, use `strings` to extract BLE UUIDs, command formats, and debug strings:

```bash
# Extract all readable strings
strings roastlink-corev3-v1.0.6.bin | grep -iE \
  "uuid|service|characteristic|notify|command|ble|gatt|fan|heater|hello" | sort -u

# Find specific BLE UUIDs
strings roastlink-corev3-v1.0.6.bin | grep -E "^[0-9a-f]{8}-[0-9a-f]{4}-" | sort -u
```

#### Key strings to look for:

| What to find | Example string |
|-------------|----------------|
| BLE Service UUID | `6e400001-b5a3-f393-e0a9-e50e24dcca9e` |
| BLE RX Characteristic | `6e400002-b5a3-f393-e0a9-e50e24dcca9e` |
| BLE TX Characteristic | `6e400003-b5a3-f393-e0a9-e50e24dcca9e` |
| BLE protocol name | `HiBean` |
| BLE debug logs | `[BLE TX] %s`, `[BLE RX] %s`, `[BLE makeHiBeanResponse] %s` |
| Command names | `fan_pct`, `heater_pct`, `hello_ui` |
| RoastMaster RDP | `RDP_1.0`, `RPSerial`, `RPEpoch` |
| OTA server | `ota.roastlink.com/corev3/manifest.json` |
| Developer path | `/Users/pavelpoboruev/.platformio/...` |
| BLE advertising | `BLE advertising as RoastLink_` |

### Verify the downloaded binary matches the running firmware

```bash
# Check device version
curl -s http://192.168.50.94/api/settings | python3 -c \
  "import sys,json; d=json.load(sys.stdin); print(d['ver'])"
```

---

## Method 2: USB Flash Dump (Firmware NOT on Update Server)

When the device has custom firmware not available on the public OTA server, you must dump the flash via USB.

### Prerequisites

- USB-to-UART adapter built into the ESP32 dev board (typically CP2102 or CH340)
- `esptool.py` installed
- Physical access to the device

### Install esptool

```bash
pip3 install esptool
```

### Connect and Dump

1. **Connect ESP32 to computer via USB**
2. **Identify the serial port:**
   ```bash
   ls /dev/ttyUSB* /dev/ttyACM*
   ```
   Common: `/dev/ttyUSB0` (CP2102/CH340) or `/dev/ttyACM0` (native USB)

3. **Read the full flash (4MB = 0x400000):**
   ```bash
   esptool.py --port /dev/ttyUSB0 --baud 921600 read_flash 0 0x400000 flash_dump.bin
   ```
   **Important:** May need to hold GPIO0 to GND during power-on to enter download mode.

4. **Extract strings** (same as OTA method):
   ```bash
   strings flash_dump.bin | grep -iE "uuid|6e40|ble|command" | sort -u
   ```

### ESP32 Memory Layout

The ESP32 flash is typically 4MB (0x400000). The relevant sections are:

| Offset | Size | Content |
|--------|------|---------|
| `0x0000` | 0x1000 | Bootloader |
| `0x8000` | 0x1000 | Partition table |
| `0x10000` | ~1.9MB | Firmware (sketch) |
| `~0x1F0000` | ~1.5MB | LittleFS (logs, settings) |

The firmware binary we care about is in the sketch partition. User settings (WiFi credentials, calibration) are in LittleFS, not in the firmware binary.

### OTA Server Binary vs USB Dump

| Aspect | OTA Download | USB Dump |
|--------|-------------|----------|
| What you get | Raw firmware binary (sketch partition only) | Full flash (bootloader + partitions + sketch + filesystem) |
| Identical to running firmware | Yes (same signed binary) | Yes (exact copy of what's on chip) |
| User settings embedded | No (settings in LittleFS partition) | Yes (LittleFS content included) |
| Re-flashable | Yes | Yes |
| BLE UUIDs and strings | Yes | Yes |

Both methods yield the same firmware binary for the sketch partition. The OTA `.bin` file IS the exact sketch binary that gets flashed.

---

## Method 3: Live Protocol Probing (No Binary Needed)

The most practical approach for understanding the device's protocols is to interact with the live device directly. This works for ANY firmware version, even custom builds.

### WebSocket Protocol Probe

```python
import websocket, json, time

ws = websocket.create_connection('ws://192.168.50.94:81/', timeout=5)
ws.send('hello_ui')  # Register as UI client
time.sleep(0.5)

# Read data frames (temperature, status)
for i in range(10):
    msg = ws.recv()
    print(json.loads(msg))
    time.sleep(0.1)

# Send a control command
ws.send(json.dumps({"command": "fan_pct", "data": 50}))

ws.close()
```

### BLE Protocol Probe

```python
import asyncio
from bleak import BleakScanner, BleakClient

NUS_RX = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"

async def probe():
    device = await BleakScanner.find_device_by_filter(
        lambda d, ad: "RoastLink" in (ad.local_name or d.name or ""))
    async with BleakClient(device.address) as client:
        rx = client.services.get_characteristic(NUS_RX)
        await client.write_gatt_char(rx, b"OT2;100\n", response=True)

asyncio.run(probe())
```

### REST API Probe

```bash
# Device info
curl -s http://192.168.50.94/api/settings

# Device diagnostics
curl -s http://192.168.50.94/info

# Saved logs
curl -s http://192.168.50.94/logs/
```

---

## Firmware Analysis Results (v1.0.5)

### Confirmed BLE Protocol

| Item | Value |
|------|-------|
| **Advertising name** | `RoastLink_CORE` |
| **Service UUID** | `6e400001-b5a3-f393-e0a9-e50e24dcca9e` (Nordic UART Service) |
| **RX char (phone→device)** | `6e400002-b5a3-f393-e0a9-e50e24dcca9e` (write commands) |
| **TX char (device→phone)** | `6e400003-b5a3-f393-e0a9-e50e24dcca9e` (notify data) |
| **Protocol name** | "HiBean" |
| **Write type** | `write-with-response` (WRITE_TYPE_DEFAULT) |
| **Command delimiter** | Semicolon (`;`) — NOT comma or JSON |
| **Fan command** | `OT2;<duty%>\n` (e.g. `OT2;100\n` for full speed) |
| **Heater command** | `OT1;<duty%>\n` (e.g. `OT1;50\n` for 50%) |
| **Read data command** | `READ\n` |
| **Data response format** | `counter,at,et,heater%,fan%,flag\r\n` |

### Confirmed WebSocket Protocol

| Item | Value |
|------|-------|
| **Endpoint** | `ws://192.168.50.94:81/` |
| **Handshake** | `"hello_ui"` |
| **Command format** | `{"command": "fan_pct", "data": 50}` (0-100 scale) |
| **Data frame** | `{"et":76.4,"bt":76.4,"et2":226.9,"et3":77.9,"at":77.3,"ah":51,"t":367}` |
| **Control echo** | `{"fan":1,"heater":0,"mirror_enabled":1}` |

### BLE vs WebSocket Key Differences

| Aspect | BLE | WebSocket |
|--------|-----|-----------|
| Command format | `OT2;50\n` (semicolon) | `{"command":"fan_pct","data":50}` (JSON) |
| Handshake required | No | Yes (`hello_ui`) |
| Data format | `counter,at,et,heater,fan,flag` | Full JSON with all channels |
| Write type | Write-with-response | Text frame |

---

## What Can't Be Done Over Wi-Fi

| Operation | Possible? | Why |
|-----------|-----------|-----|
| Download firmware from OTA server | ✅ Yes | Via `/ota/check` endpoint |
| Download firmware directly from device | ❌ No | No flash read endpoint on web server |
| Arduino OTA flash read (`esptool over TCP`) | ❌ No | Port 3232 is closed |
| Decompile firmware binary back to source | ❌ No | Compiled to Xtensa machine code |
| Extract strings and UUIDs from binary | ✅ Yes | Via `strings` on downloaded binary |
| Reverse-engineer BLE protocol | ✅ Yes | Live probing + string analysis |
| Flash custom firmware over USB | ✅ Yes | Via `esptool.py write_flash` |
| Flash custom firmware over Wi-Fi OTA | ✅ Yes | Via `/u` web upload page (ElegantOTA) |

---

## OTA Update via Web Interface

To install an update on the device (not just download it):

```bash
# Upload firmware binary via the /u endpoint
curl -F "firmware=@roastlink-corev3-v1.0.6.bin" \
  http://192.168.50.94/update
```

Or use the web UI: navigate to `http://192.168.50.94/u` and upload the `.bin` file.

---

## References

- Firmware binary: `/home/jerry/projects/roaster-control-bluetooth/roastlink-corev3-v1.0.5.bin`
- Development transcript: `/home/jerry/projects/roaster-control-bluetooth/transcript.md`
- Development plan: `/home/jerry/projects/roaster-control-bluetooth/development-plan.md`
- BLE test scripts: `/tmp/ble_test_roastlink*.py`
- OTA manifest: `https://ota.roastlink.com/corev3/manifest.json`
- Device web UI: `http://192.168.50.94/`

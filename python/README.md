# RoastLink CORE BLE Diagnostic Tools

Python diagnostic scripts for the RoastLink CORE coffee roaster controller (ESP32 + BLE).

## Setup

```bash
cd python
uv sync
```

## Scripts

### `ble_probe_xread.py`
Polls BLE XREAD command once per second, displays horizontal table.

```bash
# Default: finds "RoastLink" device
uv run python ble_probe_xread.py

# Specify different device name filter
uv run python ble_probe_xread.py "MyRoaster"

# Specify interval (seconds)
uv run python ble_probe_xread.py "RoastLink" 2.0
```

**Output columns**: Elapsed, ET, ETok, BT, BTok, TH1, TH1ok, TH2, TH2ok, AT, ATOk, AH, AHok

**Sensor mapping** (Android app v2.1+):
- BT = Chamber/Bean temperature (thermocouple)
- TH2 = Heater temperature (thermistor GPIO2)
- AT = Ambient temperature (SHT31)
- TH1 = Heater temperature (thermistor GPIO1, raw)

### `ble_probe_read.py`
Polls BLE READ command once per second, displays horizontal table.

```bash
uv run python ble_probe_read.py
```

**Output columns**: Elapsed, BT, ET, HEATER%, FAN%

### Firmware Compatibility
| Firmware | READ | XREAD |
|----------|------|-------|
| 1.0.5    | ✅   | ❌    |
| 1.1.0+   | ✅   | ✅    |

## Device
- **Advertising name**: `RoastLink_CORE`
- **Service**: Nordic UART (6e400001-b5a3-f393-e0a9-e50e24dcca9e)
- **RX (write)**: 6e400002-b5a3-f393-e0a9-e50e24dcca9e
- **TX (notify)**: 6e400003-b5a3-f393-e0a9-e50e24dcca9e
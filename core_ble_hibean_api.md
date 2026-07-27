# CORE BLE HiBean API

This document describes the BLE command surface used by CORE-family firmware builds that compile the shared `src/main.cpp` path with `FEAT_BLE=1`.

Applies to:

- RoastLink CORE

## Transport

RoastLink exposes a Nordic UART-style BLE service.

| Purpose | UUID |
| --- | --- |
| Service | `6e400001-b5a3-f393-e0a9-e50e24dcca9e` |
| RX write | `6e400002-b5a3-f393-e0a9-e50e24dcca9e` |
| TX notify/read | `6e400003-b5a3-f393-e0a9-e50e24dcca9e` |

Commands are ASCII text written to RX. Responses are sent through TX notifications.

## Status

### `READ`

Requests current live status.

```text
READ
```

Response format:

```text
0,BT,ET,HEATER,FAN,0\r\n
```

Example:

```text
0,205.4,218.7,35,70,0
```

Fields:

| Field | Meaning |
| --- | --- |
| `0` | Status/channel marker |
| `BT` | Bean temperature |
| `ET` | Environment temperature |
| `HEATER` | Heater output percent |
| `FAN` | Fan output percent |
| `0` | Reserved |

BT and ET use the firmware BLE unit setting, `gSettings.bleUnitC`. The default is Celsius.

If only one probe is valid, the response mirrors the valid probe into the missing channel. If both are invalid, the response falls back to `32.0 F` before unit conversion.

## Manual Control

### `OT1;<percent>`

Sets heater output as a percentage.

```text
OT1;45
```

Range: `0-100`

Notes:

- Ignored when PID/AUTO mode is enabled.
- Updates web UI controls immediately.

### `OT2;<percent>`

Sets fan output as a percentage.

```text
OT2;80
```

Range: `0-100`

Notes:

- Uses the firmware fan mapping and safety limits.
- Updates web UI controls immediately.

## PID / AUTO Control

### `PID;ON`

Enables PID/AUTO mode.

```text
PID;ON
```

### `PID;OFF`

Disables PID/AUTO mode and returns to manual heater control.

```text
PID;OFF
```

### `PID;SV;<celsius>`

Sets the PID setpoint in Celsius.

```text
PID;SV;220
```

Range: `0-400`

### `PID;T;<kp>;<ki>;<kd>`

Sets runtime PID tunings.

```text
PID;T;1.20;0.020;8.00
```

Notes:

- Runtime only.
- Not persisted to settings.

### `PID;CT;<milliseconds>`

Sets PID sample time.

```text
PID;CT;1000
```

Range: `200-3000 ms`

Notes:

- Runtime only.
- Not persisted to settings.

### `PID;PM;<mode>`

Sets proportional mode.

```text
PID;PM;E
PID;PM;M
```

Modes:

| Mode | Meaning |
| --- | --- |
| `E` | Proportional on error |
| `M` | Proportional on measurement |

Notes:

- Runtime only.
- Not persisted to settings.

## Handshake / Compatibility

### `CHAN;<value>`

Triggers a HiBean compatibility handshake.

```text
CHAN;2100
```

Notification response:

```text
# Active channels set to 2100\r\n
```

The firmware sends the handshake immediately and schedules a second delayed handshake to help some BLE stacks lock in the channel state.

## Recognized No-Ops

The following commands are recognized and logged, but they do not currently change firmware settings:

```text
UNITS;<value>
FILT;<value>
```
## Persistence

Most BLE commands are runtime controls only.

Persisted elsewhere:

- General BLE enable/disable is stored in settings through the web/OLED settings flow.

Not persisted by BLE commands:

- PID tunings from `PID;T`
- PID sample time from `PID;CT`
- PID proportional mode from `PID;PM`
- Manual heater/fan output values

# RoastLink XREAD Sensor Extension API

`XREAD` is an opt-in BLE command for applications that need the complete available sensor set.

## Transport

Write ASCII `XREAD` to the existing RoastLink BLE RX characteristic. The device replies through the TX notification characteristic.

| Purpose | UUID |
| --- | --- |
| Service | `6e400001-b5a3-f393-e0a9-e50e24dcca9e` |
| RX write | `6e400002-b5a3-f393-e0a9-e50e24dcca9e` |
| TX notification | `6e400003-b5a3-f393-e0a9-e50e24dcca9e` |

## Command

```text
XREAD
```

## Response

```text
XREAD;1;U=C;BT=205.4;BTOK=1;ET=218.7;ETOK=1;TH1=190.2;TH1OK=1;TH2=165.8;TH2OK=1;AT=22.3;ATOK=1;AH=42.0;AHOK=1\r\n
```

The response is semicolon-separated key/value pairs. Field order is fixed in version `1`.

| Field | Meaning |
| --- | --- |
| `XREAD;1` | Extension name and response-format version. |
| `U` | Unit for all temperature fields: `C` or `F`. Humidity is always percent. |
| `BT` / `BTOK` | Bean thermocouple socket temperature and validity. |
| `ET` / `ETOK` | Environment thermocouple socket temperature and validity. |
| `TH1` / `TH1OK` | Thermistor channel 1 temperature and validity. |
| `TH2` / `TH2OK` | Thermistor channel 2 temperature and validity. |
| `AT` / `ATOK` | SHT31 ambient temperature and validity. |
| `AH` / `AHOK` | SHT31 relative humidity (%) and validity. |

For an unavailable, disconnected, or invalid sensor, its value is `nan` and its matching `OK` field is `0`.

```text
XREAD;1;U=F;BT=401.7;BTOK=1;ET=425.2;ETOK=1;TH1=nan;TH1OK=0;TH2=176.4;TH2OK=1;AT=nan;ATOK=0;AH=nan;AHOK=0\r\n
```

`BT` and `ET` are never substituted from the other thermocouple in this extension. A failed socket is reported as `nan` with `OK=0`.

## Thermistor Mapping

| Device family | `TH1` | `TH2` |
| --- | --- | --- |
| TWO | Optional NTC / ADS1115 channel | Unavailable |
| TWO+ / TWO+ V2 | Board NTC | Unavailable |
| TWO+ V3 | BT socket thermistor | ET socket thermistor |
| CORE | Optional NTC / ADS1115 channel | Unavailable |
| COREV2 / COREV3 | Thermistor GPIO1 | Thermistor GPIO2 |

The SHT31 fields are available whenever the optional sensor is detected, regardless of device family.

## Client Guidance

Send `XREAD` when a fresh sample is needed. Check every `OK` flag before consuming its paired value. Use `U` rather than assuming a temperature unit.

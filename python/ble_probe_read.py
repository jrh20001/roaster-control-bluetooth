#!/usr/bin/env python3
"""Poll RoastLink CORE via BLE READ once per second, display as a horizontal table."""
import asyncio
import sys
import time
from bleak import BleakScanner, BleakClient

NUS_SERVICE = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
NUS_RX = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
NUS_TX = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"

FIELDS = [
    ("_elapsed", "", "Elapsed"),
    (0, "", "BT"),
    (1, "", "ET"),
    (2, "%", "HEATER"),
    (3, "%", "FAN"),
]


def fmt(val, unit=""):
    if val is None:
        return "---"
    if isinstance(val, bool):
        return "1" if val else "0"
    if isinstance(val, int):
        return f"{val}"
    if isinstance(val, float):
        return f"{val:.1f}{unit}"
    return f"{val}{unit}"


def parse_read(text: str) -> dict:
    """Parse CSV READ response: 0,BT,ET,HEATER,FAN,0"""
    parts = text.strip().split(',')
    if len(parts) < 5:
        return {}
    out = {}
    try:
        out[0] = None if parts[1] == 'nan' else float(parts[1])
        out[1] = None if parts[2] == 'nan' else float(parts[2])
        out[2] = None if parts[3] == 'nan' else float(parts[3])
        out[3] = None if parts[4] == 'nan' else float(parts[4])
    except (ValueError, IndexError):
        return {}
    return out


async def poll(device_name_filter="RoastLink", interval=1.0):
    device = await BleakScanner.find_device_by_filter(
        lambda d, ad: device_name_filter in (ad.local_name or d.name or "")
    )
    if not device:
        print(f"No device found matching '{device_name_filter}'")
        return

    print(f"Found: {device.name} ({device.address})")

    async with BleakClient(device.address) as client:
        tx_char = client.services.get_characteristic(NUS_TX)
        rx_char = client.services.get_characteristic(NUS_RX)

        latest = {}

        def handle_notify(_, data: bytes):
            text = data.decode(errors="replace").strip()
            latest.update(parse_read(text))

        await client.start_notify(tx_char, handle_notify)

        headers = [h for _, _, h in FIELDS]
        col_w = max(len(h) for h in headers) + 1
        header = "".join(h.ljust(col_w) for h in headers)
        sep = "".join("-" * col_w for _ in headers)

        print(f"\nPolling {device.name} every {interval}s — Ctrl+C to stop\n")
        print(header)
        print(sep)

        elapsed = 0
        row = 0
        try:
            while True:
                await client.write_gatt_char(rx_char, b"READ\n", response=True)
                await asyncio.sleep(0.3)  # wait for response

                latest["_elapsed"] = elapsed
                vals = [fmt(latest.get(k), u).ljust(col_w) for k, u, _ in FIELDS]
                print("".join(vals))

                row += 1
                elapsed += int(interval)
                if row % 20 == 0:
                    print(header)
                    print(sep)

                await asyncio.sleep(interval - 0.3)
        except KeyboardInterrupt:
            print("\nStopped.")
        finally:
            await client.stop_notify(tx_char)


if __name__ == "__main__":
    filter_name = sys.argv[1] if len(sys.argv) > 1 else "RoastLink"
    interval = float(sys.argv[2]) if len(sys.argv) > 2 else 1.0
    asyncio.run(poll(filter_name, interval))
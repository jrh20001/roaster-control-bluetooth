#!/usr/bin/env python3
"""Poll RoastLink CORE via BLE XREAD once per second, display as a horizontal table."""
import asyncio
import sys
import time
from bleak import BleakScanner, BleakClient

NUS_SERVICE = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
NUS_RX = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
NUS_TX = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"

FIELDS = [
    ("_elapsed", "", "Elapsed"),
    ("ET", "", "ET"),
    ("ETOK", "", "ETok"),
    ("BT", "", "BT"),
    ("BTOK", "", "BTok"),
    ("TH1", "", "TH1"),
    ("TH1OK", "", "TH1ok"),
    ("TH2", "", "TH2"),
    ("TH2OK", "", "TH2ok"),
    ("AT", "", "AT"),
    ("ATOK", "", "ATok"),
    ("AH", "%", "AH"),
    ("AHOK", "", "AHok"),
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


def parse_xread(text: str) -> dict:
    """Parse XREAD;1;U=C;BT=nan;BTOK=0;ET=22.7;ETOK=1;TH1=105.7;TH1OK=1;TH2=23.5;TH2OK=1;AT=23.8;ATOK=1;AH=49.4;AHOK=1"""
    if not text.startswith("XREAD"):
        return {}
    parts = text.strip().split(';')
    out = {}
    for p in parts[2:]:  # skip "XREAD" and sequence number
        if '=' in p:
            k, v = p.split('=', 1)
            k = k.strip()
            v = v.strip()
            try:
                if v in ('nan', ''):
                    out[k] = None
                else:
                    f = float(v)
                    out[k] = int(f) if f == int(f) else f
            except ValueError:
                out[k] = v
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
            latest.update(parse_xread(text))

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
                await client.write_gatt_char(rx_char, b"XREAD\n", response=True)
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
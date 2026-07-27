#!/usr/bin/env python3
"""Fetch RoastLink CORE /info.json once per second, display as a horizontal table."""
import json
import sys
import time
import urllib.request

URL = "http://192.168.50.94/info.json"
FIELDS = [
    ("elapsed", "s", "Elapsed"),
    ("et", "", "ET"),
    ("etValid", "", "ETok"),
    ("bt", "", "BT"),
    ("btValid", "", "BTok"),
    ("et2", "", "ET2"),
    ("et3", "", "ET3"),
    ("therm1Temp", "", "TH1"),
    ("therm1Valid", "", "TH1ok"),
    ("therm2Temp", "", "TH2"),
    ("therm2Valid", "", "TH2ok"),
    ("sht31Temp", "", "SHT31t"),
    ("sht31Humidity", "%", "SHT31h"),
    ("battPct", "%", "Batt"),
]


def fetch():
    try:
        with urllib.request.urlopen(URL, timeout=5) as r:
            return json.loads(r.read())
    except Exception as e:
        return {"_error": str(e)}


def fmt(val, unit=""):
    if val is None:
        return "---"
    if isinstance(val, bool):
        return "1" if val else "0"
    if isinstance(val, float):
        return f"{val:.1f}{unit}"
    return f"{val}{unit}"


def main():
    interval = float(sys.argv[1]) if len(sys.argv) > 1 else 1.0
    headers = [h for _, _, h in FIELDS]
    col_w = max(len(h) for h in headers) + 1
    header = "".join(h.ljust(col_w) for h in headers)
    sep = "".join("-" * col_w for _ in headers)

    print(f"Polling {URL} every {interval}s — Ctrl+C to stop\n")
    print(header)
    print(sep)

    elapsed = 0.0
    row = 0
    try:
        while True:
            d = fetch()
            if "_error" in d:
                vals = [d["_error"].ljust(col_w * len(FIELDS))]
            else:
                vals = [fmt(d.get(k), u).ljust(col_w) for k, u, _ in FIELDS]
                vals[0] = f"{int(elapsed)}".ljust(col_w)  # local elapsed counter
            print("".join(vals))
            row += 1
            elapsed += interval
            if row % 20 == 0:
                print(header)
                print(sep)
            time.sleep(interval)
    except KeyboardInterrupt:
        print("Stopped.")


if __name__ == "__main__":
    main()
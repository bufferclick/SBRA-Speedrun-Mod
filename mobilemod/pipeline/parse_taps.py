#!/usr/bin/env python3
"""Pull the tap coordinates the overlay logs out of a logcat dump.

The Java side logs its own geometry so CI never has to guess where the "SRC"
circle or a tab button landed:

    I/SBRA-MOD: tap menu_button 654 88
    I/SBRA-MOD: tap tab Controls 300 210
    I/SBRA-MOD: panel bounds 20 120 700 1100

usage: parse_taps.py <logcat.txt> [name-substring]

prints one "<name> <x> <y>" line per hit, last value wins.
"""
import re
import sys

LINE = re.compile(r"tap\s+(menu_button)\s+(-?\d+)\s+(-?\d+)")
TAB = re.compile(r"tap\s+tab\s+(\S+)\s+(-?\d+)\s+(-?\d+)")
CTL = re.compile(r"tap\s+ctl\s+([a-z0-9-]{2,60})\s+(-?\d+)\s+(-?\d+)")


def main() -> int:
    if len(sys.argv) < 2:
        print("usage: parse_taps.py <logcat.txt> [name-substring]", file=sys.stderr)
        return 2
    want = sys.argv[2].lower() if len(sys.argv) > 2 else None
    print_order = want == "ctl"
    found = {}
    order = []
    with open(sys.argv[1], "r", errors="replace") as fh:
        for line in fh:
            m = TAB.search(line)
            if m:
                key = "tab:" + m.group(1)
                if key not in found:
                    order.append(key)
                found[key] = (m.group(2), m.group(3))
                continue
            m = CTL.search(line)
            if m:
                key = "ctl:" + m.group(1)
                if key not in found:
                    order.append(key)
                found[key] = (m.group(2), m.group(3))
                continue
            m = LINE.search(line)
            if m:
                key = m.group(1).strip()
                if key not in found:
                    order.append(key)
                found[key] = (m.group(2), m.group(3))
    keys = order
    if want == "ctl":
        # controls appear repeatedly as tabs change; keep first sighting
        keys = [k for k in order if k.startswith("ctl:")]
    for key in keys:
        if want and want != "ctl" and want not in key.lower():
            continue
        x, y = found[key]
        print(key, x, y)
    return 0 if found else 1


if __name__ == "__main__":
    raise SystemExit(main())

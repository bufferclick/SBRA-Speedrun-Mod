#!/usr/bin/env python3
"""Cross-check boolean pref defaults between the overlay logic and the menu.

Every toggle in SpeedrunMenuPanel writes a SharedPreferences key with a default,
and ModMenu reads that same key with a default. When the two disagree, a FRESH
install silently behaves like one of them — which is exactly how b8 shipped
"safe mode off by default in the poll, on in the UI", i.e. the crash fix did
nothing until the player opened the menu and tapped the switch.

usage: python3 mobilemod/tools/prefcheck.py
exit 1 on a mismatch or a key that has a toggle but no reader (or vice versa).
"""
import re
import sys

JAVA = {
    'logic': 'mobilemod/java/com/sbramod/ModMenu.java',
    'panel': 'mobilemod/java/com/sbramod/SpeedrunMenuPanel.java',
}
READ = re.compile(r'get(?:Boolean|Int|String)\("(\w+)"(?:,\s*(true|false|-?\d+|null))?\)')
WRITE = re.compile(r'put(?:Boolean|Int|String)\("(\w+)"')
TOGGLE = re.compile(r'PcStyle\.toggle\(ctx, \w+, "([^"]+)", prefs, "(\w+)", (true|false)')


def main() -> int:
    reads, writes, toggles = {}, set(), {}
    for label, path in JAVA.items():
        try:
            src = open(path).read()
        except OSError as e:
            print(f"cannot read {path}: {e}")
            return 2
        for m in READ.finditer(src):
            key, default = m.group(1), m.group(2)
            reads.setdefault(key, []).append((label, default))
        for m in WRITE.finditer(src):
            writes.add(m.group(1))
        for m in TOGGLE.finditer(src):
            toggles[m.group(2)] = (m.group(1), m.group(3))

    bad = 0
    for key, occ in sorted(reads.items()):
        defaults = {d for _, d in occ if d is not None}
        if key in toggles:
            defaults |= {toggles[key][1]}
        if len(defaults) > 1:
            bad = 1
            print(f"MISMATCH {key}: defaults {sorted(defaults)} — {occ}")
    for key in sorted(toggles):
        if key not in reads and key not in writes:
            bad = 1
            print(f"UNUSED   {key}: the menu exposes a toggle nothing reads")
    print("pref defaults consistent" if not bad else "fix the defaults above")
    return bad


if __name__ == '__main__':
    raise SystemExit(main())

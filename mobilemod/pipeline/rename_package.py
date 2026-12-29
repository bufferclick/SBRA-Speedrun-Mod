#!/usr/bin/env python3
"""Rename the app bundle ID (package name) in-place in a built APK.

The new ID must have exactly the same length as the old one, so the binary
AndroidManifest.xml string pool (and resources.arsc) entries can be patched
by straight byte replacement without changing any offsets/lengths. This also
rewrites every provider authority that contains the old package name, which
is what makes the result installable alongside the original app.

Usage: rename_package.py APP.apk OLD_PACKAGE NEW_PACKAGE  (same length)
"""
import os
import sys
import zipfile

apk = sys.argv[1]
old = sys.argv[2]
new = sys.argv[3]
assert len(old) == len(new), f"lengths differ: {old} ({len(old)}) vs {new} ({len(new)})"

old16, new16 = old.encode("utf-16-le"), new.encode("utf-16-le")
old8, new8 = old.encode("utf-8"), new.encode("utf-8")

tmp = apk + ".tmp"
with zipfile.ZipFile(apk) as zin, zipfile.ZipFile(tmp, "w") as zout:
    for info in zin.infolist():
        data = zin.read(info.filename)
        if info.filename in ("AndroidManifest.xml", "resources.arsc"):
            c16 = data.count(old16)
            c8 = data.count(old8)
            if c16 or c8:
                data = data.replace(old16, new16).replace(old8, new8)
                print(f"{info.filename}: replaced {c16} utf16 + {c8} utf8 occurrences")
        out_info = zipfile.ZipInfo(info.filename, date_time=info.date_time)
        out_info.compress_type = info.compress_type
        out_info.external_attr = info.external_attr
        zout.writestr(out_info, data)
os.replace(tmp, apk)
print(f"renamed {old} -> {new} in {apk}")

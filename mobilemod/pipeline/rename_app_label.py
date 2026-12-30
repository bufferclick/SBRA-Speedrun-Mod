#!/usr/bin/env python3
"""Rename the app label in resources.arsc (launcher name) in place.

The label resource ("SchoolBoy Runaway") lives in UTF-16 / UTF-8 string
pools. We shorten the length prefixes to the new label length and overwrite
the first characters; pool offsets stay untouched (the leftover bytes are
simply unreachable), so no shifting is required.

Usage: rename_app_label.py APP.apk [old_label] [new_label]
"""
import struct
import sys
import zipfile

apk_path = sys.argv[1]
old_label = sys.argv[2] if len(sys.argv) > 2 else "SchoolBoy Runaway"
new_label = sys.argv[3] if len(sys.argv) > 3 else "SBRA"
assert len(new_label) < len(old_label)

with zipfile.ZipFile(apk_path) as zin:
    arsc = bytearray(zin.read("resources.arsc"))
    items = [(i.filename, bytes(arsc) if i.filename == "resources.arsc" else zin.read(i.filename),
              i.compress_type, i.date_time, i.external_attr) for i in zin.infolist()]

data = bytearray(arsc)
count16 = 0
old16 = old_label.encode("utf-16-le")
new16 = new_label.encode("utf-16-le")
start = 0
while True:
    i = data.find(old16, start)
    if i < 0:
        break
    # UTF-16 pool entry: u16 length (single-u16 form for len < 0x8000) right before.
    if i >= 2 and struct.unpack_from("<H", data, i - 2)[0] == len(old_label):
        struct.pack_into("<H", data, i - 2, len(new_label))
        data[i:i + len(new16)] = new16
        # Keep the entry spec-compliant: NUL-terminate right after the new label.
        if i + len(new16) + 2 <= len(data):
            struct.pack_into("<H", data, i + len(new16), 0)
        count16 += 1
        print(f"utf16 label at {i:#x}: length {len(old_label)} -> {len(new_label)}")
    start = i + 1

count8 = 0
old8 = old_label.encode("utf-8")
new8 = new_label.encode("utf-8")
start = 0
while True:
    i = data.find(old8, start)
    if i < 0:
        break
    # UTF-8 pool entry header: [utf16len varlen][bytelen varlen]; single-byte when < 0x80.
    if i >= 2 and data[i - 1] == len(old_label.encode("utf-8")) and data[i - 2] == len(old_label):
        data[i - 1] = len(new8)
        data[i - 2] = len(new_label)
        data[i:i + len(new8)] = new8
        # Keep the entry spec-compliant: NUL-terminate right after the new label.
        if i + len(new8) < len(data):
            data[i + len(new8)] = 0
        count8 += 1
        print(f"utf8 label at {i:#x}: length {len(old_label)} -> {len(new_label)}")
    start = i + 1

print(f"replaced {count16} utf16 + {count8} utf8 label occurrences")
if count16 + count8 == 0:
    print("WARNING: no label occurrences found")

# rewrite zip preserving entries
final_arsc = bytes(data)
items = [(name, final_arsc if name == "resources.arsc" else content, ctype, dt, ext)
         for (name, content, ctype, dt, ext) in items]
tmp = apk_path + ".tmp"
with zipfile.ZipFile(tmp, "w") as zout:
    for name, content, ctype, dt, ext in items:
        info = zipfile.ZipInfo(name, date_time=dt)
        info.compress_type = ctype
        info.external_attr = ext
        zout.writestr(info, content)
import os
os.replace(tmp, apk_path)
print(f"renamed app label in {apk_path}")

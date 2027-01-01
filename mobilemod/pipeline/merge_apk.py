#!/usr/bin/env python3
"""Merge base.apk + split APKs into one unsigned APK and inject the mod.

Usage:
  merge_apk.py --base SBRAmobile/base.apk
               --split SBRAmobile/split_config.arm64_v8a.apk
               --split SBRAmobile/split_UnityDataAssetPack.apk
               --patched-dex-name classes.dex --patched-dex work/patched_classes.dex
               --extra-dex work/classes4.dex
               --native-lib work/libsbramod.so
               --out unsigned.apk

Split entries win nothing: base wins on conflicts, then the patched dex,
then our extra dex + native lib. Signature files and split manifests are dropped.
"""
import argparse
import binascii
import struct
import zipfile
import zlib

p = argparse.ArgumentParser()
p.add_argument("--base", required=True)
p.add_argument("--split", action="append", default=[])
# All four mod inputs are optional: without them the same pipeline produces a
# CONTROL apk (merged splits, renamed, re-signed, mod absent) so the emulator test
# can tell "the mod crashes the game" apart from "this repackaging cannot run".
p.add_argument("--patched-dex-name")
p.add_argument("--patched-dex")
p.add_argument("--extra-dex")
p.add_argument("--native-lib")
p.add_argument("--extra-file", action="append", default=[],
               help="SRC:DST entries to add (e.g. menu icon asset)")
p.add_argument("--out", required=True)
args = p.parse_args()

SIG_SUFFIXES = (".SF", ".RSA", ".DSA", ".EC")

def is_signature(name):
    return name.startswith("META-INF/") and name.upper().endswith(SIG_SUFFIXES + ("META-INF/MANIFEST.MF",))

# name -> (data, compress_type)
entries = {}

def scan_local_entries(apk_path):
    """Recover entries by walking local file headers (for zips missing a
    central directory, e.g. split_config.arm64_v8a.apk as extracted on-device).
    Returns list of (name, raw_data, compress_type)."""
    data = open(apk_path, "rb").read()
    out = []
    off = 0
    while off + 30 <= len(data):
        sig = data[off:off + 4]
        if sig == b"PK\x01\x02" or sig == b"PK\x05\x06":
            break
        if sig != b"PK\x03\x04":
            if data[off:].strip(b"\x00") == b"":
                print(f"  scan: trailing zero padding at {off}")
                break
            nxt = data.find(b"PK\x03\x04", off + 1)
            print(f"  scan: bad sig {sig!r} at {off}, resync to {nxt}")
            if nxt < 0:
                break
            off = nxt
            continue
        (_sig, _ver, flags, method, _mt, _md, crc, csize, _usize,
         nlen, elen) = struct.unpack_from("<IHHHHHIIIHH", data, off)
        name = data[off + 30:off + 30 + nlen].decode("utf-8", "replace")
        dstart = off + 30 + nlen + elen
        if flags & 0x08:
            search = dstart
            dend = None
            advance = None
            while search < len(data):
                cands = [(data.find(sg, search), sg) for sg in (b"PK\x07\x08", b"PK\x03\x04", b"PK\x01\x02", b"PK\x05\x06")]
                cands = [(pp, sg) for pp, sg in cands if pp >= 0]
                if not cands:
                    break
                pos, sg = min(cands)
                dend = pos
                advance = pos + 16 if sg == b"PK\x07\x08" else pos
                break
            if dend is None:
                print(f"  scan: cannot find end of entry {name}")
                break
            comp = data[dstart:dend]
            off = advance
        else:
            comp = data[dstart:dstart + csize]
            if len(comp) < csize:
                print(f"  scan: truncated entry {name} ({len(comp)}/{csize} bytes)")
            off = dstart + csize
        try:
            if method == 0:
                raw = comp
            elif method == 8:
                raw = zlib.decompress(comp, -15)
            else:
                print(f"  scan: unsupported method {method} for {name}")
                continue
        except Exception as e:
            print(f"  scan: decompress failed for {name}: {e}")
            continue
        if crc and (binascii.crc32(raw) & 0xFFFFFFFF) != crc:
            print(f"  scan: CRC mismatch for {name}")
        out.append((name, raw, method))
    return out


def add_from(apk_path, skip_manifest_and_resources):
    try:
        zf = zipfile.ZipFile(apk_path)
        items = [(i.filename, zf.read(i.filename), i.compress_type) for i in zf.infolist()]
        zf.close()
    except Exception as e:
        print(f"  zipfile failed ({e}); falling back to local-header scan")
        items = scan_local_entries(apk_path)
    for name, data_bytes, compress_type in items:
        if name.endswith("/"):
            continue
        if is_signature(name):
            continue
        if skip_manifest_and_resources and name in ("AndroidManifest.xml", "resources.arsc"):
            continue
        entries[name] = (data_bytes, compress_type)
    print(f"added {len(items)} entries from {apk_path}")

# splits first (lowest priority), base second (overwrites), then patches
for split in args.split:
    add_from(split, skip_manifest_and_resources=True)
add_from(args.base, skip_manifest_and_resources=False)

if args.patched_dex and args.patched_dex_name:
    with open(args.patched_dex, "rb") as f:
        entries[args.patched_dex_name] = (f.read(), zipfile.ZIP_DEFLATED)
    print(f"replaced {args.patched_dex_name} with the patched dex")
else:
    print("CONTROL BUILD: no patched dex, the game's own classes are untouched")

# next free classesN.dex name for our overlay dex
existing = [n for n in entries if n.startswith("classes") and n.endswith(".dex")]
nums = []
for n in existing:
    core = n[len("classes"):-len(".dex")]
    nums.append(int(core) if core.isdigit() else 1)
extra_name = f"classes{max(nums) + 1}.dex" if nums else "classes2.dex"
if args.extra_dex:
    with open(args.extra_dex, "rb") as f:
        entries[extra_name] = (f.read(), zipfile.ZIP_DEFLATED)
    print(f"overlay dex -> {extra_name}")
else:
    print("CONTROL BUILD: no overlay dex")

if args.native_lib:
    with open(args.native_lib, "rb") as f:
        entries["lib/arm64-v8a/libsbramod.so"] = (f.read(), zipfile.ZIP_STORED)
    print("injected lib/arm64-v8a/libsbramod.so")
else:
    print("CONTROL BUILD: no libsbramod.so")

for spec in args.extra_file:
    src, dst = spec.split(":", 1)
    with open(src, "rb") as f:
        entries[dst] = (f.read(), zipfile.ZIP_DEFLATED)
    print(f"extra file {dst} <- {src}")

with zipfile.ZipFile(args.out, "w") as zf:
    for name in sorted(entries):
        data, compress_type = entries[name]
        info = zipfile.ZipInfo(name, date_time=(2024, 1, 1, 0, 0, 0))
        info.compress_type = compress_type
        info.external_attr = 0o644 << 16
        zf.writestr(info, data)

total = sum(len(d) for d, _ in entries.values())
print(f"wrote {args.out}: {len(entries)} entries, {total} bytes uncompressed")

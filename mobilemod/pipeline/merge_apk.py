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
p.add_argument("--patched-dex-name", required=True)
p.add_argument("--patched-dex", required=True)
p.add_argument("--extra-dex", required=True)
p.add_argument("--native-lib", required=True)
p.add_argument("--out", required=True)
args = p.parse_args()

SIG_SUFFIXES = (".SF", ".RSA", ".DSA", ".EC")

def is_signature(name):
    return name.startswith("META-INF/") and name.upper().endswith(SIG_SUFFIXES) + ("META-INF/MANIFEST.MF",)

# name -> (data, compress_type)
entries = {}

def add_from(apk_path, skip_manifest_and_resources):
    with zipfile.ZipFile(apk_path) as zf:
        for info in zf.infolist():
            name = info.filename
            if name.endswith("/"):
                continue
            if is_signature(name):
                continue
            if skip_manifest_and_resources and name in ("AndroidManifest.xml", "resources.arsc"):
                continue
            entries[name] = (zf.read(name), info.compress_type)
    print(f"added entries from {apk_path}")

# splits first (lowest priority), base second (overwrites), then patches
for split in args.split:
    add_from(split, skip_manifest_and_resources=True)
add_from(args.base, skip_manifest_and_resources=False)

with open(args.patched_dex, "rb") as f:
    entries[args.patched_dex_name] = (f.read(), zipfile.ZIP_DEFLATED)

# next free classesN.dex name for our overlay dex
existing = [n for n in entries if n.startswith("classes") and n.endswith(".dex")]
nums = []
for n in existing:
    core = n[len("classes"):-len(".dex")]
    nums.append(int(core) if core.isdigit() else 1)
extra_name = f"classes{max(nums) + 1}.dex" if nums else "classes2.dex"
with open(args.extra_dex, "rb") as f:
    entries[extra_name] = (f.read(), zipfile.ZIP_DEFLATED)
print(f"overlay dex -> {extra_name}")

with open(args.native_lib, "rb") as f:
    entries["lib/arm64-v8a/libsbramod.so"] = (f.read(), zipfile.ZIP_STORED)

with zipfile.ZipFile(args.out, "w") as zf:
    for name in sorted(entries):
        data, compress_type = entries[name]
        info = zipfile.ZipInfo(name, date_time=(2024, 1, 1, 0, 0, 0))
        info.compress_type = compress_type
        info.external_attr = 0o644 << 16
        zf.writestr(info, data)

total = sum(len(d) for d, _ in entries.values())
print(f"wrote {args.out}: {len(entries)} entries, {total} bytes uncompressed")

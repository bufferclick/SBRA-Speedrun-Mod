#!/usr/bin/env python3
"""Patch UnityPlayerActivity.onCreate in the game's dex to call ModMenu.attach(this).

Usage:
  patch_dex.py BASE_APK BAKSMALI_JAR SMALI_JAR WORKDIR

Writes WORKDIR/patched_classes.dex and WORKDIR/patched_dex_name.txt.
"""
import os
import re
import subprocess
import sys
import zipfile

base_apk = sys.argv[1]
baksmali_jar = sys.argv[2]
smali_jar = sys.argv[3]
workdir = sys.argv[4]
os.makedirs(workdir, exist_ok=True)

target_dex_name = None
with zipfile.ZipFile(base_apk) as zf:
    for info in zf.infolist():
        if info.filename.startswith("classes") and info.filename.endswith(".dex"):
            data = zf.read(info.filename)
            if b"Lcom/unity3d/player/UnityPlayerActivity;" in data:
                target_dex_name = info.filename
                src_dex = os.path.join(workdir, "src.dex")
                with open(src_dex, "wb") as f:
                    f.write(data)
                break

if not target_dex_name:
    raise SystemExit("UnityPlayerActivity not found in any dex of base.apk")
print(f"patching {target_dex_name}")

smali_dir = os.path.join(workdir, "smali_out")
subprocess.run(
    ["java", "-jar", baksmali_jar, "disassemble", os.path.join(workdir, "src.dex"), "-o", smali_dir],
    check=True,
)

smali_file = None
for root, _dirs, files in os.walk(smali_dir):
    for fn in files:
        if fn == "UnityPlayerActivity.smali":
            smali_file = os.path.join(root, fn)
if not smali_file:
    raise SystemExit("UnityPlayerActivity.smali not found after baksmali")

with open(smali_file) as f:
    lines = f.read().splitlines()

insert_after = None
in_oncreate = False
for i, line in enumerate(lines):
    if line.startswith(".method") and "onCreate(Landroid/os/Bundle;)V" in line:
        in_oncreate = True
        continue
    if in_oncreate and line.startswith(".end method"):
        break
    if in_oncreate and "invoke-super" in line and insert_after is None:
        insert_after = i
        if "Landroid/app/Activity;->onCreate(Landroid/os/Bundle;)V" in line:
            break

if insert_after is None:
    raise SystemExit("onCreate super call not found in UnityPlayerActivity.smali")

hook = "    invoke-static {p0}, Lcom/sbramod/ModMenu;->attach(Landroid/app/Activity;)V"
lines.insert(insert_after + 1, hook)
with open(smali_file, "w") as f:
    f.write("\n".join(lines) + "\n")
print(f"inserted hook after line {insert_after + 1}: {hook.strip()}")

patched = os.path.join(workdir, "patched_classes.dex")
subprocess.run(
    ["java", "-jar", smali_jar, "assemble", smali_dir, "-o", patched],
    check=True,
)
with open(os.path.join(workdir, "patched_dex_name.txt"), "w") as f:
    f.write(target_dex_name)
print(f"wrote {patched} (replaces {target_dex_name})")

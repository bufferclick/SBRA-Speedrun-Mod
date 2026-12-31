#!/usr/bin/env python3
"""Inspect SBRAmobile APKs: entry lists, native libs, il2cpp symbols, dex locations."""
import os
import subprocess
import sys
import tempfile
import zipfile

mobile_dir = sys.argv[1] if len(sys.argv) > 1 else "SBRAmobile"
out_path = sys.argv[2] if len(sys.argv) > 2 else "inspect.txt"

lines = []

def log(s=""):
    lines.append(s)
    print(s)

for name in sorted(os.listdir(mobile_dir)):
    if not name.endswith(".apk"):
        continue
    path = os.path.join(mobile_dir, name)
    size = os.path.getsize(path)
    log(f"=== {name} ({size} bytes)")
    if size < 10000:
        log("  (tiny — probably a Git LFS pointer, was not smudged)")
        with open(path, "r", errors="replace") as f:
            log("  " + f.read().replace("\n", "\n  "))
        continue
    try:
        zf = zipfile.ZipFile(path)
    except Exception as e:
        log(f"  not a zip: {e}")
        with open(path, "rb") as f:
            head = f.read(64)
            f.seek(max(0, size - 64))
            tail = f.read(64)
        log(f"  head64 hex: {head.hex()}")
        log(f"  tail64 hex: {tail.hex()}")
        try:
            out = subprocess.run(["file", path], capture_output=True, text=True, timeout=30)
            log(f"  file: {out.stdout.strip()}")
            out2 = subprocess.run(["unzip", "-l", path], capture_output=True, text=True, timeout=60)
            log("  unzip -l stdout:\n" + "\n".join("    " + l for l in out2.stdout.splitlines()[:25]))
            log("  unzip -l stderr:\n" + "\n".join("    " + l for l in out2.stderr.splitlines()[:10]))
        except Exception as e2:
            log(f"  diag failed: {e2}")
        # lightweight local-header scan (names + sizes only)
        try:
            import struct as _st
            data = open(path, "rb").read()
            off = 0
            scanned = []
            while off + 30 <= len(data) and data[off:off + 4] == b"PK\x03\x04":
                (_s, _v, _f, _m, _mt, _md, _c, csize, usize, nlen, elen) = _st.unpack_from("<IHHHHHIIIHH", data, off)
                nm = data[off + 30:off + 30 + nlen].decode("utf-8", "replace")
                scanned.append((nm, usize, csize))
                off = off + 30 + nlen + elen + csize
            log(f"  local-header scan: {len(scanned)} entries, ends at offset {off}/{len(data)}")
            for nm, usize, csize in scanned:
                log(f"    {usize:12d} (comp {csize:12d}) {nm}")
        except Exception as e3:
            log(f"  scan failed: {e3}")
        continue
    infos = zf.infolist()
    log(f"  entries: {len(infos)}")
    for info in sorted(infos, key=lambda i: -i.file_size)[:15]:
        log(f"  {info.file_size:12d}  {info.filename}")
    # dex containing UnityPlayerActivity
    for info in infos:
        if info.filename.startswith("classes") and info.filename.endswith(".dex"):
            data = zf.read(info.filename)
            hit = b"Lcom/unity3d/player/UnityPlayerActivity;" in data
            log(f"  dex {info.filename}: UnityPlayerActivity={'YES' if hit else 'no'} size={len(data)}")
    # native libs
    libs = [i.filename for i in infos if "/lib/" in i.filename or i.filename.startswith("lib/")]
    for lib in sorted(libs):
        log(f"  lib: {lib}")
    # il2cpp symbols
    for info in infos:
        if info.filename.endswith("libil2cpp.so"):
            log(f"  checking il2cpp symbols in {info.filename} ...")
            with tempfile.NamedTemporaryFile(delete=False, suffix=".so") as tf:
                tf.write(zf.read(info.filename))
                tmp = tf.name
            try:
                out = subprocess.run(["readelf", "-Ws", tmp], capture_output=True, text=True, timeout=120)
                syms = []
                for line in out.stdout.splitlines():
                    parts = line.split()
                    if len(parts) >= 8 and parts[7].startswith("il2cpp_"):
                        syms.append(parts[7])
                uniq = sorted(set(syms))
                log(f"  exported il2cpp_* symbols: {len(uniq)}")
                for want in ("il2cpp_domain_get", "il2cpp_domain_get_assemblies",
                             "il2cpp_class_from_name", "il2cpp_runtime_invoke",
                             "il2cpp_string_new", "il2cpp_thread_attach",
                             "il2cpp_object_unbox"):
                    log(f"    {want}: {'YES' if want in uniq else 'MISSING'}")
            except Exception as e:
                log(f"  readelf failed: {e}")
            finally:
                try:
                    os.unlink(tmp)
                except OSError:
                    pass

with open(out_path, "w") as f:
    f.write("\n".join(lines) + "\n")
print(f"wrote {out_path}")

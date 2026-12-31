#!/usr/bin/env python3
"""Strip Play-split requirements from the binary AndroidManifest.xml of a merged APK.

The original base.apk is a Play bundle base with:
  - <manifest android:requiredSplitTypes="base__abi">
  - <meta-data android:name="com.android.vending.splits.required" android:value="true"/>
PackageManager refuses to install a standalone APK that declares required
split types it cannot satisfy ("App not installed" / INSTALL_FAILED_MISSING_SPLIT).
Since we merge the splits into one APK, remove the attribute and the meta-data
element by editing the AXML chunks directly (string pool untouched, all
offsets are sequential so removal is safe).

Usage: fix_manifest.py APP.apk
"""
import struct
import sys
import zipfile

apk_path = sys.argv[1]

def parse_strings(data):
    u16 = lambda o: struct.unpack_from('<H', data, o)[0]
    u32 = lambda o: struct.unpack_from('<I', data, o)[0]
    strings = []
    off = 8
    while off < len(data):
        typ = u16(off); size = u32(off + 4)
        if size == 0:
            break
        if typ == 0x0001:
            sc = u32(off + 8); soffs = [u32(off + u16(off + 2) + i * 4) for i in range(sc)]
            flags = u32(off + 16); sstart = u32(off + 20); utf8 = bool(flags & 0x100)
            base = off + sstart
            for o in soffs:
                p = base + o
                if utf8:
                    def rlen(p):
                        b = data[p]
                        return (((b & 0x7f) << 8) | data[p + 1], p + 2) if b & 0x80 else (b, p + 1)
                    _, p = rlen(p); blen, p = rlen(p)
                    s = data[p:p + blen].decode('utf-8', 'replace')
                else:
                    ln = u16(p); p += 2
                    if ln & 0x8000:
                        ln = ((ln & 0x7fff) << 16) | u16(p); p += 2
                    s = data[p:p + ln * 2].decode('utf-16-le', 'replace')
                strings.append(s)
            break
        off += size
    return strings

def fix_axml(data):
    u16 = lambda o: struct.unpack_from('<H', data, o)[0]
    u32 = lambda o: struct.unpack_from('<I', data, o)[0]
    strings = parse_strings(data)
    def S(i):
        return strings[i] if 0 <= i < len(strings) else ''

    # collect chunks
    chunks = []
    off = 8
    while off < len(data):
        size = u32(off + 4)
        if size == 0:
            break
        chunks.append([u16(off), off, size])
        off += size

    remove = set()  # chunk indexes to drop
    modified = {}   # chunk index -> new bytes

    for idx, (typ, coff, csize) in enumerate(chunks):
        if typ != 0x0102:  # start element
            continue
        name = S(u32(coff + 20))
        acount = u16(coff + 28)
        abase = coff + 16 + u16(coff + 24)
        attr_names = [S(u32(abase + i * 20 + 4)) for i in range(acount)]
        if name == 'manifest' and 'requiredSplitTypes' in attr_names:
            ai = attr_names.index('requiredSplitTypes')
            chunk = bytearray(data[coff:coff + csize])
            attr_start_rel = 16 + u16(coff + 24)
            del chunk[attr_start_rel + ai * 20: attr_start_rel + (ai + 1) * 20]
            struct.pack_into('<I', chunk, 4, csize - 20)
            struct.pack_into('<H', chunk, 28, acount - 1)
            modified[idx] = bytes(chunk)
            print(f"removed requiredSplitTypes attribute from <manifest> (chunk {idx})")
        meta_name_val = ''
        if name == 'meta-data':
            for ai2 in range(acount):
                ao2 = abase + ai2 * 20
                if S(u32(ao2 + 4)) == 'name':
                    rawidx2 = u32(ao2 + 8)
                    if rawidx2 != 0xFFFFFFFF:
                        meta_name_val = S(rawidx2)
                    else:
                        _sz2, _r2, dt2, dv2 = struct.unpack_from('<HBBI', data, ao2 + 12)
                        if dt2 == 0x03:
                            meta_name_val = S(dv2)
        if name == 'meta-data' and meta_name_val == 'com.android.vending.splits.required':
            remove.add(idx)
            # following end-element chunk with same name
            if idx + 1 < len(chunks) and chunks[idx + 1][0] == 0x0103:
                remove.add(idx + 1)
            print(f"removed com.android.vending.splits.required meta-data (chunk {idx})")

    out = bytearray(data[:8])
    for idx, (typ, coff, csize) in enumerate(chunks):
        if idx in remove:
            continue
        out += modified.get(idx, data[coff:coff + csize])
    struct.pack_into('<I', out, 4, len(out))
    return bytes(out)

with zipfile.ZipFile(apk_path) as zin:
    manifest = zin.read('AndroidManifest.xml')
    fixed = fix_axml(manifest)
    if fixed == manifest:
        print("WARNING: manifest unchanged (patterns not found?)")
    items = [(i.filename, fixed if i.filename == 'AndroidManifest.xml' else zin.read(i.filename),
              i.compress_type, i.date_time, i.external_attr) for i in zin.infolist()]

tmp = apk_path + '.tmp'
with zipfile.ZipFile(tmp, 'w') as zout:
    for name, content, ctype, dt, ext in items:
        info = zipfile.ZipInfo(name, date_time=dt)
        info.compress_type = ctype
        info.external_attr = ext
        zout.writestr(info, content)
import os
os.replace(tmp, apk_path)
print(f"fixed manifest in {apk_path}: {len(manifest)} -> {len(fixed)} bytes")

#!/usr/bin/env python3
"""Pixel stats for a rectangle of an emulator screenshot, without Pillow.

CI uses it to *prove* a toggle is painted rather than trusting a screenshot
filename: an "on" box in the mobile menu is a solid white square, so the count
of bright pixels inside its bounds is the assertion.

usage: png_probe.py <shot.png> <x0> <y0> <x1> <y1> [width_fraction]
prints: bright=<n> mid=<n> dark=<n> mean=<lum> total=<n>
width_fraction (0..1) narrows the sample to the left part of the rect — used to
measure a checkbox inside a row that also contains bright label text.

Supports the non-interlaced 8-bit PNGs that `adb exec-out screencap -p` writes.
"""
import struct
import sys
import zlib


def load_png(path):
    data = open(path, "rb").read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise SystemExit("not a PNG: " + path)
    pos = 8
    idat = bytearray()
    plte = None
    w = h = depth = ctype = inter = None
    while pos + 8 <= len(data):
        ln = struct.unpack(">I", data[pos:pos + 4])[0]
        typ = data[pos + 4:pos + 8]
        chunk = data[pos + 8:pos + 8 + ln]
        pos += 12 + ln
        if typ == b"IHDR":
            w, h, depth, ctype, _comp, _filt, inter = struct.unpack(">IIBBBBB", chunk[:13])
        elif typ == b"PLTE":
            plte = chunk
        elif typ == b"IDAT":
            idat += chunk
        elif typ == b"IEND":
            break
    if depth != 8 or (inter or 0) != 0:
        raise SystemExit("unsupported PNG (bit depth %s, interlace %s)" % (depth, inter))
    chans = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}[ctype]
    raw = zlib.decompress(bytes(idat))
    stride = w * chans
    rows = []
    prev = bytearray(stride)
    i = 0
    for _y in range(h):
        f = raw[i]
        i += 1
        line = bytearray(raw[i:i + stride])
        i += stride
        if f == 1:
            for x in range(chans, stride):
                line[x] = (line[x] + line[x - chans]) & 255
        elif f == 2:
            for x in range(stride):
                line[x] = (line[x] + prev[x]) & 255
        elif f == 3:
            for x in range(stride):
                a = line[x - chans] if x >= chans else 0
                line[x] = (line[x] + ((a + prev[x]) >> 1)) & 255
        elif f == 4:
            for x in range(stride):
                a = line[x - chans] if x >= chans else 0
                c = prev[x - chans] if x >= chans else 0
                p = a + prev[x] - c
                pa, pb, pc = abs(p - a), abs(p - prev[x]), abs(p - c)
                pr = prev[x] if (pa <= pb and pa <= pc) else (a if pb <= pc else c)
                line[x] = (line[x] + pr) & 255
        rows.append(line)
        prev = line
    return w, h, chans, ctype, plte, rows


def main() -> int:
    if len(sys.argv) not in (6, 7):
        print("usage: png_probe.py <shot.png> <x0> <y0> <x1> <y1> [width_fraction]")
        return 2
    path = sys.argv[1]
    x0, y0, x1, y1 = (max(0, int(v)) for v in sys.argv[2:6])
    if len(sys.argv) == 7:
        frac = float(sys.argv[6])
        x1 = int(round(x0 + (x1 - x0) * frac))
    w, h, chans, ctype, plte, rows = load_png(path)
    x1 = min(x1, w)
    y1 = min(y1, h)
    bright = mid = dark = total = 0
    acc = 0
    for y in range(y0, y1):
        line = rows[y]
        for x in range(x0, x1):
            if ctype in (2, 6):
                o = x * chans
                lum = (line[o] + line[o + 1] + line[o + 2]) / 3.0
            elif ctype == 3:
                o = line[x] * 3
                lum = (plte[o] + plte[o + 1] + plte[o + 2]) / 3.0
            else:
                lum = line[x * chans]
            total += 1
            acc += lum
            if lum > 200:
                bright += 1
            elif lum > 80:
                mid += 1
            else:
                dark += 1
    mean = (acc / total) if total else 0.0
    print("bright=%d mid=%d dark=%d mean=%.1f total=%d" % (bright, mid, dark, mean, total))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

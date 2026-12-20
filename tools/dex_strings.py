#!/usr/bin/env python3
"""Print every string constant from the .dex files inside an APK (one per record, NUL-separated
with --nul). Used in recovery to pull exact SQL, UI labels and keys from the 0.1.0 build.

Usage: python tools/dex_strings.py <app.apk> [--grep TEXT] [--nul]
"""
import struct
import sys
import zipfile


def uleb(b, i):
    r = s = 0
    while True:
        x = b[i]
        i += 1
        r |= (x & 0x7F) << s
        s += 7
        if x < 0x80:
            return r, i


def strings(apk):
    out = set()
    with zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if not (name.startswith("classes") and name.endswith(".dex")):
                continue
            b = z.read(name)
            n, off = struct.unpack_from("<II", b, 0x38)
            for k in range(n):
                so = struct.unpack_from("<I", b, off + 4 * k)[0]
                _, i = uleb(b, so)
                e = b.index(b"\0", i)
                out.add(b[i:e].decode("utf-8", "replace"))
    return sorted(out)


if __name__ == "__main__":
    a = sys.argv[1:]
    if not a:
        sys.exit(__doc__)
    needle = a[a.index("--grep") + 1] if "--grep" in a else None
    sep = "\0" if "--nul" in a else "\n"
    for s in strings(a[0]):
        if needle is None or needle in s:
            sys.stdout.write(s + sep)

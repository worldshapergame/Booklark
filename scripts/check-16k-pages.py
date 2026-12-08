#!/usr/bin/env python3
"""Checks that an APK's or app bundle's native libraries work on phones with 16 KB memory pages.

Google Play asks this of every app with native code that targets Android 15 and later. For each .so:
  - every loadable segment (PT_LOAD) of the ELF file is aligned to 16 KB at least;
  - in an APK, a library stored uncompressed (as Android loads it straight from the APK) starts on a 16 KB boundary of
    the file (zipalign -P 16). In a bundle (.aab) Play makes the APKs, so only the segments are checked.

Usage: check-16k-pages.py FILE.apk|FILE.aab ...    Exits 1 if anything fails, or if a file has no native library.
"""
import struct
import sys
import zipfile

PAGE = 16384
PT_LOAD = 1


def segments(head: bytes):
    """The alignment of each loadable segment of the ELF file starting with [head], or an error."""
    if head[:4] != b"\x7fELF":
        raise ValueError("not an ELF file")
    wide = {1: False, 2: True}.get(head[4])
    end = {1: "<", 2: ">"}.get(head[5])
    if wide is None or end is None:
        raise ValueError("unknown ELF class or byte order")
    if wide:
        phoff, = struct.unpack_from(end + "Q", head, 0x20)
        phentsize, phnum = struct.unpack_from(end + "HH", head, 0x36)
    else:
        phoff, = struct.unpack_from(end + "I", head, 0x1C)
        phentsize, phnum = struct.unpack_from(end + "HH", head, 0x2A)
    if phoff + phentsize * phnum > len(head):
        raise ValueError("program headers past the part read")
    aligns = []
    for i in range(phnum):
        at = phoff + i * phentsize
        kind, = struct.unpack_from(end + "I", head, at)
        if kind != PT_LOAD:
            continue
        align, = struct.unpack_from(end + "Q", head, at + 48) if wide else struct.unpack_from(end + "I", head, at + 28)
        aligns.append(align)
    if not aligns:
        raise ValueError("no loadable segments")
    return aligns


def data_offset(path: str, info: zipfile.ZipInfo) -> int:
    """Where an entry's bytes start in the zip file: after its local header, whose extra field can differ from the
    central directory's (zipalign pads it)."""
    with open(path, "rb") as f:
        f.seek(info.header_offset)
        local = f.read(30)
    if local[:4] != b"PK\x03\x04":
        raise ValueError("no local header where the central directory says")
    name_len, extra_len = struct.unpack_from("<HH", local, 26)
    return info.header_offset + 30 + name_len + extra_len


def check(path: str) -> list:
    problems = []
    with zipfile.ZipFile(path) as z:
        bundle = "BundleConfig.pb" in z.namelist()
        libs = [i for i in z.infolist() if i.filename.endswith(".so") and "/lib/" in "/" + i.filename]
        if not libs:
            return [f"{path}: no native libraries found"]
        for info in libs:
            with z.open(info) as f:
                head = f.read(65536)
            try:
                small = [a for a in segments(head) if a < PAGE or a % PAGE]
            except (ValueError, struct.error) as e:
                problems.append(f"{info.filename}: {e}")
                continue
            if small:
                problems.append(f"{info.filename}: segments aligned to {', '.join(str(a) for a in small)} bytes, not 16 KB")
            if not bundle and info.compress_type == zipfile.ZIP_STORED:
                offset = data_offset(path, info)
                if offset % PAGE:
                    problems.append(f"{info.filename}: stored at byte {offset} of the APK, not on a 16 KB boundary")
        print(f"{path}: {len(libs)} native libraries checked{' (a bundle: segments only)' if bundle else ''}")
    return problems


def main(paths) -> int:
    if not paths:
        print(__doc__.strip())
        return 2
    problems = [p for path in paths for p in check(path)]
    for p in problems:
        print("  " + p)
    print("16 KB pages: " + ("FAILED" if problems else "all fine"))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

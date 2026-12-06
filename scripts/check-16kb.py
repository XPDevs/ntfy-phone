#!/usr/bin/env python3
"""Check 16 KB page-size compatibility of the native libraries in an APK or AAB.

Google Play requires native libraries to be 16 KB aligned for apps that run on
16 KB page-size devices (Android 15+). Two things matter:

  1. every PT_LOAD segment in the ELF files must be aligned to at least 16384 bytes;
  2. in an APK, uncompressed .so entries must also start 16 KB-aligned in the zip.

Usage: python3 scripts/check-16kb.py path/to/app-release.aab [more...]
Exit status 0 when every bundled library passes, 1 otherwise.
"""

import struct
import sys
import tempfile
import zipfile
from pathlib import Path

PAGE = 16384
PT_LOAD = 1


def elf_load_alignments(data):
    if len(data) < 64 or data[:4] != b"\x7fELF":
        return None
    elf_class = data[4]
    if elf_class not in (1, 2):
        return None
    if elf_class == 2:
        if len(data) < 64:
            return None
        e_phoff = struct.unpack_from("<Q", data, 32)[0]
        e_phentsize = struct.unpack_from("<H", data, 54)[0]
        e_phnum = struct.unpack_from("<H", data, 56)[0]
        align_offset = 48
    else:
        if len(data) < 52:
            return None
        e_phoff = struct.unpack_from("<I", data, 28)[0]
        e_phentsize = struct.unpack_from("<H", data, 42)[0]
        e_phnum = struct.unpack_from("<H", data, 44)[0]
        align_offset = 28
    aligns = []
    for index in range(e_phnum):
        base = e_phoff + index * e_phentsize
        if base + e_phentsize > len(data):
            break
        p_type = struct.unpack_from("<I", data, base)[0]
        if p_type != PT_LOAD:
            continue
        if elf_class == 2:
            p_align = struct.unpack_from("<Q", data, base + align_offset)[0]
        else:
            p_align = struct.unpack_from("<I", data, base + align_offset)[0]
        aligns.append(p_align)
    return aligns


def zip_data_offset(data, info):
    """Offset of the file's bytes, read from the local header (central extra may differ)."""
    header = info.header_offset
    if data[header:header + 4] != b"PK\x03\x04":
        return None
    name_len, extra_len = struct.unpack_from("<HH", data, header + 26)
    return header + 30 + name_len + extra_len


def check_archive(path):
    problems = []
    checked = 0
    archive_bytes = path.read_bytes()
    with zipfile.ZipFile(path) as archive:
        for info in archive.infolist():
            name = info.filename
            if not name.endswith(".so") or not (
                name.startswith("lib/") or "/lib/" in name
            ):
                continue
            checked += 1
            data = archive.read(info)
            aligns = elf_load_alignments(data)
            if aligns is None:
                problems.append(f"{name}: not a readable ELF shared object")
                continue
            bad = [a for a in aligns if a < PAGE]
            if not aligns:
                problems.append(f"{name}: no PT_LOAD segments found")
            elif bad:
                problems.append(
                    f"{name}: PT_LOAD alignment {min(bad)} < {PAGE}"
                )
            # APK entries should also be page aligned in the zip. AAB payloads are
            # re-packed by the store, so only APKs are checked here.
            if path.suffix == ".apk" and info.compress_type == zipfile.ZIP_STORED:
                offset = zip_data_offset(archive_bytes, info)
                if offset is None:
                    problems.append(f"{name}: unreadable local zip header")
                elif offset % PAGE != 0:
                    problems.append(
                        f"{name}: zip entry not {PAGE}-byte aligned "
                        f"(data at {offset})"
                    )
    return checked, problems


def main(argv):
    if len(argv) < 2:
        print(__doc__.strip())
        return 2
    failed = False
    for raw in argv[1:]:
        path = Path(raw)
        if not path.is_file():
            print(f"{path}: not found")
            failed = True
            continue
        try:
            checked, problems = check_archive(path)
        except zipfile.BadZipFile:
            print(f"{path}: not a zip archive")
            failed = True
            continue
        if checked == 0:
            print(f"{path}: no bundled native libraries (nothing to check)")
        elif problems:
            failed = True
            print(f"{path}: {checked} native libraries, {len(problems)} problem(s)")
            for problem in problems:
                print(f"  - {problem}")
        else:
            print(f"{path}: {checked} native libraries, all 16 KB compatible")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))

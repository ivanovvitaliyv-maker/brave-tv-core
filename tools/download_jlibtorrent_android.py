#!/usr/bin/env python3
# Copyright (c) 2026 brave-tv contributors.
# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this file,
# You can obtain one at https://mozilla.org/MPL/2.0/.

"""Fetch and checksum-verify the pinned FrostWire jlibtorrent Android AAR."""

import hashlib
import os
from pathlib import Path
import subprocess
import sys
import urllib.request

VERSION = "2.1.3.5"
URL = (
    "https://github.com/frostwire/frostwire-jlibtorrent/releases/download/"
    "release/2.1.3.5/jlibtorrent-android-2.1.3.5.aar"
)
SHA256 = "4fc507ce42a3271998f18d3988bcfeb600a0d24d6b3febeca1f5c8aafcb58a21"

ROOT = Path(__file__).resolve().parents[1]
AAR = ROOT / "third_party/android_deps/libs/com_frostwire_jlibtorrent_android" / (
    f"jlibtorrent-android-{VERSION}.aar"
)
INFO = AAR.parent / "frostwire_jlibtorrent_android.info"
# brave-core is checked out as src/brave inside the full Chromium workspace.
AAR_TOOL = ROOT.parent / "build/android/gyp/aar.py"


def digest(path):
    value = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            value.update(chunk)
    return value.hexdigest()


def download():
    AAR.parent.mkdir(parents=True, exist_ok=True)
    temporary = AAR.with_suffix(AAR.suffix + ".download")
    request = urllib.request.Request(URL, headers={"User-Agent": "Brave-TV-dependency-bootstrap"})
    try:
        with urllib.request.urlopen(request, timeout=180) as response, temporary.open("wb") as out:
            while True:
                chunk = response.read(1024 * 1024)
                if not chunk:
                    break
                out.write(chunk)
        actual = digest(temporary)
        if actual != SHA256:
            raise RuntimeError(f"jlibtorrent SHA-256 mismatch: expected {SHA256}, got {actual}")
        os.replace(temporary, AAR)
    finally:
        if temporary.exists():
            temporary.unlink()


def main():
    if not AAR.is_file() or digest(AAR) != SHA256:
        print(f"Downloading pinned jlibtorrent Android AAR {VERSION}...")
        download()
    if not AAR_TOOL.is_file():
        raise RuntimeError(f"Chromium AAR metadata tool not found: {AAR_TOOL}")
    INFO.parent.mkdir(parents=True, exist_ok=True)
    subprocess.check_call(
        [sys.executable, str(AAR_TOOL), "list", "--output", str(INFO), str(AAR)],
        cwd=str(ROOT),
    )
    print(f"Verified jlibtorrent AAR and generated {INFO}")


if __name__ == "__main__":
    main()

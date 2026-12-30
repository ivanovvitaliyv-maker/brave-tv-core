#!/usr/bin/env python3
# Copyright (c) 2026 brave-tv contributors.
# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this file,
# You can obtain one at https://mozilla.org/MPL/2.0/.

"""Fetches the pinned jlibtorrent Android AAR and generates Chromium's GN metadata."""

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
AAR = (
    ROOT
    / "third_party/android_deps/libs/com_frostwire_jlibtorrent_android"
    / f"jlibtorrent-android-{VERSION}.aar"
)
INFO = (
    ROOT
    / "third_party/android_deps/libs/com_frostwire_jlibtorrent_android"
    / "frostwire_jlibtorrent_android.info"
)
AAR_TOOL = ROOT.parent / "build/android/gyp/aar.py"


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download():
    AAR.parent.mkdir(parents=True, exist_ok=True)
    temporary = AAR.with_suffix(AAR.suffix + ".download")
    request = urllib.request.Request(
        URL, headers={"User-Agent": "Brave-TV-pinned-dependency-bootstrap"}
    )
    try:
        with urllib.request.urlopen(request, timeout=180) as response:
            with temporary.open("wb") as destination:
                while True:
                    chunk = response.read(1024 * 1024)
                    if not chunk:
                        break
                    destination.write(chunk)
        actual = sha256(temporary)
        if actual != SHA256:
            raise RuntimeError(
                f"jlibtorrent AAR SHA-256 mismatch: expected {SHA256}, got {actual}"
            )
        os.replace(temporary, AAR)
    finally:
        if temporary.exists():
            temporary.unlink()


def main():
    if not AAR.exists() or sha256(AAR) != SHA256:
        print(f"Downloading pinned jlibtorrent Android AAR {VERSION}...")
        download()

    if not AAR_TOOL.is_file():
        raise RuntimeError(
            "Chromium checkout is incomplete: expected " + str(AAR_TOOL)
        )

    INFO.parent.mkdir(parents=True, exist_ok=True)
    subprocess.check_call(
        [
            sys.executable,
            str(AAR_TOOL),
            "list",
            "--output",
            str(INFO),
            str(AAR),
        ],
        cwd=str(ROOT),
    )
    print("Verified jlibtorrent AAR and generated " + str(INFO))


if __name__ == "__main__":
    main()

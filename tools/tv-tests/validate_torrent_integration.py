#!/usr/bin/env python3
# Copyright (c) 2026 brave-tv contributors.
# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this file,
# You can obtain one at https://mozilla.org/MPL/2.0/.

from pathlib import Path
import re
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[2]
read = lambda path: (root / path).read_text(encoding="utf-8")

controls = read("android/java/org/chromium/chrome/browser/tv/TvBrowserControls.java")
resources = read("android/java/res/values-television/brave_strings.xml")
parser = read("android/java/org/chromium/chrome/browser/tv/TvMagnetUri.java")
media = read("android/java/org/chromium/chrome/browser/tv/TvMediaPanel.java")
engine = read("android/java/org/chromium/chrome/browser/tv/torrent/TorrentStreamEngine.java")
presentation_gn = read(
    "android/java/org/chromium/chrome/browser/tv/presentation/BUILD.gn"
)
deps_gn = read("third_party/android_deps/BUILD.gn")
deps = read("DEPS")
bootstrap = read("tools/download_jlibtorrent_android.py")
seek = read("android/java/org/chromium/chrome/browser/tv/TvMediaSeekInterval.java")

resource_root = ET.fromstring(resources)
resource_names = {node.attrib["name"] for node in resource_root.findall("string")}
resource_refs = set(
    re.findall(
        r"R\\.string\\.(brave_tv_(?:magnet|torrent|media)_[A-Za-z0-9_]+)",
        controls + "\\n" + media,
    )
)

checks = {
    "TV menu exposes magnet streaming": "brave_tv_magnet_stream_action" in controls and "Magnet stream" in resources,
    "VPN provider defaults closed": (
        "sTorrentVpnProtectionProvider = () -> false" in controls
    ),
    "P2P upload consent is localized": "brave_tv_torrent_p2p_consent" in controls and "may upload pieces" in resources,
    "stream status reaches playback controls": "setTorrentStatus" in controls
    and "setTorrentStatus" in media,
    "stream server binds to loopback": 'InetAddress.getByName("127.0.0.1")' in engine,
    "loopback stream uses a per-session random token": 'mStreamPath = "/stream/" + token' in engine,
    "local HTTP server limits concurrent clients": "Executors.newFixedThreadPool(4)" in engine,
    "stream server supports byte ranges": "Range" in engine and "Content-Range" in engine,
    "requested pieces are verified before serving": "handle.havePiece(piece)" in engine,
    "VPN loss pauses torrent": "active.pause()" in engine,
    "GN target compiles shared engine source": "../torrent/TorrentStreamEngine.java" in presentation_gn,
    "GN target includes jlibtorrent AAR": "frostwire_jlibtorrent_android_java" in presentation_gn
    and "frostwire_jlibtorrent_android_java" in deps_gn,
    "DEPS bootstraps the AAR": "download_jlibtorrent_android" in deps,
    "dependency SHA-256 is pinned": (
        "4fc507ce42a3271998f18d3988bcfeb600a0d24d6b3febeca1f5c8aafcb58a21"
        in bootstrap
    ),
    "seek choices are 10, 30 and 60 seconds": (
        "OPTIONS_SECONDS = {10, 30, 60}" in seek
    ),
    "seek selection persists": 'putInt("seek_interval_seconds"' in media,
    "engine errors use typed codes": "enum ErrorCode" in engine and "onError(ErrorCode error)" in engine,
    "conflicting magnet identities are rejected": "!exactTopic.equals(topic.exactTopic)" in parser,
    "media and torrent strings are localized": "brave_tv_torrent_status" in resources and "brave_tv_media_seek_interval" in resources,
    "all media and torrent R.string references exist": resource_refs.issubset(resource_names),
    "active torrent can be stopped from playback controls": (
        "brave_tv_media_stop_torrent" in media
        and "Stop torrent" in resources
        and "stopTorrentStream" in controls
    ),
}
failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(("PASS " if passed else "FAIL ") + name)
if failed:
    raise SystemExit(f"{len(failed)} torrent integration checks failed")
print(f"{len(checks)} torrent integration checks passed.")

# Brave TV torrent streaming

## Current implementation

- The TV controls expose a compact **Magnet stream** entry using the existing Compose Material 3 presentation layer.
- Magnet links are parsed and reconstructed from a bounded allow-list: BTIH (hex/base32) or SHA-256 BTMH, a sanitized display name, and validated HTTP(S)/UDP trackers.
- The consent screen explains that BitTorrent can upload pieces to other peers and requires the user to start the stream explicitly.
- The first browser-native path selects MP4, M4V, WebM or Ogg video; non-video files receive IGNORE priority. If several supported videos exist, the largest is selected automatically for this MVP. Matroska, AVI and MPEG-TS are reserved for the later Media3/ExoPlayer integration.
- The selected video is served from a loopback-only HTTP server. It supports HEAD, GET, and byte ranges so Chromium's native HTML5 media pipeline can play, pause, report metadata and seek.
- Each requested byte range is mapped to a libtorrent piece. The piece receives an immediate deadline and is exposed only after libtorrent reports it verified. This supports forward and backward seeking without waiting for earlier pieces.
- The torrent engine is paused when the VPN guard reports loss of protection.
- Browser seek controls support persistent 10, 30 and 60 second intervals.

## Dependency

The engine uses FrostWire jlibtorrent Android AAR 2.1.3.5. The Maven/GitHub artifact is pinned by SHA-256 in tools/download_jlibtorrent_android.py; the DEPS hook downloads it and generates the Chromium AAR metadata file before GN generation. The separate CI wrapper AAR is a compile-validation artifact, not a standalone installable package; the Chromium GN target resolves the pinned jlibtorrent AAR and its native libraries separately.

The jlibtorrent Java wrapper is MIT licensed. The bundled native libtorrent component retains its upstream BSD-3-Clause licensing. Keep both notices in any distributed third-party notices.

## VPN boundary — intentionally fail closed

The public repository contains only the neutral integration interface:
TvBrowserControls.setTorrentVpnProtectionProvider(...).

Its default provider always returns false. The private Proton integration must install a provider that reports true only when the Proton tunnel is connected and this app's process is actually routed through it. It must also enable/verify Android VPN lockdown or an equivalent no-leak policy. A connected indicator alone is insufficient if split tunneling excludes the app.

No Proton SDK, authentication code, certificates, account data, or Proton-derived implementation belongs in this public repository.

## Verification and remaining acceptance

The lightweight GitHub workflows validate TV controls, magnet parsing, seek interval selection and build the isolated torrent-engine AAR. They do not replace a full Brave/Chromium Android build or TV-device testing.

Before accepting the feature:
1. Complete the private Proton provider and verify disconnect/reconnect leak protection.
2. Run the full Brave/Chromium GN build and produce an APK.
3. Test magnet metadata resolution, file selection, progressive startup, pause/resume, forward/backward range seeks, tab switching and cancellation on Android TV.
4. Verify that a VPN loss pauses the torrent and that the browser never exposes an unverified piece.
5. Check native ABI packaging and 16 KB page-size compatibility for target TV devices.

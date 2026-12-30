# Media3-native torrent engine integration

## Accepted playback architecture

Media3 ExoPlayer is the only dedicated video player. Torrent bytes enter through:

`jlibtorrent -> TvTorrentStreamSource -> TvTorrentDataSource -> ProgressiveMediaSource -> ExoPlayer`

The torrent backend does not create a second player, a loopback HTTP server, or a Chromium HTML5 playback path.

## Implemented in this branch

- Pinned FrostWire jlibtorrent Android 2.1.3.5 with a SHA-256-verified AAR bootstrap and Chromium GN dependency target.
- `JlibtorrentTorrentEngine` owns the native session and private app storage. It requests metadata with a bounded timeout and returns only supported video entries.
- `TvTorrentFlow` asks for explicit P2P upload consent and presents a file chooser. It does not silently select the largest or first video.
- `JlibtorrentTorrentEngine` implements `TvTorrentStreamSource.VerifiedReader`: byte offsets map to libtorrent pieces; the requested piece receives an immediate deadline; bytes are read only after `havePiece` confirms verification.
- Reads are positional and concurrent-safe through `FileChannel`; waits are bounded and are woken by cancellation, pause, piece completion, or VPN loss.
- Pause/resume is exposed through `TvTorrentStreamSource` and follows Media3 playback/lifecycle state. Resume is refused unless the supplied process-level VPN guard is healthy.
- `TvVideoPlayerDialog.showTorrent` feeds the source into the existing Media3 `ProgressiveMediaSource` / `TvTorrentDataSource.Factory` route.

## VPN boundary and private integration

The public engine requires a `NetworkGuard` and fails closed if it is absent, throws, reports disconnected, or stops protecting the app process. It pauses the native session on loss and blocks reads. Reconnection does not silently resume; the user must explicitly retry.

This is the public enforcement boundary, **not the Proton integration**. The private product workspace must supply a guard backed by authoritative tunnel state and Android process-routing/lockdown verification. A UI connected flag alone is insufficient; split tunneling must not exclude Brave TV, and disconnect/revocation/another VPN taking over must block all torrent traffic.

The prior Proton audit is still a release gate: `vpn-core-internal` was identified as the current Proton app's API family, but its third-party support contract and GPL-3.0 distribution implications were not cleared. Do not add Proton SDK/authentication code to this public repository or ship that dependency until Proton support and full APK licensing review are complete.

## Verification still required

The GitHub workflow compiles the isolated Android torrent library against the pinned jlibtorrent artifact and runs host-JVM source-contract tests. It is not a full Brave/Chromium build and does not establish real peer connectivity or Android TV playback.

Before merge/release:
1. Run the full Brave Android GN/Ninja compile and produce an APK.
2. Run real torrent metadata, explicit file selection, progressive startup, forward/backward seek, pause/resume, cancel and storage-exhaustion tests on Android TV.
3. Verify VPN disconnect, permission revocation, tunnel takeover, split-tunnel exclusion and process-routing failure all stop torrent traffic.
4. Inspect native ABIs and 16 KB page-size compatibility for target devices.
5. Complete Proton's supported-API and GPL/MPL distribution review before wiring its private provider.

Do not merge until the latest CI, full Android build and device gates pass.

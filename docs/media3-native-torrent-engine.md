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

## Official Proton VPN app integration

The Proton integration uses the separately installed official Android app; Brave TV does not embed Proton's VPN engine, SDK, credentials, or internal APIs.

- `ProtonVpnAppIntegration` launches the official package `ch.protonvpn.android` and provides a process-route guard to the torrent engine.
- Main-frame magnet links clicked by the user in a non-incognito TV tab are parsed and routed into the in-app torrent flow; they are not handed to another torrent player. The flow asks the user to connect in Proton, then requires an explicit confirmation that Proton displays Connected.
- Before any torrent session starts, the guard checks that the official Proton package is installed and that Brave TV's active default network has Android's `TRANSPORT_VPN` and Internet capability.
- The torrent engine continues checking the guard during metadata resolution, piece reads, and its periodic monitor. The guard pins to the exact VPN network observed at user confirmation; a disconnect, reconnect, or tunnel takeover changes that network identity and requires the user to confirm Proton again. Loss of the confirmed route blocks reads and pauses the session.
- Proton must not exclude Brave TV in split-tunneling settings.

### Android platform limitation (important)

The public Android SDK does not let an ordinary app reliably read the active VPN service's owner package or the system's Always-on/lockdown configuration. The route check therefore proves that Brave TV's default route is a VPN, **not cryptographic proof that Proton owns that tunnel**. The Proton identity and lockdown settings are user-confirmed setup requirements, not machine-verified facts. For the strongest protection, select Proton as Android's Always-on VPN and enable **Block connections without VPN** in system VPN settings. Android documents these as OS-managed settings; Proton's own support instructions require enabling them manually.

If those settings cannot be configured on the target Android TV device, this integration cannot guarantee device-wide no-leak behavior. The app still blocks torrent transfers whenever its default route is not a VPN, but ordinary browser traffic would need Android lockdown for equivalent protection.

No Proton SDK or Proton-derived implementation code is included. This avoids an unsupported private SDK dependency and avoids importing Proton's GPL-3.0 code into the Brave/MPL source tree.

## Verification still required

The GitHub workflow compiles the isolated Android torrent library against the pinned jlibtorrent artifact and runs host-JVM source-contract tests. It is not a full Brave/Chromium build and does not establish real peer connectivity or Android TV playback.

Before merge/release:
1. Run the full Brave Android GN/Ninja compile and produce an APK.
2. Run real torrent metadata, explicit file selection, progressive startup, forward/backward seek, pause/resume, cancel and storage-exhaustion tests on Android TV.
3. Verify VPN disconnect, permission revocation, tunnel takeover, split-tunnel exclusion and process-routing failure all stop torrent traffic.
4. Inspect native ABIs and 16 KB page-size compatibility for target devices.
5. Complete Proton's supported-API and GPL/MPL distribution review before wiring its private provider.

Do not merge until the latest CI, full Android build and device gates pass.

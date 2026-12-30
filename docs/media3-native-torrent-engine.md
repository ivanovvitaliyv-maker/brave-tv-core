# Media3-native torrent engine integration

## Accepted playback architecture

The only dedicated video player is Media3 ExoPlayer. Torrent bytes enter through:

`Torrent backend -> TvTorrentStreamSource -> TvTorrentDataSource -> ProgressiveMediaSource -> ExoPlayer`

The torrent backend must not create another player, an HTTP server, or a Chromium HTML5 playback path.

## This milestone's boundary

`TvTorrentStreamSource` is the dependency-free adapter between a torrent backend's verified random-access reader and the existing `TvStreamServer.StreamSource` contract. The production backend implements `VerifiedReader`; its `readAt` must block until requested bytes are verified, support concurrent positional reads, and make `close` cancel outstanding waits.

This commit is only the adapter and executable host contract. It does not claim that jlibtorrent is packaged, instantiated, or connected. The previous PR #16 engine is not imported: it silently selected the largest video and exposed data through a second loopback server, both contrary to the accepted architecture.

## Required next backend work

1. Pin and package the reviewed jlibtorrent Android runtime for supported ABIs, with reproducible checksum verification and 16 KB page-size validation.
2. Implement a session owner that parses the already-validated magnet identity, enforces explicit P2P consent, resolves metadata with timeout, and returns a user-selectable file list. No automatic largest-file selection.
3. Implement `VerifiedReader` with file-private storage, piece verification checks, seek-priority scheduling, bounded waits, pause/resume/cancel, and cleanup.
4. Enforce VPN protection fail-closed in the private product integration. Do not commit Proton-derived code, SDKs, authentication, or private implementation to this public repository.
5. Connect the returned `TvTorrentStreamSource` to `TvVideoPlayerDialog.showTorrent`, which already uses Media3 `ProgressiveMediaSource` and `TvTorrentDataSource.Factory`.
6. Add lifecycle, metadata, multi-file selection, unavailable-piece seeking, VPN loss, storage exhaustion, and concurrent cancellation tests.

## Build gates

The host contract workflow is not a Chromium build. Release readiness still requires a full Brave Android GN/Ninja compile, APK packaging, ABI and 16 KB page-size inspection, and real Android TV playback/remote-control acceptance.

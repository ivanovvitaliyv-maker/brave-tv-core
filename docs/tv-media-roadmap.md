# Brave TV media and magnet-streaming roadmap

## Current integrated media behavior

- Web video remains in Chromium's rendering and media pipeline. This preserves normal HTML5 playback, site compatibility, and the browser's existing fullscreen behavior.
- `TvMediaPanel` obtains the active tab's Chromium `MediaSession`, observes its lifecycle and supported actions, and exposes play/pause plus backward/forward seeking when the page advertises those actions.
- `TvDownloadsPanel` presents normal browser downloads through Chromium's `OfflineContentProvider`. It is not a BitTorrent client and does not provide progressive torrent playback.

## Magnet intake foundation

The TV source tree now contains `TvMagnetUri`, a small input-boundary parser. It validates a single distinct BitTorrent v1 BTIH identity, accepts hexadecimal and Base32 hashes, normalizes the hash to lowercase hexadecimal, and bounds the URI and display name.

The parser deliberately performs no network activity. It does not contact trackers or peers, fetch metadata, select files, download pieces, store content, or play media. Its host-JVM contract tests run in the lightweight TV validation workflow.

This foundation is not a user-facing torrent feature and must not be described as streaming support. At this stage it is not yet connected to the TV address editor, the torrent engine, or the complete Android GN application target; the lightweight workflow compiles and tests the parser independently.

## Target architecture

1. **Build integration and intake:** add the parser to the real Android GN Java target, then recognize and validate magnet URIs in the TV address editor and remote-input paths before ordinary web search/navigation.
2. **Torrent engine:** isolate the chosen engine behind a narrow lifecycle-aware interface. Before selecting a dependency, review its current maintenance, Android ABI coverage, native packaging, license, security history, and Android TV compatibility.
3. **Metadata and file selection:** show the torrent name, available files, sizes, and explicit user selection. Do not silently download every file.
4. **Progressive playback:** use a seekable data source backed by torrent piece availability. Prioritize pieces needed for the current playback window and nearby seek targets; do not mistake sequential downloading for streaming.
5. **Player:** use AndroidX Media3/ExoPlayer for the dedicated TV playback surface, subtitles, seek behavior, audio tracks, and remote transport controls. Keep ordinary web video in Chromium.
6. **Storage and lifecycle:** use app-private storage by default, explicit cleanup controls, foreground-service requirements where applicable, bounded buffering, pause/resume, and recovery after process recreation.
7. **Network privacy:** the torrent engine must use the intended VPN-protected network path. Verify routing and block-on-disconnect behavior; never infer protection merely because the browser VPN indicator says connected.

## Acceptance gates

- URI parser tests cover valid/invalid hashes, Base32 conversion, duplicate/conflicting identities, malformed escapes, control characters, and input bounds.
- Engine tests cover cancellation, metadata timeout, tracker/peer errors, file selection, storage limits, pause/resume, and cleanup.
- Playback tests cover startup buffering, sequential playback, seeking to unavailable pieces, repeated seeks, subtitles, audio-track changes, and graceful failure.
- TV tests cover D-pad focus, remote play/pause/seek, back navigation, status announcements, and recovery after network/VPN changes.
- The parser must be included in the full Android application target before it is treated as integrated production code.
- No APK or end-to-end torrent playback claim is made until a complete Android build and device test have passed.

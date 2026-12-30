# Brave TV video player experience

## Product direction

The dedicated movie player should feel cinematic and quiet, taking inspiration from Stremio's
poster-led loading experience without copying its branding or layout. Keep the existing browser
chrome and browser MediaSession panel separate from the dedicated torrent/movie player.

## Movie selection and artwork

When a movie file is selected from a torrent or local source:

1. Resolve artwork from the selected movie's own content directory, not arbitrary parent folders.
2. Prefer an image whose filename matches the video basename, then a basename `-poster` /
   `_poster` / `.poster` sidecar, then conventional `poster`, `folder`, `cover`, or
   `movie` artwork.
3. Do not select unrelated screenshots, subtitles, or images belonging to another movie.
4. Inspect candidate dimensions before decoding. Preserve the resolver's filename priority, then
   sample the selected candidate for the current display resolution. Never stretch artwork; use
   a centred crop or fit treatment as appropriate.
5. Decode off the UI thread with sampling so a very large poster does not consume excessive memory.
   Hold only the current movie's decoded bitmap and release it when the movie changes or the player closes.
6. If no suitable local artwork exists, use a plain dark Material 3 surface. Do not fetch artwork
   from an external service or send the movie title to a third party automatically.

The artwork is a full-screen background layer, softly subdued by a dark translucent scrim and
optional restrained blur. It must remain legible behind the player surface and adapt to both
16:9 and other TV display ratios.

## Buffering presentation

- Keep the selected movie's poster visible while the player prepares and while it buffers.
- Show one small Material 3 circular progress indicator, precisely centred in the available
  playback area.
- No spinner label, percentage, oversized progress card, skeleton, or repeated animation.
- Hide the indicator as soon as playback resumes. Avoid flashing it for tiny transient stalls;
  use a short debounce before showing rebuffer state.
- If artwork is unavailable, the same small centred indicator sits on the dark surface.
- On unrecoverable playback error, replace the spinner with a concise error state and a clear
  retry/back action. Never leave an endless spinner.

## Playback controls

- Keep the video unobstructed while playing.
- Show the controls briefly on initial playback, then hide them after four seconds of play.
  D-pad/select brings them back; they remain visible while playback is paused.
- Use minimal Material 3-inspired dark surfaces, clear focus indication, large TV hit targets,
  and restrained motion. Avoid dense toolbars and stacked dialogs.
- Seek interval remains selectable: 10, 30, or 60 seconds; default 10 seconds.
- The poster and loading indicator must not intercept remote input or steal playback focus.

## Poster-only Ken Burns motion

- Apply a slow 20-second, linear, auto-reversing Ken Burns movement to the poster image only.
- Scale gently from 100% to a maximum of 108%, with horizontal travel capped at 1.5% of the playback area width.
- Keep the dark scrim stationary; the centred loading indicator belongs to the player layer and must remain stationary.
- Run only during initial movie preparation or active buffering. Stop immediately when playback resumes or an error is shown. Preserve the last animation position for a later rebuffer instead of snapping back; reset only when artwork is cleared or replaced. Detaching pauses the animator.
- Never animate, transform, tint, or otherwise modify the video surface.
- Do not animate when no poster is available; retain the plain dark background and normal loading indicator.

## Implementation boundary and current status

The dedicated player is implemented as `TvVideoPlayerDialog`, backed by Chromium's AndroidX
Media3 ExoPlayer target (`//third_party/androidx:exoplayer_java`). It is shown as a full-screen
dialog over the existing `BraveActivity`; it does not launch an external app or system player.

- A transparent `TextureView` displays the video above the poster layer, allowing the poster to
  remain visible while the first frame is prepared and during rebuffering.
- Poster lookup and bitmap decoding run off the UI thread. Candidate artwork is sampled for the
  current TV display and rendered with centre-crop; no artwork is fetched remotely.
- Ken Burns runs only on the poster while preparing/buffering. The scrim and centred spinner are
  independent layers; the video texture is never transformed.
- Initial preparation shows the spinner immediately; rebuffering is debounced for 350 ms.
- TV controls support close, play/pause/replay, backward/forward seeking, subtitle toggle, and
  the persistent 10/30/60-second seek interval. Controls auto-hide after four seconds of play.
- Embedded text tracks are supported by Media3; matching local `.srt` and `.vtt` sidecars are
  attached when a downloaded movie has one beside it.
- Completed video downloads expose a `Play video` action in the TV Downloads panel and play
  inside this dialog. The public `showTorrent()` API accepts a verified random-access source and attaches it directly to
  Media3 through `TvTorrentDataSource`; Media3 byte-range opens and seeks map to the torrent
  engine's random-access reads. The existing loopback bridge remains available to other consumers.

The browser's existing web MediaSession panel remains separate from this dedicated movie player.
The torrent engine and magnet-selection UI are not yet integrated, so magnet playback is not
claimed end-to-end. Full Chromium/Android build, APK and physical-device validation remain pending.

## Acceptance checks

- Matching basename artwork wins over conventional fallback artwork.
- Unrelated image files are ignored and parent directories are not searched.
- High-resolution artwork is sampled down for the TV display without stretching.
- Ken Burns motion is applied to the poster only, never the video.
- Motion runs only while loading/buffering, pauses on resume/error/detach, and resumes from its previous position on a later buffer. Clearing/replacing the poster resets it.
- Zoom and pan remain within the tested bounds; spinner and scrim remain stationary.
- Artwork remains visible during initial prepare and rebuffer.
- One small spinner is centred, appears immediately for initial preparation, is debounced for rebuffering, and disappears as soon as video frames resume.
- No spinner text or extra buffering chrome appears.
- No artwork, metadata, or title is fetched remotely without an explicit user action.
- Player controls remain minimal, remote navigable, and consistent with Material 3.


## Movie-time streaming buffer policy

- A selected movie begins in preparation/buffering mode; playback is not released until at least
  2 minutes 30 seconds of playable media time is buffered ahead of the playhead.
- After playback starts, Media3 continues filling toward a five-minute forward buffer. The
  configured 4:30–5:30 window allows normal segment and network variation.
- If playable media ahead drops below two minutes, show a small animated hourglass at the
  bottom-right of the player. Keep it visible until at least four minutes are buffered again;
  the 2:00/4:00 hysteresis prevents visual flicker.
- Buffer calculations use the player's buffered media timestamp minus its current playback
  position, never the number of downloaded bytes. Unknown/negative buffer positions are treated
  as zero.
- The torrent playback entry point accepts a torrent engine's verified random-access
  TvStreamServer.StreamSource and feeds it directly to Media3 through TvTorrentDataSource.
  The engine adapter must return only verified pieces from readAt(), support concurrent range
  reads, and release its session when close() is called.

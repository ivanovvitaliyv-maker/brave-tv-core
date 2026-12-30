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
4. Inspect candidate dimensions before decoding. Prefer the largest image that is sufficient for
   the current display resolution and whose aspect ratio is closest to the target display area.
   Never stretch artwork; use a centred crop or fit treatment as appropriate.
5. Decode with sampling so a very large poster does not consume excessive memory. Cache the
   decoded result for the current movie and release it when the movie changes or the player closes.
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
- Controls are hidden by default and appear on D-pad/select or an explicit remote action.
- Use minimal Material 3 surfaces, clear focus indication, large enough TV hit targets, and
  restrained motion. Avoid dense toolbars and stacked dialogs.
- Seek interval remains selectable: 10, 30, or 60 seconds; default 10 seconds.
- The poster and loading indicator must not intercept remote input or steal playback focus.\n\n## Poster-only Ken Burns motion\n\n- Apply a slow 20-second, linear, auto-reversing Ken Burns movement to the poster image only.\n- Scale gently from 100% to a maximum of 108%, with horizontal travel capped at 1.5% of the playback area width.\n- Keep the dark scrim stationary; the centred loading indicator belongs to the player layer and must remain stationary.\n- Run only during initial movie preparation or active buffering. Stop and reset immediately when playback resumes, an error is shown, artwork is cleared, or the view detaches.\n- Never animate, transform, tint, or otherwise modify the video surface.\n- Do not animate when no poster is available; retain the plain dark background and normal loading indicator.

## Implementation boundary and current status

`TvPosterResolver` currently discovers likely local sidecar image files and is covered by host-JVM
tests. It does not yet decode artwork, compare image dimensions, render a poster background, or
show a player buffering indicator. Those pieces belong in the dedicated player surface after the
torrent engine and playback lifecycle are integrated. The browser's existing web MediaSession
panel is not a substitute for that player.

## Acceptance checks

- Matching basename artwork wins over conventional fallback artwork.
- Unrelated image files are ignored and parent directories are not searched.
- High-resolution artwork is sampled down for the TV display without stretching.\n- Ken Burns motion is applied to the poster only, never the video.\n- Motion runs only while loading/buffering and stops on resume, error, poster removal, or detach.\n- Zoom and pan remain within the tested bounds; spinner and scrim remain stationary.
- Artwork remains visible during initial prepare and rebuffer.
- One small spinner is centred, appears only after the rebuffer debounce, and disappears on resume.
- No spinner text or extra buffering chrome appears.
- No artwork, metadata, or title is fetched remotely without an explicit user action.
- Player controls remain minimal, remote navigable, and consistent with Material 3.

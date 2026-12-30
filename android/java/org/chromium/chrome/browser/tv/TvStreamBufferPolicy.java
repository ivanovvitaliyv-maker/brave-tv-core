// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

/** Time-based buffering thresholds shared by the TV player and torrent stream adapter.
 * All values describe media time ahead of the playback head, not downloaded byte counts.
 */
public final class TvStreamBufferPolicy {
    public static final long INITIAL_START_BUFFER_MS = 150_000L;
    public static final long TARGET_BUFFER_MS = 300_000L;
    public static final long MIN_TARGET_BUFFER_MS = 270_000L;
    public static final long MAX_TARGET_BUFFER_MS = 330_000L;
    public static final long REBUFFER_START_BUFFER_MS = 150_000L;
    public static final long LOW_BUFFER_SHOW_MS = 120_000L;
    public static final long LOW_BUFFER_HIDE_MS = 240_000L;
    public static final long POLL_INTERVAL_MS = 500L;

    private TvStreamBufferPolicy() {}

    public static boolean shouldStartPlayback(long bufferedAheadMs) {
        return shouldStartPlayback(bufferedAheadMs, 0L);
    }

    /** Short movies may start once their entire remaining duration is buffered. */
    public static boolean shouldStartPlayback(long bufferedAheadMs, long durationMs) {
        long required = durationMs > 0L
                ? Math.min(INITIAL_START_BUFFER_MS, durationMs) : INITIAL_START_BUFFER_MS;
        return bufferedAheadMs >= required;
    }

    public static boolean isFullyBuffered(long bufferedPositionMs, long durationMs) {
        return durationMs > 0L && bufferedPositionMs >= durationMs;
    }

    /** Hysteresis prevents the hourglass flickering around the two-minute boundary. */
    public static boolean shouldShowLowBufferIndicator(
            boolean currentlyVisible, long bufferedAheadMs) {
        return currentlyVisible
                ? bufferedAheadMs < LOW_BUFFER_HIDE_MS
                : bufferedAheadMs < LOW_BUFFER_SHOW_MS;
    }

    /** Converts ExoPlayer's buffered end timestamp into playable time ahead of the playhead. */
    public static long bufferedAheadMs(long bufferedPositionMs, long currentPositionMs) {
        if (bufferedPositionMs < 0L || currentPositionMs < 0L
                || bufferedPositionMs <= currentPositionMs) {
            return 0L;
        }
        return bufferedPositionMs - currentPositionMs;
    }
}

// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import java.util.Locale;

/** Pure formatting helpers for the browser's native media-session panel. */
public final class TvMediaStatus {
    private static final int MAX_FIELD_LENGTH = 120;

    private TvMediaStatus() {}

    /** Formats untrusted page-provided metadata as a bounded, single-line label. */
    public static String formatMetadata(
            String title, String artist, String album, String sourceTitle, String fallbackTitle) {
        String safeTitle = clean(title);
        if (safeTitle.isEmpty()) safeTitle = clean(sourceTitle);
        if (safeTitle.isEmpty()) safeTitle = clean(fallbackTitle);

        StringBuilder result = new StringBuilder(safeTitle);
        String safeArtist = clean(artist);
        String safeAlbum = clean(album);
        if (!safeArtist.isEmpty()) result.append(" · ").append(safeArtist);
        if (!safeAlbum.isEmpty()) result.append(" · ").append(safeAlbum);
        return result.toString();
    }

    /**
     * Projects the last reported position to now and formats elapsed/duration.
     * Long.MAX_VALUE or non-positive duration represents an unknown/live duration.
     */
    public static String formatPosition(
            long durationMs,
            long positionMs,
            float playbackRate,
            long updatedAtMs,
            long nowMs,
            String liveLabel) {
        long elapsed = Math.max(0, positionMs);
        if (Float.isFinite(playbackRate) && updatedAtMs > 0 && nowMs > updatedAtMs) {
            double projected = elapsed + (double) (nowMs - updatedAtMs) * playbackRate;
            elapsed = projected <= 0 ? 0 : projected >= Long.MAX_VALUE
                    ? Long.MAX_VALUE : (long) projected;
        }
        if (durationMs <= 0 || durationMs == Long.MAX_VALUE) {
            return clean(liveLabel) + " · " + formatTime(elapsed);
        }
        long boundedDuration = durationMs;
        elapsed = Math.min(elapsed, boundedDuration);
        return formatTime(elapsed) + " / " + formatTime(boundedDuration);
    }

    /** Sanitizes untrusted torrent or page metadata for a single-line UI label. */
    public static String sanitizeLabel(String value, String fallback) {
        String safe = clean(value);
        return safe.isEmpty() ? clean(fallback) : safe;
    }

    private static String clean(String value) {
        if (value == null || value.isEmpty()) return "";
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < value.length() && result.length() < MAX_FIELD_LENGTH; i++) {
            char c = value.charAt(i);
            if (!Character.isISOControl(c)) result.append(c);
        }
        return result.toString().trim();
    }

    private static String formatTime(long millis) {
        long seconds = Math.max(0, millis) / 1000;
        long hours = seconds / 3600;
        long minutes = (seconds / 60) % 60;
        long remainingSeconds = seconds % 60;
        if (hours > 0) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, remainingSeconds);
        }
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, remainingSeconds);
    }
}

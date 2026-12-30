// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

import org.chromium.chrome.browser.tv.TvMediaStatus;

/** Host-JVM regression tests for media metadata and position presentation. */
public final class TvMediaStatusContractTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void metadataIsSafeAndReadable() {
        String label = TvMediaStatus.formatMetadata(
                "  A film\nTitle ", "  Director  ", "  Album  ", "example.com", "Web media");
        check("A filmTitle · Director · Album".equals(label),
                "metadata should be trimmed and control characters removed");
        check("example.com".equals(TvMediaStatus.formatMetadata(null, "", "", "example.com", "Web media")),
                "source title should be the fallback when media title is absent");
        check("Web media".equals(TvMediaStatus.formatMetadata(null, "", "", "", "Web media")),
                "empty metadata should have a neutral fallback");
        check(TvMediaStatus.formatMetadata("x".repeat(300), "", "", "", "Web media").length() == 120,
                "page-provided title must be bounded");
        check("TorrentName".equals(TvMediaStatus.sanitizeLabel("Torrent\nName", "Fallback")),
                "untrusted torrent names must be reduced to a safe single-line label");
    }

    private static void positionIsProjectedAndBounded() {
        check("0:12 / 2:00".equals(
                TvMediaStatus.formatPosition(120000, 10000, 1f, 1000, 3000, "LIVE")),
                "playing position should be projected using the reported playback rate");
        check("0:10 / 2:00".equals(
                TvMediaStatus.formatPosition(120000, 10000, 0f, 1000, 3000, "LIVE")),
                "paused position should not advance");
        check("2:00 / 2:00".equals(
                TvMediaStatus.formatPosition(120000, 119000, 1f, 1000, 5000, "LIVE")),
                "position must clamp to duration");
        check("LIVE · 0:30".equals(
                TvMediaStatus.formatPosition(Long.MAX_VALUE, 30000, 0f, 0, 1000, "LIVE")),
                "unknown duration should be labelled live");
        check("1:01:01 / 2:00:00".equals(
                TvMediaStatus.formatPosition(7200000, 3661000, 0f, 0, 0, "LIVE")),
                "long videos should display hours");
    }

    public static void main(String[] args) {
        metadataIsSafeAndReadable();
        positionIsProjectedAndBounded();
        System.out.println("2 media status contract groups passed.");
    }
}

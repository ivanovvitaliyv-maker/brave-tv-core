// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

/** Allowed TV playback seek intervals. Unknown stored values safely fall back to ten seconds. */
public final class TvMediaSeekInterval {
    public static final int DEFAULT_SECONDS = 10;
    public static final int[] OPTIONS_SECONDS = {10, 30, 60};

    private TvMediaSeekInterval() {}

    public static int normalize(int seconds) {
        for (int option : OPTIONS_SECONDS) {
            if (option == seconds) return option;
        }
        return DEFAULT_SECONDS;
    }

    public static long toMillis(int seconds) {
        return normalize(seconds) * 1000L;
    }
}

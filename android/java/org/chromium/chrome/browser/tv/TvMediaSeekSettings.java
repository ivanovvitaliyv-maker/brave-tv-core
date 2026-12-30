// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

/** Validated seek-step preferences shared by the TV playback panel. */
public final class TvMediaSeekSettings {
    public static final int DEFAULT_SECONDS = 10;
    private static final int[] ALLOWED_SECONDS = {10, 30, 60};

    private TvMediaSeekSettings() {}

    public static boolean isAllowed(int seconds) {
        for (int allowed : ALLOWED_SECONDS) {
            if (allowed == seconds) return true;
        }
        return false;
    }

    public static int normalize(int seconds) {
        return isAllowed(seconds) ? seconds : DEFAULT_SECONDS;
    }

    public static long toMillis(int seconds) {
        return normalize(seconds) * 1000L;
    }

    public static String label(int seconds) {
        return "Seek interval · " + normalize(seconds) + "s";
    }

    public static String[] options() {
        return new String[] {"10 seconds", "30 seconds", "60 seconds"};
    }

    public static int optionIndex(int seconds) {
        switch (normalize(seconds)) {
            case 30: return 1;
            case 60: return 2;
            default: return 0;
        }
    }

    public static int secondsForOption(int index) {
        switch (index) {
            case 1: return 30;
            case 2: return 60;
            default: return DEFAULT_SECONDS;
        }
    }
}

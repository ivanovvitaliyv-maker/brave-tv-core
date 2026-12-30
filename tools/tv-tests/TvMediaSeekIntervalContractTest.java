// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

import org.chromium.chrome.browser.tv.TvMediaSeekInterval;

/** Host-JVM regression tests for selectable TV playback seek intervals. */
public final class TvMediaSeekIntervalContractTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        check(TvMediaSeekInterval.normalize(10) == 10, "10-second option must be retained");
        check(TvMediaSeekInterval.normalize(30) == 30, "30-second option must be retained");
        check(TvMediaSeekInterval.normalize(60) == 60, "60-second option must be retained");
        check(TvMediaSeekInterval.normalize(15) == 10, "unknown option must use safe default");
        check(TvMediaSeekInterval.normalize(-1) == 10, "negative option must use safe default");
        check(TvMediaSeekInterval.toMillis(30) == 30000L, "30-second seek must be milliseconds");
        check(TvMediaSeekInterval.toMillis(60) == 60000L, "60-second seek must be milliseconds");
        System.out.println("7 seek interval contract checks passed.");
    }
}

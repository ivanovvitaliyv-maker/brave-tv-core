// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

/** Small, deterministic timing policy for the dedicated TV player. */
public final class TvVideoPlayerPolicy {
    public static final long REBUFFER_DEBOUNCE_MS = 350L;
    public static final long CONTROLS_TIMEOUT_MS = 4000L;

    private TvVideoPlayerPolicy() {}

    public static boolean shouldShowRebufferSpinner(
            boolean initialPreparation, long bufferingDurationMs) {
        return initialPreparation || bufferingDurationMs >= REBUFFER_DEBOUNCE_MS;
    }

    public static long boundedSeekTarget(long currentMs, long deltaMs, long durationMs) {
        long target;
        if (deltaMs > 0 && currentMs > Long.MAX_VALUE - deltaMs) {
            target = Long.MAX_VALUE;
        } else {
            target = currentMs + deltaMs;
        }
        target = Math.max(0L, target);
        return durationMs > 0 ? Math.min(target, durationMs) : target;
    }
}

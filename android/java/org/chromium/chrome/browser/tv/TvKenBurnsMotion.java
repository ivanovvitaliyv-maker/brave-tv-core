// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

/** Deterministic, bounded Ken Burns motion values for poster-only loading animation. */
public final class TvKenBurnsMotion {
    public static final float MIN_SCALE = 1.0f;
    public static final float MAX_SCALE = 1.08f;
    public static final float MAX_TRANSLATION_FRACTION = 0.015f;

    private TvKenBurnsMotion() {}

    public static float scale(float fraction) {
        float t = clamp(fraction);
        return MIN_SCALE + (MAX_SCALE - MIN_SCALE) * t;
    }

    public static float translationX(float fraction, float widthPx) {
        return (clamp(fraction) * 2.0f - 1.0f) * widthPx * MAX_TRANSLATION_FRACTION;
    }

    private static float clamp(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }
}

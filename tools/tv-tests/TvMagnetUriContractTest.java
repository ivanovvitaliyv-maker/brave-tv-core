// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

/** Host-JVM regression tests; intentionally requires no Android SDK or third-party libraries. */
public final class TvMagnetUriContractTest {
    private static int sPassed;

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
        sPassed++;
    }

    private static void rejects(String value, String name) {
        check(TvMagnetUri.parse(value) == null, name);
    }

    public static void main(String[] args) {
        String hash = "0123456789abcdef0123456789abcdef01234567";
        TvMagnetUri basic = TvMagnetUri.parse("magnet:?xt=urn:btih:" + hash);
        check(basic != null && hash.equals(basic.getInfoHash()), "40-digit hex infohash");

        TvMagnetUri named = TvMagnetUri.parse(
                "magnet:?xt=urn:btih:" + hash + "&dn=Example+Video%20File");
        check(named != null && "Example Video File".equals(named.getDisplayName()),
                "percent-decoded display name");

        TvMagnetUri trackers = TvMagnetUri.parse(
                "magnet:?xt=urn:btih:" + hash
                        + "&tr=udp%3A%2F%2Ftracker.example%3A80"
                        + "&tr=https%3A%2F%2Ftracker.example%2Fannounce"
                        + "&tr=file%3A%2F%2F%2Fetc%2Fpasswd"
                        + "&tr=https%3A%2F%2Fuser%3Apass%40tracker.example%2Fannounce");
        check(trackers != null && trackers.getTrackers().size() == 2,
                "only supported tracker schemes without credentials");

        String base32 = "AERUKZ4JVPG66AJDIVTYTK6N54ASGRLH";
        TvMagnetUri encoded = TvMagnetUri.parse("magnet:?xt=urn:btih:" + base32);
        check(encoded != null && hash.equals(encoded.getInfoHash()),
                "32-character base32 infohash");

        rejects(null, "null input");
        rejects("", "empty input");
        rejects("https://example.com/?xt=urn:btih:" + hash, "non-magnet scheme");
        rejects("magnet:", "missing query");
        rejects("magnet:?dn=missing-hash", "missing infohash");
        rejects("magnet:?xt=urn:btih:invalid", "invalid infohash");
        rejects("magnet:?xt=urn:btih:" + hash + "&xt=urn:btih:"
                + "ffffffffffffffffffffffffffffffffffffffff", "conflicting infohashes");
        rejects("magnet:?xt=urn:btih:" + hash + "#fragment", "fragment rejected");
        rejects("magnet:?xt=urn:btih:" + hash + "&dn=%ZZ", "malformed percent escape");
        TvMagnetUri unsafeTracker = TvMagnetUri.parse(
                "magnet:?xt=urn:btih:" + hash + "&tr=javascript%3Aalert(1)");
        check(unsafeTracker != null && unsafeTracker.getTrackers().isEmpty(),
                "unsafe tracker is discarded without rejecting valid content");
        rejects("magnet:?xt=urn:btih:" + hash + "&tr=https%3A%2F%2Fuser%3Apw%40tracker.example",
                "tracker credentials rejected");
        rejects("magnet:?xt=urn:btih:" + hash + "&tr=https%3A%2F%2Ftracker.example%2Fannounce#x",
                "tracker-bearing magnet fragment rejected");
        rejects("magnet:?xt=urn:btih:" + hash + "&dn=" + "x".repeat(8192),
                "oversized URI");

        System.out.println(sPassed + " magnet URI contract assertions passed.");
    }
}

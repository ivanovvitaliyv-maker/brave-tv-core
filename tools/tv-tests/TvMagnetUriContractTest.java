// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

import org.chromium.chrome.browser.tv.TvMagnetUri;

/** Host-JVM tests for bounded magnet parsing; no Android SDK or torrent engine required. */
public final class TvMagnetUriContractTest {
    private static final String HASH = "0123456789abcdef0123456789abcdef01234567";

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void acceptsSupportedTopics() {
        TvMagnetUri btih = TvMagnetUri.parse("magnet:?xt=urn:btih:" + HASH);
        check(btih != null && btih.getHashType() == TvMagnetUri.HashType.BTIH,
                "40-character hexadecimal BTIH must be accepted");
        check(btih.getExactTopic().endsWith(HASH), "BTIH topic must be retained");

        TvMagnetUri base32 = TvMagnetUri.parse(
                "magnet:?xt=urn:btih:ABCDEFGHIJKLMNOPQRSTUVWXYZ234567");
        check(base32 != null, "32-character base32 BTIH must be accepted");

        TvMagnetUri btmh = TvMagnetUri.parse(
                "magnet:?xt=urn:btmh:1220"
                        + "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        check(btmh != null && btmh.getHashType() == TvMagnetUri.HashType.BTMH,
                "SHA-256 BTMH multihash must be accepted");
    }

    private static void rejectsMalformedOrUnsupportedInput() {
        check(TvMagnetUri.parse(null) == null, "null input must be rejected");
        check(TvMagnetUri.parse("https://example.com/file") == null,
                "non-magnet URI must be rejected");
        check(TvMagnetUri.parse("magnet:?dn=missing-topic") == null,
                "magnet without an exact topic must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:short") == null,
                "short BTIH must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btmh:1220abcd") == null,
                "unsupported or truncated BTMH must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HASH
                        + "&xt=urn:btih:" + HASH) != null,
                "duplicate identical supported topics must be accepted");
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HASH
                        + "&xt=urn:btih:ffffffffffffffffffffffffffffffffffffffff") == null,
                "conflicting supported topics must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HASH
                        + "&xt=urn:btih:short") == null,
                "malformed supported topic must not be silently ignored");
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HASH
                        + "&xt=urn:btmh:1220"
                        + "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef") == null,
                "mixed BTIH and BTMH identities must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=%GG") == null,
                "invalid percent escape must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HASH + "#fragment") == null,
                "fragment must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HASH + "x".repeat(8192)) == null,
                "oversized URI must be rejected");
    }

    private static void boundsAndSanitizesMetadata() {
        String longName = "n".repeat(200);
        TvMagnetUri parsed = TvMagnetUri.parse(
                "magnet:?xt=urn:btih:" + HASH + "&dn=" + longName
                        + "&tr=https%3A%2F%2Ftracker.example%2Fannounce"
                        + "&tr=ftp%3A%2F%2Ftracker.example%2Fannounce"
                        + "&tr=https%3A%2F%2Fuser%3Apass%40tracker.example%2Fannounce");
        check(parsed != null, "valid magnet should parse");
        check(parsed.getDisplayName().length() == 128, "display name must be bounded");
        check(parsed.getTrackers().size() == 1, "only safe supported tracker URIs are retained");
        check(parsed.getTrackers().get(0).startsWith("https://"),
                "validated tracker should retain its HTTPS scheme");

        TvMagnetUri encoded = TvMagnetUri.parse(
                "magnet:?xt=urn:btih:" + HASH + "&dn=Hello%20TV%0AName");
        check(encoded != null && "Hello TVName".equals(encoded.getDisplayName()),
                "decoded display names must have control characters removed");
    }

    private static void canonicalizesEngineHandoff() {
        String input = "magnet:?xt=urn:btih:" + HASH
                + "&dn=My%20Video"
                + "&tr=https%3A%2F%2Ftracker.example%2Fannounce"
                + "&x.pe=192.0.2.1%3A6881"
                + "&ws=https%3A%2F%2Fevil.example%2Fpayload";
        TvMagnetUri parsed = TvMagnetUri.parse(input);
        check(parsed != null, "valid BTIH magnet with extensions must parse");
        String canonical = parsed.toCanonicalMagnetUri();
        check(canonical.startsWith("magnet:?xt=urn%3Abtih%3A" + HASH),
                "validated info hash must be safely re-encoded");
        check(canonical.contains("&dn=My%20Video"), "display name must be safely re-encoded");
        check(canonical.contains("&tr=https%3A%2F%2Ftracker.example%2Fannounce"),
                "validated tracker must be preserved");
        check(!canonical.contains("x.pe="), "peer-address extension must be discarded");
        check(!canonical.contains("ws="), "web-seed extension must be discarded");
        check(!canonical.contains("evil.example"), "unvalidated extension destinations must not reach engine");
    }

    public static void main(String[] args) {
        acceptsSupportedTopics();
        rejectsMalformedOrUnsupportedInput();
        boundsAndSanitizesMetadata();
        canonicalizesEngineHandoff();
        System.out.println("4 magnet parser contract groups passed.");
    }
}

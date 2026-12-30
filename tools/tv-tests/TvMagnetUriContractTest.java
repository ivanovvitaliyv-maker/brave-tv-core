// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

import org.chromium.chrome.browser.tv.TvMagnetUri;

/** Host-JVM regression tests for magnet URI validation; no network or torrent engine is used. */
public final class TvMagnetUriContractTest {
    private static final String HEX = "0123456789abcdef0123456789abcdef01234567";
    private static final String BTMH = "12200123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private TvMagnetUriContractTest() {}

    public static void main(String[] args) {
        parsesHexHashAndEncodedName();
        parsesBase32Hash();
        parsesBtmhSha256();
        acceptsDuplicateEquivalentHashes();
        acceptsDuplicateEquivalentBtmhTopics();
        rejectsNonMagnetAndMissingHash();
        rejectsMalformedAndConflictingHashes();
        rejectsMalformedAndConflictingBtmhTopics();
        validatesTrackerAllowList();
        rejectsMalformedEscapesAndControlCharacters();
        rejectsFragments();
        boundsInputAndDisplayName();
        System.out.println("12 magnet URI contract tests passed.");
    }

    private static void parsesHexHashAndEncodedName() {
        TvMagnetUri.ParsedLink link =
                TvMagnetUri.parse("magnet:?xt=urn:btih:" + HEX + "&dn=Example%20Video");
        check(link != null, "valid hexadecimal BTIH must parse");
        check(HEX.equals(link.getInfoHashHex()), "hex hash must be normalized");
        check("Example Video".equals(link.getDisplayName()), "display name must be decoded");
    }

    private static void parsesBase32Hash() {
        TvMagnetUri.ParsedLink link =
                TvMagnetUri.parse(
                        "magnet:?xt=urn:btih:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA");
        check(link != null, "valid Base32 BTIH must parse");
        check("0000000000000000000000000000000000000000".equals(link.getInfoHashHex()),
                "Base32 hash must normalize to hexadecimal");
    }

    private static void parsesBtmhSha256() {
        TvMagnetUri.ParsedLink link = TvMagnetUri.parse("magnet:?xt=urn:btmh:" + BTMH);
        check(link != null && link.getHashType() == TvMagnetUri.HashType.BTMH,
                "SHA-256 BTMH multihash must parse");
        check(("urn:btmh:" + BTMH).equals(link.getExactTopic()),
                "BTMH exact topic must be canonicalized");
        check(link.getInfoHashHex() == null, "BTMH must not be reported as a BTIH hex hash");
    }

    private static void acceptsDuplicateEquivalentHashes() {
        TvMagnetUri.ParsedLink link =
                TvMagnetUri.parse(
                        "magnet:?xt=urn:btih:" + HEX
                                + "&xt=urn%3Abtih%3A" + HEX.toUpperCase());
        check(link != null && HEX.equals(link.getInfoHashHex()),
                "duplicate encodings of the same hash must be accepted");
    }

    private static void acceptsDuplicateEquivalentBtmhTopics() {
        TvMagnetUri.ParsedLink link =
                TvMagnetUri.parse(
                        "magnet:?xt=urn:btmh:" + BTMH
                                + "&xt=urn%3Abtmh%3A" + BTMH.toUpperCase());
        check(link != null && link.getHashType() == TvMagnetUri.HashType.BTMH,
                "duplicate equivalent BTMH topics must be accepted");
    }

    private static void rejectsNonMagnetAndMissingHash() {
        check(TvMagnetUri.parse("https://example.com/video") == null,
                "HTTP URL must not parse as a magnet");
        check(TvMagnetUri.parse("magnet:?dn=NoHash") == null,
                "magnet without a supported exact topic must be rejected");
        check(TvMagnetUri.parse(null) == null, "null input must be rejected");
    }

    private static void rejectsMalformedAndConflictingHashes() {
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:xyz") == null,
                "malformed BTIH must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HEX
                        + "&xt=urn:btih:1111111111111111111111111111111111111111") == null,
                "conflicting BTIH values must be rejected");
    }

    private static void rejectsMalformedAndConflictingBtmhTopics() {
        check(TvMagnetUri.parse("magnet:?xt=urn:btmh:1220abcd") == null,
                "truncated BTMH multihash must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btmh:1320" + "0".repeat(64)) == null,
                "unsupported BTMH multihash function must be rejected");
        check(TvMagnetUri.parse(
                        "magnet:?xt=urn:btmh:" + BTMH
                                + "&xt=urn:btmh:1220" + "f".repeat(64)) == null,
                "conflicting BTMH identities must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HEX + "&xt=urn:btmh:" + BTMH) == null,
                "mixed BTIH and BTMH identities must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btmh:1220abcd&xt=urn:btih:" + HEX) == null,
                "malformed recognized BTMH topic must not be ignored");
    }

    private static void validatesTrackerAllowList() {
        TvMagnetUri.ParsedLink link =
                TvMagnetUri.parse(
                        "magnet:?xt=urn:btih:" + HEX
                                + "&tr=https%3A%2F%2Ftracker.example%2Fannounce"
                                + "&tr=ftp%3A%2F%2Ftracker.example%2Fannounce"
                                + "&tr=https%3A%2F%2Fuser%3Apass%40tracker.example%2Fannounce");
        check(link != null, "valid magnet with tracker metadata must parse");
        check(link.getTrackers().size() == 1, "only allow-listed trackers should remain");
        check(link.getTrackers().get(0).startsWith("https://"),
                "validated HTTPS tracker should be retained");
    }

    private static void rejectsMalformedEscapesAndControlCharacters() {
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HEX + "&dn=%Q1") == null,
                "malformed percent escape must be rejected");
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HEX + "&dn=bad\nname") == null,
                "raw control characters must be rejected");
    }

    private static void rejectsFragments() {
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HEX + "#fragment") == null,
                "magnet URI fragments must be rejected");
    }

    private static void boundsInputAndDisplayName() {
        check(TvMagnetUri.parse("magnet:?xt=urn:btih:" + HEX + "&dn=" + "x".repeat(9000)) == null,
                "oversized URI must be rejected");
        String longName = "n".repeat(400);
        TvMagnetUri.ParsedLink link =
                TvMagnetUri.parse("magnet:?xt=urn:btih:" + HEX + "&dn=" + longName);
        check(link != null && link.getDisplayName().length() == 256,
                "display name must be bounded");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}

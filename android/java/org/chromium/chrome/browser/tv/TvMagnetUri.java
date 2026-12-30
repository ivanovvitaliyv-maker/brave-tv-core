// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Bounded, dependency-free parser for BitTorrent magnet identities and safe display metadata.
 *
 * <p>Only BTIH and SHA-256 BTMH exact topics are accepted. Duplicate equivalent topics are
 * harmless; malformed supported topics or conflicting identities are rejected before the torrent
 * engine sees the link.
 */
public final class TvMagnetUri {
    private static final int MAX_URI_LENGTH = 8192;
    private static final int MAX_DISPLAY_NAME_CODE_POINTS = 256;
    private static final int MAX_TRACKERS = 8;
    private static final int MAX_TRACKER_LENGTH = 2048;

    public enum HashType {
        BTIH,
        BTMH
    }

    /** Immutable magnet identity after canonicalization and metadata sanitization. */
    public static final class ParsedLink {
        private final HashType mHashType;
        private final String mExactTopic;
        private final String mInfoHashHex;
        private final String mDisplayName;
        private final List<String> mTrackers;

        private ParsedLink(
                HashType hashType,
                String exactTopic,
                String infoHashHex,
                String displayName,
                List<String> trackers) {
            mHashType = hashType;
            mExactTopic = exactTopic;
            mInfoHashHex = infoHashHex;
            mDisplayName = displayName;
            mTrackers = Collections.unmodifiableList(new ArrayList<>(trackers));
        }

        public HashType getHashType() {
            return mHashType;
        }

        /** Returns the canonical URN suitable for a sanitized magnet URI. */
        public String getExactTopic() {
            return mExactTopic;
        }

        /** Returns normalized 40-digit BTIH hex, or null for a BTMH identity. */
        public String getInfoHashHex() {
            return mInfoHashHex;
        }

        public String getDisplayName() {
            return mDisplayName;
        }

        /** Returns at most eight validated HTTP(S) or UDP tracker URIs. */
        public List<String> getTrackers() {
            return mTrackers;
        }
    }

    private TvMagnetUri() {}

    /** Returns null for malformed, unsupported, conflicting or out-of-policy input. */
    public static ParsedLink parse(String input) {
        if (input == null || input.isEmpty() || input.length() > MAX_URI_LENGTH) return null;
        for (int i = 0; i < input.length(); i++) {
            if (Character.isISOControl(input.charAt(i))) return null;
        }

        final URI uri;
        try {
            uri = new URI(input);
        } catch (URISyntaxException exception) {
            return null;
        }
        if (!"magnet".equalsIgnoreCase(uri.getScheme())
                || uri.getRawFragment() != null) return null;
        String schemeSpecificPart = uri.getRawSchemeSpecificPart();
        if (schemeSpecificPart == null || !schemeSpecificPart.startsWith("?")) return null;

        HashType hashType = null;
        String exactTopic = null;
        String infoHashHex = null;
        String displayName = "";
        List<String> trackers = new ArrayList<>();
        try {
            String rawQuery = schemeSpecificPart.substring(1);
            for (String pair : rawQuery.split("&", -1)) {
                if (pair.isEmpty()) continue;
                int separator = pair.indexOf('=');
                String rawKey = separator < 0 ? pair : pair.substring(0, separator);
                String rawValue = separator < 0 ? "" : pair.substring(separator + 1);
                String key = decode(rawKey);
                String value = decode(rawValue);

                if ("xt".equalsIgnoreCase(key)) {
                    Topic topic = parseSupportedTopic(value);
                    if (topic != null) {
                        if (hashType != null && !exactTopic.equals(topic.exactTopic)) return null;
                        hashType = topic.type;
                        exactTopic = topic.exactTopic;
                        infoHashHex = topic.infoHashHex;
                    } else if (isRecognizedTopic(value)) {
                        // Never ignore a malformed BTIH/BTMH identity and let the engine choose
                        // a different interpretation of the same magnet.
                        return null;
                    }
                } else if ("dn".equalsIgnoreCase(key) && displayName.isEmpty()) {
                    displayName = sanitizeDisplayName(value);
                } else if ("tr".equalsIgnoreCase(key) && trackers.size() < MAX_TRACKERS) {
                    String tracker = validateTracker(value);
                    if (tracker != null && !trackers.contains(tracker)) trackers.add(tracker);
                }
            }
        } catch (IllegalArgumentException exception) {
            return null;
        }

        if (hashType == null || exactTopic == null) return null;
        return new ParsedLink(hashType, exactTopic, infoHashHex, displayName, trackers);
    }

    private static boolean isRecognizedTopic(String value) {
        return value.regionMatches(true, 0, "urn:btih:", 0, 9)
                || value.regionMatches(true, 0, "urn:btmh:", 0, 9);
    }

    private static final class Topic {
        final HashType type;
        final String exactTopic;
        final String infoHashHex;

        Topic(HashType type, String exactTopic, String infoHashHex) {
            this.type = type;
            this.exactTopic = exactTopic;
            this.infoHashHex = infoHashHex;
        }
    }

    private static Topic parseSupportedTopic(String value) {
        if (value.regionMatches(true, 0, "urn:btih:", 0, 9)) {
            String hash = normalizeBtih(value.substring(9));
            return hash == null ? null : new Topic(HashType.BTIH, "urn:btih:" + hash, hash);
        }
        if (value.regionMatches(true, 0, "urn:btmh:", 0, 9)) {
            String multihash = normalizeBtmh(value.substring(9));
            return multihash == null
                    ? null
                    : new Topic(HashType.BTMH, "urn:btmh:" + multihash, null);
        }
        return null;
    }

    private static String normalizeBtih(String value) {
        if (value.length() == 40) {
            StringBuilder hex = new StringBuilder(40);
            for (int i = 0; i < value.length(); i++) {
                char c = Character.toLowerCase(value.charAt(i));
                if (!isHexDigit(c)) return null;
                hex.append(c);
            }
            return hex.toString();
        }
        if (value.length() != 32) return null;

        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        StringBuilder hex = new StringBuilder(40);
        int accumulator = 0;
        int bits = 0;
        int outputBytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = Character.toUpperCase(value.charAt(i));
            int digit = alphabet.indexOf(c);
            if (digit < 0) return null;
            accumulator = (accumulator << 5) | digit;
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                int next = (accumulator >> bits) & 0xff;
                hex.append(Character.forDigit((next >> 4) & 0xf, 16));
                hex.append(Character.forDigit(next & 0xf, 16));
                outputBytes++;
                accumulator &= (1 << bits) - 1;
            }
        }
        return outputBytes == 20 && bits == 0 ? hex.toString() : null;
    }

    private static String normalizeBtmh(String value) {
        // Supported subset: sha2-256 multihash (0x12, 0x20, then 32 digest bytes).
        if (value.length() != 68
                || !value.regionMatches(true, 0, "1220", 0, 4)
                || !isHex(value)) return null;
        return value.toLowerCase(Locale.ROOT);
    }

    private static boolean isHex(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (!isHexDigit(value.charAt(i))) return false;
        }
        return true;
    }

    private static boolean isHexDigit(char value) {
        return (value >= '0' && value <= '9')
                || (value >= 'a' && value <= 'f')
                || (value >= 'A' && value <= 'F');
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (UnsupportedEncodingException exception) {
            throw new IllegalStateException("UTF-8 is required by Android.", exception);
        }
    }

    private static String sanitizeDisplayName(String value) {
        StringBuilder result = new StringBuilder();
        int count = 0;
        for (int offset = 0;
                offset < value.length() && count < MAX_DISPLAY_NAME_CODE_POINTS;) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (!Character.isISOControl(codePoint)) {
                result.appendCodePoint(codePoint);
                count++;
            }
        }
        return result.toString().trim();
    }

    private static String validateTracker(String value) {
        if (value.isEmpty() || value.length() > MAX_TRACKER_LENGTH) return null;
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getFragment() != null) return null;
            if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)
                    || "udp".equalsIgnoreCase(scheme))) return null;
            return uri.toASCIIString();
        } catch (URISyntaxException exception) {
            return null;
        }
    }
}

// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * Validates the BitTorrent identity portion of a magnet URI without contacting a tracker or peer.
 *
 * <p>This is an input boundary only. It deliberately does not implement torrent networking,
 * metadata fetching, storage, or playback.
 */
public final class TvMagnetUri {
    private static final int MAX_URI_LENGTH = 8192;
    private static final int MAX_DISPLAY_NAME_CODE_POINTS = 256;
    private static final String BTIH_PREFIX = "urn:btih:";

    /** Immutable, validated magnet identity. The info hash is always 40 lowercase hex digits. */
    public static final class ParsedLink {
        private final String mInfoHashHex;
        private final String mDisplayName;

        private ParsedLink(String infoHashHex, String displayName) {
            mInfoHashHex = infoHashHex;
            mDisplayName = displayName;
        }

        public String getInfoHashHex() {
            return mInfoHashHex;
        }

        /** May be empty when the magnet URI does not provide a display name. */
        public String getDisplayName() {
            return mDisplayName;
        }
    }

    private TvMagnetUri() {}

    /**
     * Parses a magnet URI containing exactly one distinct valid BitTorrent v1 info hash.
     *
     * <p>Both 40-character hexadecimal and 32-character Base32 BTIH encodings are accepted.
     * Duplicate encodings of the same hash are harmless. Invalid or conflicting BTIH values
     * cause rejection. Other extension parameters are ignored and never acted upon here.
     *
     * @return the parsed identity, or {@code null} if the input is not a valid supported magnet
     */
    public static ParsedLink parse(String input) {
        if (input == null || input.isEmpty() || input.length() > MAX_URI_LENGTH) return null;
        for (int i = 0; i < input.length(); i++) {
            if (Character.isISOControl(input.charAt(i))) return null;
        }

        final URI uri;
        try {
            uri = new URI(input);
        } catch (java.net.URISyntaxException exception) {
            return null;
        }
        if (!"magnet".equalsIgnoreCase(uri.getScheme())) return null;
        // Magnet URIs are opaque URIs in java.net.URI; their query-like parameters live in
        // the scheme-specific part rather than URI.getRawQuery().
        String schemeSpecificPart = uri.getRawSchemeSpecificPart();
        if (schemeSpecificPart == null
                || !schemeSpecificPart.startsWith("?")
                || uri.getRawFragment() != null) return null;
        String rawQuery = schemeSpecificPart.substring(1);

        String infoHash = null;
        String displayName = "";
        boolean foundBtih = false;
        try {
            for (String pair : rawQuery.split("&", -1)) {
                if (pair.isEmpty()) continue;
                int separator = pair.indexOf('=');
                String rawKey = separator < 0 ? pair : pair.substring(0, separator);
                String rawValue = separator < 0 ? "" : pair.substring(separator + 1);
                String key = decode(rawKey);
                String value = decode(rawValue);

                if ("xt".equalsIgnoreCase(key)
                        && value.regionMatches(true, 0, BTIH_PREFIX, 0, BTIH_PREFIX.length())) {
                    String candidate = normalizeInfoHash(value.substring(BTIH_PREFIX.length()));
                    if (candidate == null) return null;
                    if (foundBtih && !infoHash.equals(candidate)) return null;
                    infoHash = candidate;
                    foundBtih = true;
                } else if ("dn".equalsIgnoreCase(key) && displayName.isEmpty()) {
                    displayName = sanitizeDisplayName(value);
                }
            }
        } catch (IllegalArgumentException exception) {
            return null;
        }

        if (!foundBtih) return null;
        return new ParsedLink(infoHash, displayName);
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private static String normalizeInfoHash(String value) {
        if (value.length() == 40) {
            StringBuilder hex = new StringBuilder(40);
            for (int i = 0; i < value.length(); i++) {
                char c = Character.toLowerCase(value.charAt(i));
                if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return null;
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

    private static String sanitizeDisplayName(String value) {
        StringBuilder result = new StringBuilder();
        int count = 0;
        for (int offset = 0; offset < value.length() && count < MAX_DISPLAY_NAME_CODE_POINTS;) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (!Character.isISOControl(codePoint)) {
                result.appendCodePoint(codePoint);
                count++;
            }
        }
        return result.toString().trim();
    }
}

// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Strict, dependency-free parser for BitTorrent v1 magnet links.
 *
 * <p>This class deliberately does not start network activity. A later torrent adapter must own
 * consent, VPN routing, storage, peer policy, and playback buffering.
 */
public final class TvMagnetUri {
    public static final int MAX_URI_LENGTH = 8192;
    public static final int MAX_DISPLAY_NAME_LENGTH = 256;
    public static final int MAX_TRACKERS = 32;

    private final String mInfoHash;
    private final String mDisplayName;
    private final List<String> mTrackers;

    private TvMagnetUri(String infoHash, String displayName, List<String> trackers) {
        mInfoHash = infoHash;
        mDisplayName = displayName;
        mTrackers = Collections.unmodifiableList(new ArrayList<>(trackers));
    }

    /** Returns null for malformed, unsupported, or unsafe magnet URIs. */
    public static TvMagnetUri parse(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_URI_LENGTH) return null;
        // magnet: URIs are opaque in java.net.URI, so getRawQuery() is null for valid links.
        // Validate the scheme and query delimiter directly, then decode each query field below.
        if (!value.regionMatches(true, 0, "magnet:", 0, 7)
                || value.length() < 8
                || value.charAt(7) != '?'
                || value.indexOf('#') >= 0) return null;
        String rawQuery = value.substring(8);
        if (rawQuery.isEmpty()) return null;

        String infoHash = null;
        String displayName = "";
        Set<String> trackers = new LinkedHashSet<>();
        try {
            for (String pair : rawQuery.split("&", -1)) {
                if (pair.isEmpty()) continue;
                int separator = pair.indexOf('=');
                String key = decode(separator < 0 ? pair : pair.substring(0, separator));
                String item = decode(separator < 0 ? "" : pair.substring(separator + 1));
                if (key == null || item == null) return null;
                switch (key.toLowerCase(Locale.ROOT)) {
                    case "xt":
                        if (item.regionMatches(true, 0, "urn:btih:", 0, 9)) {
                            String candidate = normalizeInfoHash(item.substring(9));
                            if (candidate == null
                                    || (infoHash != null && !infoHash.equals(candidate))) return null;
                            infoHash = candidate;
                        }
                        break;
                    case "dn":
                        if (displayName.isEmpty()) displayName = cleanDisplayName(item);
                        break;
                    case "tr":
                        if (trackers.size() < MAX_TRACKERS) {
                            String tracker = normalizeTracker(item);
                            if (tracker != null) trackers.add(tracker);
                        }
                        break;
                    default:
                        // Other standard magnet parameters are intentionally ignored.
                        break;
                }
            }
        } catch (IllegalArgumentException exception) {
            return null;
        }
        if (infoHash == null) return null;
        return new TvMagnetUri(infoHash, displayName, new ArrayList<>(trackers));
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String cleanDisplayName(String value) {
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < value.length() && clean.length() < MAX_DISPLAY_NAME_LENGTH; i++) {
            char c = value.charAt(i);
            if (!Character.isISOControl(c)) clean.append(c);
        }
        return clean.toString().trim();
    }

    private static String normalizeTracker(String value) {
        if (value.isEmpty() || value.length() > 2048) return null;
        try {
            URI tracker = new URI(value);
            String scheme = tracker.getScheme();
            if (scheme == null
                    || !(scheme.equalsIgnoreCase("udp")
                            || scheme.equalsIgnoreCase("http")
                            || scheme.equalsIgnoreCase("https"))
                    || tracker.getHost() == null
                    || tracker.getRawUserInfo() != null
                    || tracker.getRawFragment() != null) return null;
            return tracker.toASCIIString();
        } catch (Exception exception) {
            return null;
        }
    }

    private static String normalizeInfoHash(String value) {
        if (value.matches("(?i)[0-9a-f]{40}")) return value.toLowerCase(Locale.ROOT);
        if (!value.matches("(?i)[a-z2-7]{32}")) return null;
        final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        StringBuilder hex = new StringBuilder(40);
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < value.length(); i++) {
            int digit = alphabet.indexOf(Character.toUpperCase(value.charAt(i)));
            if (digit < 0) return null;
            buffer = (buffer << 5) | digit;
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                int octet = (buffer >> bits) & 0xff;
                hex.append(Character.forDigit((octet >>> 4) & 0xf, 16));
                hex.append(Character.forDigit(octet & 0xf, 16));
            }
        }
        return bits == 0 && hex.length() == 40 ? hex.toString() : null;
    }

    public String getInfoHash() {
        return mInfoHash;
    }

    public String getDisplayName() {
        return mDisplayName;
    }

    public List<String> getTrackers() {
        return mTrackers;
    }
}

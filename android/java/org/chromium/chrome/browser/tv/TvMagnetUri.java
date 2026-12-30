// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Bounded, dependency-free parser for BitTorrent magnet links.
 *
 * <p>This class only validates and normalizes metadata. It does not resolve peers, fetch metadata,
 * contact trackers, or start a download. Those operations belong to a separately reviewed engine.
 */
public final class TvMagnetUri {
    private static final int MAX_URI_LENGTH = 8192;
    private static final int MAX_DISPLAY_NAME_LENGTH = 128;
    private static final int MAX_TRACKERS = 8;
    private static final int MAX_TRACKER_LENGTH = 2048;

    public enum HashType {
        BTIH,
        BTMH
    }

    private final HashType mHashType;
    private final String mExactTopic;
    private final String mDisplayName;
    private final List<String> mTrackers;

    private TvMagnetUri(
            HashType hashType, String exactTopic, String displayName, List<String> trackers) {
        mHashType = hashType;
        mExactTopic = exactTopic;
        mDisplayName = displayName;
        mTrackers = Collections.unmodifiableList(new ArrayList<>(trackers));
    }

    /** Returns null for malformed, unsupported, or out-of-policy input. */
    public static TvMagnetUri parse(String input) {
        if (input == null || input.length() == 0 || input.length() > MAX_URI_LENGTH) return null;
        if (input.indexOf('#') >= 0) return null;

        int colon = input.indexOf(':');
        if (colon <= 0 || !"magnet".equalsIgnoreCase(input.substring(0, colon))) return null;
        String remainder = input.substring(colon + 1);
        if (!remainder.startsWith("?")) return null;

        HashType hashType = null;
        String exactTopic = null;
        String displayName = "";
        List<String> trackers = new ArrayList<>();
        String query = remainder.substring(1);
        for (String pair : query.split("&", -1)) {
            if (pair.isEmpty()) continue;
            int equals = pair.indexOf('=');
            String key = decode(pair.substring(0, equals < 0 ? pair.length() : equals));
            String value = decode(equals < 0 ? "" : pair.substring(equals + 1));
            if (key == null || value == null) return null;

            if ("xt".equalsIgnoreCase(key)) {
                String lowerTopic = value.toLowerCase(Locale.ROOT);
                boolean supportedTopic =
                        lowerTopic.startsWith("urn:btih:") || lowerTopic.startsWith("urn:btmh:");
                if (supportedTopic) {
                    Topic topic = parseTopic(value);
                    // Do not let the eventual engine choose a different identity from the UI.
                    if (topic == null) return null;
                    if (hashType == null) {
                        hashType = topic.type;
                        exactTopic = topic.value;
                    } else if (hashType != topic.type || !exactTopic.equals(topic.value)) {
                        return null;
                    }
                }
            } else if ("dn".equalsIgnoreCase(key)) {
                if (displayName.isEmpty()) displayName = sanitizeName(value);
            } else if ("tr".equalsIgnoreCase(key) && trackers.size() < MAX_TRACKERS) {
                String tracker = validateTracker(value);
                if (tracker != null && !trackers.contains(tracker)) trackers.add(tracker);
            }
        }
        if (hashType == null) return null;
        return new TvMagnetUri(hashType, exactTopic, displayName, trackers);
    }

    /**
     * Rebuilds a canonical magnet URI from validated fields only. Unknown query parameters from
     * the pasted URI are deliberately discarded before the torrent engine receives it.
     */
    public String toCanonicalMagnetUri() {
        StringBuilder result = new StringBuilder("magnet:?xt=").append(encodeQueryValue(mExactTopic));
        if (!mDisplayName.isEmpty()) {
            result.append("&dn=").append(encodeQueryValue(mDisplayName));
        }
        for (String tracker : mTrackers) {
            result.append("&tr=").append(encodeQueryValue(tracker));
        }
        return result.toString();
    }

    private static String encodeQueryValue(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        StringBuilder encoded = new StringBuilder(bytes.length);
        final char[] hex = "0123456789ABCDEF".toCharArray();
        for (byte item : bytes) {
            int valueByte = item & 0xff;
            boolean unreserved = (valueByte >= 'a' && valueByte <= 'z')
                    || (valueByte >= 'A' && valueByte <= 'Z')
                    || (valueByte >= '0' && valueByte <= '9')
                    || valueByte == '-' || valueByte == '_' || valueByte == '.'
                    || valueByte == '~';
            if (unreserved) {
                encoded.append((char) valueByte);
            } else {
                encoded.append('%').append(hex[valueByte >>> 4]).append(hex[valueByte & 0x0f]);
            }
        }
        return encoded.toString();
    }

    public HashType getHashType() {
        return mHashType;
    }

    /** Returns the validated exact-topic value, including its urn prefix. */
    public String getExactTopic() {
        return mExactTopic;
    }

    /** Returns a display-only name with control characters removed and a strict length bound. */
    public String getDisplayName() {
        return mDisplayName;
    }

    /** Returns at most eight validated HTTP(S) or UDP tracker URIs. */
    public List<String> getTrackers() {
        return mTrackers;
    }

    private static final class Topic {
        final HashType type;
        final String value;

        Topic(HashType type, String value) {
            this.type = type;
            this.value = value;
        }
    }

    private static Topic parseTopic(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        String btih = "urn:btih:";
        if (lower.startsWith(btih)) {
            String hash = value.substring(btih.length());
            if (isHex(hash, 40) || isBase32(hash, 32)) {
                return new Topic(HashType.BTIH, btih + hash.toLowerCase(Locale.ROOT));
            }
            return null;
        }
        String btmh = "urn:btmh:";
        if (lower.startsWith(btmh)) {
            String multihash = value.substring(btmh.length());
            // Supported subset: sha2-256 multihash (0x12, 0x20, then 32 digest bytes).
            if (multihash.length() == 68
                    && multihash.regionMatches(true, 0, "1220", 0, 4)
                    && isHex(multihash, 68)) {
                return new Topic(HashType.BTMH, btmh + multihash.toLowerCase(Locale.ROOT));
            }
        }
        return null;
    }

    private static boolean isHex(String value, int length) {
        if (value.length() != length) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F'))) return false;
        }
        return true;
    }

    private static boolean isBase32(String value, int length) {
        if (value.length() != length) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = Character.toUpperCase(value.charAt(i));
            if (!((c >= 'A' && c <= 'Z') || (c >= '2' && c <= '7'))) return false;
        }
        return true;
    }

    private static String validateTracker(String value) {
        if (value.isEmpty() || value.length() > MAX_TRACKER_LENGTH) return null;
        try {
            java.net.URI uri = new java.net.URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getFragment() != null) return null;
            if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)
                    || "udp".equalsIgnoreCase(scheme))) return null;
            return uri.toASCIIString();
        } catch (java.net.URISyntaxException exception) {
            return null;
        }
    }

    private static String sanitizeName(String value) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < value.length() && result.length() < MAX_DISPLAY_NAME_LENGTH; i++) {
            char c = value.charAt(i);
            if (!Character.isISOControl(c)) result.append(c);
        }
        return result.toString().trim();
    }

    private static String decode(String value) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(value.length());
        for (int i = 0; i < value.length();) {
            char c = value.charAt(i);
            if (c == '%') {
                if (i + 2 >= value.length()) return null;
                int high = Character.digit(value.charAt(i + 1), 16);
                int low = Character.digit(value.charAt(i + 2), 16);
                if (high < 0 || low < 0) return null;
                bytes.write((high << 4) | low);
                i += 3;
            } else {
                int codePoint = value.codePointAt(i);
                byte[] encoded = new String(Character.toChars(codePoint))
                        .getBytes(StandardCharsets.UTF_8);
                bytes.write(encoded, 0, encoded.length);
                i += Character.charCount(codePoint);
            }
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }
}

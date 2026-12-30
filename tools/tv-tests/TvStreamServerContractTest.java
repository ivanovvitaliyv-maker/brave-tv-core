// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

import org.chromium.chrome.browser.tv.TvStreamServer;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Host-JVM tests for loopback playback URLs, HTTP byte ranges and token isolation. */
public final class TvStreamServerContractTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static String read(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[128];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        return output.toString(StandardCharsets.UTF_8.name());
    }

    private static HttpURLConnection connect(String url, String method, String range)
            throws Exception {
        HttpURLConnection connection = (HttpURLConnection) java.net.URI.create(url).toURL().openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(2000);
        if (range != null) connection.setRequestProperty("Range", range);
        return connection;
    }

    public static void main(String[] args) throws Exception {
        byte[] payload = "0123456789".getBytes(StandardCharsets.UTF_8);
        try (TvStreamServer server = new TvStreamServer()) {
            String url =
                    server.registerSource(
                            new TvStreamServer.StreamSource() {
                                @Override public long size() { return payload.length; }
                                @Override public String mimeType() { return "video/mp4"; }
                                @Override
                                public int readAt(long position, byte[] buffer, int offset, int length) {
                                    if (position >= payload.length) return -1;
                                    int count = Math.min(length, payload.length - (int) position);
                                    System.arraycopy(payload, (int) position, buffer, offset, count);
                                    return count;
                                }
                            },
                            "sample.mp4");

            HttpURLConnection partial = connect(url, "GET", "bytes=3-7");
            check(partial.getResponseCode() == 206, "range request must return 206");
            check("bytes 3-7/10".equals(partial.getHeaderField("Content-Range")),
                    "range response must identify exact byte window");
            check("34567".equals(read(partial.getInputStream())),
                    "range response must contain only requested bytes");
            partial.disconnect();

            HttpURLConnection suffix = connect(url, "GET", "bytes=-3");
            check(suffix.getResponseCode() == 206, "suffix range must be supported");
            check("789".equals(read(suffix.getInputStream())), "suffix range bytes");
            suffix.disconnect();

            HttpURLConnection head = connect(url, "HEAD", null);
            check(head.getResponseCode() == 200, "HEAD must return metadata without a body");
            check("10".equals(head.getHeaderField("Content-Length")), "HEAD content length");
            head.disconnect();

            HttpURLConnection invalid = connect(url, "GET", "bytes=20-30");
            check(invalid.getResponseCode() == 416, "unsatisfiable ranges must return 416");
            check("bytes */10".equals(invalid.getHeaderField("Content-Range")),
                    "416 must report the resource length");
            invalid.disconnect();

            String wrongToken = url.replaceFirst("/[0-9a-f]{48}/", "/000000000000000000000000000000000000000000000000/");
            HttpURLConnection denied = connect(wrongToken, "GET", null);
            check(denied.getResponseCode() == 404, "unknown capability token must not expose data");
            denied.disconnect();

            System.out.println("TV stream server contract: 10 assertions passed.");
        }
    }
}

// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLConnection;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Loopback-only, token-gated HTTP byte-range bridge for Chromium's native video playback.
 *
 * <p>A torrent-backed StreamSource can wait for verified pieces in readAt(). The server never
 * exposes a directory, accepts only one byte range per request, and closes every connection.
 */
public final class TvStreamServer implements AutoCloseable {
    private static final int MAX_REQUEST_LINE = 4096;
    private static final int MAX_HEADER_LINE = 4096;
    private static final int MAX_HEADERS = 32;
    private static final int BUFFER_SIZE = 64 * 1024;

    /** Random-access source. Implementations must wait for verified bytes before returning them. */
    public interface StreamSource extends AutoCloseable {
        long size() throws IOException;
        String mimeType();
        /** Blocks until requested bytes are verified and available; -1 is reserved for EOF. */
        int readAt(long position, byte[] buffer, int offset, int length) throws IOException;
        /** Releases the owning torrent/file session when the player closes. */
        @Override default void close() {}
    }

    private static final class Entry {
        final StreamSource source;
        final String displayName;

        Entry(StreamSource source, String displayName) {
            this.source = source;
            this.displayName = sanitizeFileName(displayName);
        }
    }

    private final String mToken = randomToken();
    private final Map<String, Entry> mEntries = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor mWorkers =
            new ThreadPoolExecutor(
                    2, 2, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(8), runnable -> {
                        Thread thread = new Thread(runnable, "BraveTvStream");
                        thread.setDaemon(true);
                        return thread;
                    });
    private final ServerSocket mServer;
    private final Thread mAcceptThread;
    private volatile boolean mClosed;

    public TvStreamServer() throws IOException {
        mServer = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        mServer.setSoTimeout(1000);
        mAcceptThread = new Thread(this::acceptLoop, "BraveTvStreamAccept");
        mAcceptThread.setDaemon(true);
        mAcceptThread.start();
    }

    /** Registers a file that already exists. Torrent sources should use registerSource instead. */
    public String registerFile(File file) throws IOException {
        File canonical = file.getCanonicalFile();
        if (!canonical.isFile() || !canonical.canRead()) {
            throw new IOException("Stream file is not readable");
        }
        FileChannel channel = new FileInputStream(canonical).getChannel();
        long length = channel.size();
        channel.close();
        return registerSource(
                new FileSource(canonical, length),
                canonical.getName());
    }

    /** Registers a random-access source and returns its unguessable loopback URL. */
    public String registerSource(StreamSource source, String displayName) throws IOException {
        if (mClosed) throw new IOException("Stream server is closed");
        if (source == null || source.size() < 0) throw new IOException("Invalid stream source");
        String id = randomToken();
        mEntries.put(id, new Entry(source, displayName));
        return "http://127.0.0.1:" + mServer.getLocalPort() + "/" + mToken + "/" + id;
    }

    public void unregister(String streamUrl) {
        if (streamUrl == null) return;
        String prefix = "http://127.0.0.1:" + mServer.getLocalPort() + "/" + mToken + "/";
        if (streamUrl.startsWith(prefix)) {
            Entry removed = mEntries.remove(streamUrl.substring(prefix.length()));
            if (removed != null) removed.source.close();
        }
    }

    private void acceptLoop() {
        while (!mClosed) {
            try {
                Socket socket = mServer.accept();
                socket.setSoTimeout(15000);
                try {
                    mWorkers.execute(() -> handle(socket));
                } catch (RuntimeException rejected) {
                    closeQuietly(socket);
                }
            } catch (java.net.SocketTimeoutException ignored) {
                // Re-check the closed flag.
            } catch (IOException failure) {
                if (!mClosed) closeQuietly(null);
            }
        }
    }

    private void handle(Socket socket) {
        try (Socket client = socket;
                InputStream input = new BufferedInputStream(client.getInputStream());
                OutputStream output = new BufferedOutputStream(client.getOutputStream())) {
            String request = readLine(input, MAX_REQUEST_LINE);
            if (request == null) return;
            String[] parts = request.split(" ", 3);
            if (parts.length != 3 || !("GET".equals(parts[0]) || "HEAD".equals(parts[0]))) {
                writeResponse(output, 405, "Method Not Allowed", "Allow: GET, HEAD\r\n", new byte[0]);
                return;
            }
            String path = parts[1];
            String prefix = "/" + mToken + "/";
            if (!path.startsWith(prefix) || path.indexOf('?', 0) >= 0 || path.indexOf('#') >= 0) {
                writeResponse(output, 404, "Not Found", "", new byte[0]);
                return;
            }
            String id = path.substring(prefix.length());
            if (id.isEmpty() || id.indexOf('/') >= 0 || id.indexOf('%') >= 0) {
                writeResponse(output, 404, "Not Found", "", new byte[0]);
                return;
            }

            String rangeHeader = null;
            int headerCount = 0;
            String line;
            while ((line = readLine(input, MAX_HEADER_LINE)) != null && !line.isEmpty()) {
                if (++headerCount > MAX_HEADERS) {
                    writeResponse(output, 431, "Request Header Fields Too Large", "", new byte[0]);
                    return;
                }
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                if ("range".equalsIgnoreCase(line.substring(0, colon).trim())) {
                    if (rangeHeader != null) {
                        writeResponse(output, 416, "Range Not Satisfiable", "", new byte[0]);
                        return;
                    }
                    rangeHeader = line.substring(colon + 1).trim();
                }
            }
            Entry entry = mEntries.get(id);
            if (entry == null) {
                writeResponse(output, 404, "Not Found", "", new byte[0]);
                return;
            }
            long size = entry.source.size();
            if (size < 0) {
                writeResponse(output, 500, "Invalid Stream", "", new byte[0]);
                return;
            }
            long start = 0;
            long end = Math.max(0, size - 1);
            boolean partial = rangeHeader != null;
            if (partial && !parseRange(rangeHeader, size, new long[] {0, 0})) {
                writeResponse(
                        output,
                        416,
                        "Range Not Satisfiable",
                        "Content-Range: bytes */" + size + "\r\n",
                        new byte[0]);
                return;
            }
            if (partial) {
                long[] range = new long[2];
                parseRange(rangeHeader, size, range);
                start = range[0];
                end = range[1];
            }
            long length = size == 0 ? 0 : end - start + 1;
            String mime = safeMime(entry.source.mimeType(), entry.displayName);
            String headers =
                    "Content-Type: " + mime + "\r\n"
                            + "Content-Length: " + length + "\r\n"
                            + "Accept-Ranges: bytes\r\n"
                            + "Cache-Control: no-store\r\n"
                            + "X-Content-Type-Options: nosniff\r\n"
                            + "Content-Disposition: inline; filename=\"" + entry.displayName + "\"\r\n"
                            + (partial
                                    ? "Content-Range: bytes " + start + "-" + end + "/" + size + "\r\n"
                                    : "");
            writeHead(output, partial ? 206 : 200, partial ? "Partial Content" : "OK", headers);
            if ("GET".equals(parts[0]) && length > 0) {
                byte[] buffer = new byte[BUFFER_SIZE];
                long position = start;
                long remaining = length;
                while (remaining > 0) {
                    int wanted = (int) Math.min(buffer.length, remaining);
                    int count = entry.source.readAt(position, buffer, 0, wanted);
                    if (count <= 0 || count > wanted) throw new IOException("Stream source ended early");
                    output.write(buffer, 0, count);
                    position += count;
                    remaining -= count;
                }
                output.flush();
            }
        } catch (IOException ignored) {
            // A client may seek or close while the source is waiting for a verified piece.
        }
    }

    private static boolean parseRange(String header, long size, long[] result) {
        if (size <= 0 || header == null || !header.startsWith("bytes=")
                || header.indexOf(',') >= 0) return false;
        String value = header.substring(6).trim();
        int dash = value.indexOf('-');
        if (dash < 0 || dash != value.lastIndexOf('-')) return false;
        try {
            String first = value.substring(0, dash).trim();
            String last = value.substring(dash + 1).trim();
            long start;
            long end;
            if (first.isEmpty()) {
                long suffix = Long.parseLong(last);
                if (suffix <= 0) return false;
                start = Math.max(0, size - suffix);
                end = size - 1;
            } else {
                start = Long.parseLong(first);
                end = last.isEmpty() ? size - 1 : Long.parseLong(last);
            }
            if (start < 0 || start >= size || end < start) return false;
            result[0] = start;
            result[1] = Math.min(end, size - 1);
            return true;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static String readLine(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int previous = -1;
        while (line.size() <= limit) {
            int value = input.read();
            if (value == -1) return line.size() == 0 ? null : line.toString(StandardCharsets.US_ASCII.name());
            if (previous == '\r' && value == '\n') {
                byte[] bytes = line.toByteArray();
                return new String(bytes, 0, Math.max(0, bytes.length - 1), StandardCharsets.US_ASCII);
            }
            line.write(value);
            previous = value;
        }
        throw new IOException("HTTP line too long");
    }

    private static void writeResponse(
            OutputStream output, int status, String reason, String extraHeaders, byte[] body)
            throws IOException {
        writeHead(
                output,
                status,
                reason,
                "Content-Type: text/plain; charset=utf-8\r\n"
                        + "Content-Length: " + body.length + "\r\n"
                        + extraHeaders);
        output.write(body);
        output.flush();
    }

    private static void writeHead(OutputStream output, int status, String reason, String headers)
            throws IOException {
        output.write(
                ("HTTP/1.1 " + status + " " + reason + "\r\n"
                        + headers
                        + "Connection: close\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
        output.flush();
    }

    private static String safeMime(String mime, String name) {
        if (mime != null && mime.matches("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+")) return mime;
        String guessed = URLConnection.guessContentTypeFromName(name);
        if (guessed != null) return guessed;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mkv")) return "video/x-matroska";
        if (lower.endsWith(".webm")) return "video/webm";
        return "application/octet-stream";
    }

    private static String sanitizeFileName(String name) {
        if (name == null || name.isEmpty()) return "video";
        StringBuilder safe = new StringBuilder();
        for (int i = 0; i < name.length() && safe.length() < 96; i++) {
            char c = name.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_') safe.append(c);
            else safe.append('_');
        }
        return safe.length() == 0 ? "video" : safe.toString();
    }

    private static String randomToken() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        StringBuilder token = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) token.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return token.toString();
    }

    private static void closeQuietly(Socket socket) {
        if (socket == null) return;
        try { socket.close(); } catch (IOException ignored) {}
    }

    @Override
    public void close() {
        if (mClosed) return;
        mClosed = true;
        try { mServer.close(); } catch (IOException ignored) {}
        mWorkers.shutdownNow();
        for (Entry entry : mEntries.values()) entry.source.close();
        mEntries.clear();
        closeQuietly(null);
    }

    private static final class FileSource implements StreamSource {
        private final File mFile;
        private final long mLength;

        FileSource(File file, long length) {
            mFile = file;
            mLength = length;
        }

        @Override public long size() { return mLength; }
        @Override public String mimeType() { return null; }

        @Override
        public int readAt(long position, byte[] buffer, int offset, int length) throws IOException {
            try (FileChannel channel = new FileInputStream(mFile).getChannel()) {
                return channel.read(ByteBuffer.wrap(buffer, offset, length), position);
            }
        }
    }
}

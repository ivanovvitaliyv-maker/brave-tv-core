// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv.torrent;


import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.frostwire.jlibtorrent.AlertListener;
import com.frostwire.jlibtorrent.FileStorage;
import com.frostwire.jlibtorrent.PeerRequest;
import com.frostwire.jlibtorrent.Priority;
import com.frostwire.jlibtorrent.SessionManager;
import com.frostwire.jlibtorrent.TorrentFlags;
import com.frostwire.jlibtorrent.TorrentHandle;
import com.frostwire.jlibtorrent.TorrentInfo;
import com.frostwire.jlibtorrent.TorrentStatus;
import com.frostwire.jlibtorrent.alerts.Alert;
import com.frostwire.jlibtorrent.alerts.AlertType;
import com.frostwire.jlibtorrent.alerts.TorrentAlert;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Single-torrent progressive streaming engine.
 *
 * <p>libtorrent verifies pieces before the loopback HTTP server exposes them. HTTP byte ranges
 * provide random access for Chromium's native HTML5 video pipeline; each requested range is
 * mapped back to a torrent piece and given an immediate deadline, so seeking does not wait for
 * all earlier pieces.
 *
 * <p>The mandatory NetworkGuard is fail-closed. No torrent session starts, and no bytes are served,
 * unless the caller confirms that the device VPN tunnel is connected and protecting this process.
 * The application must also obtain explicit user consent before starting P2P sharing.
 */
public final class TorrentStreamEngine implements AutoCloseable {
    private static final Pattern RANGE_PATTERN = Pattern.compile("bytes=(\\d+)-(\\d*)");
    private static final long PIECE_WAIT_TIMEOUT_MS = 180_000;
    private static final long METADATA_WAIT_TIMEOUT_MS = 60_000;
    private static final int BUFFER_SIZE = 64 * 1024;
    private static final int MAX_REQUEST_LINE_LENGTH = 2048;
    private static final int MAX_HEADER_LINE_LENGTH = 4096;
    private static final int MAX_HEADER_COUNT = 64;

    public interface NetworkGuard {
        boolean isVpnConnectedAndProtectingProcess();
    }

    public enum ErrorCode {
        P2P_CONSENT_REQUIRED,
        VPN_REQUIRED,
        INVALID_MAGNET,
        ENGINE_ERROR,
        STORAGE_ERROR,
        VPN_LOST,
        NO_SUPPORTED_VIDEO,
        STREAM_ERROR,
        SERVER_STOPPED,
        METADATA_TIMEOUT,
        PIECE_TIMEOUT
    }

    public interface Listener {
        void onStatus(Status status);
        void onStreamReady(String url, String title, long sizeBytes);
        void onError(ErrorCode error);
    }

    public static final class Status {
        public final String title;
        public final float progress;
        public final int downloadBytesPerSecond;
        public final int peers;

        Status(String title, float progress, int downloadBytesPerSecond, int peers) {
            this.title = title;
            this.progress = progress;
            this.downloadBytesPerSecond = downloadBytesPerSecond;
            this.peers = peers;
        }
    }

    private final Context mAppContext;
    private final NetworkGuard mNetworkGuard;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mEngineExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService mClientExecutor = Executors.newFixedThreadPool(4);
    private final ScheduledExecutorService mStatusExecutor =
            Executors.newSingleThreadScheduledExecutor();

    private volatile Listener mListener;
    private volatile TorrentHandle mHandle;
    private volatile FileStorage mFileStorage;
    private volatile File mVideoFile;
    private volatile int mVideoFileIndex = -1;
    private volatile String mVideoTitle = "Torrent video";
    private volatile long mVideoSize;
    private volatile String mStreamPath = "/stream";
    private volatile boolean mClosed;
    private volatile boolean mVpnLossReported;
    private volatile boolean mMetadataTimeoutReported;
    private volatile boolean mPieceTimeoutReported;
    private volatile long mStartedAtMs;
    private SessionManager mSession;
    private volatile TorrentInfo mTorrentInfo;
    private AlertListener mAlertListener;
    private ServerSocket mServer;
    private Thread mAcceptThread;

    public TorrentStreamEngine(Context context, NetworkGuard networkGuard) {
        if (networkGuard == null) throw new IllegalArgumentException("NetworkGuard is required");
        mAppContext = context.getApplicationContext();
        mNetworkGuard = networkGuard;
    }

    /**
     * Starts one magnet download after VPN and P2P-sharing consent gates pass.
     * Call this from any thread; callbacks are delivered on the main thread.
     */
    public void start(String magnetUri, boolean userAcceptedP2pSharing, Listener listener) {
        if (listener == null) throw new IllegalArgumentException("Listener is required");
        mListener = listener;
        mEngineExecutor.execute(() -> startInternal(magnetUri, userAcceptedP2pSharing));
    }

    private void startInternal(String magnetUri, boolean userAcceptedP2pSharing) {
        if (mClosed) return;
        if (!userAcceptedP2pSharing) {
            postError(ErrorCode.P2P_CONSENT_REQUIRED);
            return;
        }
        if (!mNetworkGuard.isVpnConnectedAndProtectingProcess()) {
            postError(ErrorCode.VPN_REQUIRED);
            return;
        }
        if (magnetUri == null || !magnetUri.regionMatches(true, 0, "magnet:?", 0, 8)
                || magnetUri.length() > 8192) {
            postError(ErrorCode.INVALID_MAGNET);
            return;
        }

        try {
            File downloadDirectory = new File(mAppContext.getFilesDir(), "tv-torrents");
            if (!downloadDirectory.isDirectory() && !downloadDirectory.mkdirs()) {
                throw new IOException("Unable to create the private torrent storage directory.");
            }

            mSession = new SessionManager();
            mAlertListener = new AlertListener() {
                @Override
                public int[] types() {
                    return new int[] {
                        AlertType.ADD_TORRENT.swig(),
                        AlertType.METADATA_RECEIVED.swig(),
                        AlertType.TORRENT_ERROR.swig(),
                        AlertType.PIECE_FINISHED.swig()
                    };
                }

                @Override
                public void alert(Alert<?> alert) {
                    if (!(alert instanceof TorrentAlert<?>)) return;
                    TorrentHandle handle = ((TorrentAlert<?>) alert).handle();
                    if (handle == null || !handle.isValid()) return;
                    mHandle = handle;
                    if (alert.type() == AlertType.METADATA_RECEIVED) {
                        if (!mMetadataTimeoutReported) {
                            mEngineExecutor.execute(TorrentStreamEngine.this::prepareStream);
                        }
                    } else if (alert.type() == AlertType.PIECE_FINISHED) {
                        publishStatus();
                    } else if (alert.type() == AlertType.TORRENT_ERROR) {
                        postError(ErrorCode.ENGINE_ERROR);
                    }
                }
            };
            mSession.addListener(mAlertListener);
            mSession.start();
            // The session uses libtorrent's piece picker. We do not enable sequential download:
            // range requests drive piece deadlines for both initial playback and later seeks.
            mStartedAtMs = System.currentTimeMillis();
            mSession.download(magnetUri, downloadDirectory, TorrentFlags.AUTO_MANAGED);
            postStatus(new Status("Resolving magnet link", 0f, 0, 0));
            mStatusExecutor.scheduleAtFixedRate(
                    () -> {
                        if (mClosed) return;
                        if (!mNetworkGuard.isVpnConnectedAndProtectingProcess()) {
                            TorrentHandle active = mHandle;
                            if (active != null && active.isValid()) active.pause();
                            if (!mVpnLossReported) {
                                mVpnLossReported = true;
                                postError(ErrorCode.VPN_LOST);
                            }
                        } else if (!mVpnLossReported) {
                            if (mTorrentInfo == null
                                    && !mMetadataTimeoutReported
                                    && System.currentTimeMillis() - mStartedAtMs
                                            >= METADATA_WAIT_TIMEOUT_MS) {
                                mMetadataTimeoutReported = true;
                                TorrentHandle active = mHandle;
                                if (active != null && active.isValid()) active.pause();
                                postError(ErrorCode.METADATA_TIMEOUT);
                            } else {
                                publishStatus();
                            }
                        }
                    },
                    1,
                    1,
                    TimeUnit.SECONDS);
        } catch (RuntimeException exception) {
            postError(ErrorCode.ENGINE_ERROR);
            stopSession();
        } catch (IOException exception) {
            postError(ErrorCode.STORAGE_ERROR);
            stopSession();
        }
    }

    private void prepareStream() {
        if (mClosed || mMetadataTimeoutReported
                || !mNetworkGuard.isVpnConnectedAndProtectingProcess()) {
            postError(ErrorCode.VPN_LOST);
            stopSession();
            return;
        }
        TorrentHandle handle = mHandle;
        if (handle == null || !handle.isValid()) return;
        try {
            mTorrentInfo = handle.torrentFile();
            if (mTorrentInfo == null) return;
            mFileStorage = mTorrentInfo.files();

            int selected = -1;
            long largest = 0;
            for (int i = 0; i < mFileStorage.numFiles(); i++) {
                String name = mFileStorage.fileName(i);
                long size = mFileStorage.fileSize(i);
                if (isVideoFile(name) && size > largest) {
                    selected = i;
                    largest = size;
                }
            }
            if (selected < 0 || largest <= 0) {
                postError(ErrorCode.NO_SUPPORTED_VIDEO);
                return;
            }

            for (int i = 0; i < mFileStorage.numFiles(); i++) {
                handle.filePriority(i, i == selected ? Priority.NORMAL : Priority.IGNORE);
            }

            File root = new File(handle.savePath()).getCanonicalFile();
            File candidate = new File(root, mFileStorage.fileName(selected)).getCanonicalFile();
            String rootPrefix = root.getPath() + File.separator;
            if (!candidate.getPath().startsWith(rootPrefix)) {
                throw new IOException("Torrent file path escaped its private storage directory.");
            }

            mVideoFileIndex = selected;
            mVideoFile = candidate;
            mVideoSize = largest;
            mVideoTitle = candidate.getName();
            startLoopbackServer();
            publishStatus();
            postStreamReady("http://127.0.0.1:" + mServer.getLocalPort() + mStreamPath);
        } catch (IOException | RuntimeException exception) {
            postError(ErrorCode.STREAM_ERROR);
        }
    }

    private void startLoopbackServer() throws IOException {
        byte[] tokenBytes = new byte[16];
        new SecureRandom().nextBytes(tokenBytes);
        StringBuilder token = new StringBuilder(32);
        for (byte value : tokenBytes) token.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        mStreamPath = "/stream/" + token;
        mServer = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        mAcceptThread =
                new Thread(
                        () -> {
                            while (!mClosed && !mServer.isClosed()) {
                                try {
                                    Socket client = mServer.accept();
                                    mClientExecutor.execute(() -> serve(client));
                                } catch (IOException exception) {
                                    if (!mClosed) postError(ErrorCode.SERVER_STOPPED);
                                    return;
                                }
                            }
                        },
                        "BraveTvTorrentHttp");
        mAcceptThread.setDaemon(true);
        mAcceptThread.start();
    }

    private void serve(Socket socket) {
        try (Socket client = socket;
                BufferedReader reader =
                        new BufferedReader(
                                new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
                OutputStream output = client.getOutputStream()) {
            client.setSoTimeout(10_000);
            String requestLine = reader.readLine();
            if (requestLine == null) return;
            if (requestLine.length() > MAX_REQUEST_LINE_LENGTH) {
                writeResponse(output, 414, "URI Too Long", "text/plain", 0, null);
                return;
            }
            String[] request = requestLine.split(" ");
            if (request.length < 2 || !mStreamPath.equals(request[1])) {
                writeResponse(output, 404, "Not Found", "text/plain", 0, null);
                return;
            }
            if (!("GET".equalsIgnoreCase(request[0]) || "HEAD".equalsIgnoreCase(request[0]))) {
                writeResponse(output, 405, "Method Not Allowed", "text/plain", 0, null);
                return;
            }

            String rangeHeader = null;
            String header;
            int headerCount = 0;
            while ((header = reader.readLine()) != null && !header.isEmpty()) {
                if (header.length() > MAX_HEADER_LINE_LENGTH || ++headerCount > MAX_HEADER_COUNT) {
                    writeResponse(output, 431, "Request Header Fields Too Large", "text/plain", 0, null);
                    return;
                }
                int colon = header.indexOf(':');
                if (colon > 0 && "range".equalsIgnoreCase(header.substring(0, colon).trim())) {
                    rangeHeader = header.substring(colon + 1).trim();
                }
            }

            if (!mNetworkGuard.isVpnConnectedAndProtectingProcess()) {
                TorrentHandle handle = mHandle;
                if (handle != null && handle.isValid()) handle.pause();
                writeResponse(output, 503, "VPN Required", "text/plain", 0, null);
                return;
            }

            long start = 0;
            long end = mVideoSize - 1;
            boolean partial = false;
            if (rangeHeader != null) {
                Matcher matcher = RANGE_PATTERN.matcher(rangeHeader);
                if (!matcher.matches()) {
                    writeResponse(
                            output, 416, "Range Not Satisfiable", "text/plain", 0,
                            "bytes */" + mVideoSize);
                    return;
                }
                try {
                    start = Long.parseLong(matcher.group(1));
                    if (!matcher.group(2).isEmpty()) end = Long.parseLong(matcher.group(2));
                } catch (NumberFormatException exception) {
                    writeResponse(
                            output, 416, "Range Not Satisfiable", "text/plain", 0,
                            "bytes */" + mVideoSize);
                    return;
                }
                if (start >= mVideoSize || end < start) {
                    writeResponse(
                            output, 416, "Range Not Satisfiable", "text/plain", 0,
                            "bytes */" + mVideoSize);
                    return;
                }
                end = Math.min(end, mVideoSize - 1);
                partial = true;
            }

            long length = end - start + 1;
            String mime = mimeType(mVideoFile.getName());
            writeResponse(
                    output,
                    partial ? 206 : 200,
                    partial ? "Partial Content" : "OK",
                    mime,
                    length,
                    partial ? "bytes " + start + "-" + end + "/" + mVideoSize : null);
            if ("HEAD".equalsIgnoreCase(request[0])) return;

            try (RandomAccessFile file = new RandomAccessFile(mVideoFile, "r")) {
                byte[] buffer = new byte[BUFFER_SIZE];
                long offset = start;
                long remaining = length;
                while (remaining > 0 && !mClosed) {
                    if (!mNetworkGuard.isVpnConnectedAndProtectingProcess()) {
                        TorrentHandle handle = mHandle;
                        if (handle != null && handle.isValid()) handle.pause();
                        return;
                    }
                    int requested = (int) Math.min(buffer.length, remaining);
                    int readable = awaitVerifiedRange(offset, requested);
                    file.seek(offset);
                    file.readFully(buffer, 0, readable);
                    output.write(buffer, 0, readable);
                    output.flush();
                    offset += readable;
                    remaining -= readable;
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // A client seeking or leaving playback commonly closes the socket mid-response.
        }
    }

    private int awaitVerifiedRange(long offset, int requestedBytes) throws IOException {
        TorrentHandle handle = mHandle;
        FileStorage storage = mFileStorage;
        if (handle == null || !handle.isValid() || storage == null) {
            throw new IOException("Torrent metadata is no longer available.");
        }
        long deadline = System.currentTimeMillis() + PIECE_WAIT_TIMEOUT_MS;
        while (!mClosed) {
            PeerRequest mapped = storage.mapFile(mVideoFileIndex, offset, requestedBytes);
            int piece = mapped.piece();
            int bytes = Math.min(requestedBytes, mapped.length());
            if (bytes <= 0) throw new IOException("Invalid torrent piece mapping.");
            if (handle.havePiece(piece)) {
                handle.resetPieceDeadline(piece);
                return bytes;
            }
            if (mVpnLossReported) {
                throw new IOException("VPN protection was lost; restart the torrent stream.");
            }
            if (!mNetworkGuard.isVpnConnectedAndProtectingProcess()) {
                handle.pause();
                throw new IOException("VPN protection was lost.");
            }
            // An immediate deadline prioritizes the exact piece requested by Chromium's Range
            // request, including requests made after the viewer seeks forward or backward.
            handle.setPieceDeadline(piece, 0);
            if (System.currentTimeMillis() >= deadline) {
                if (!mPieceTimeoutReported) {
                    mPieceTimeoutReported = true;
                    handle.pause();
                    postError(ErrorCode.PIECE_TIMEOUT);
                }
                throw new IOException("Timed out waiting for the requested video piece.");
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("Video request was interrupted.", exception);
            }
        }
        throw new IOException("Torrent stream was closed.");
    }

    private void writeResponse(
            OutputStream output,
            int status,
            String reason,
            String mime,
            long contentLength,
            String contentRange)
            throws IOException {
        StringBuilder headers = new StringBuilder()
                .append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
                .append("Accept-Ranges: bytes\r\n")
                .append("Content-Type: ").append(mime).append("\r\n")
                .append("Content-Length: ").append(contentLength).append("\r\n")
                .append("Cache-Control: no-store\r\n")
                .append("Connection: close\r\n");
        if (contentRange != null) headers.append("Content-Range: ").append(contentRange).append("\r\n");
        headers.append("\r\n");
        output.write(headers.toString().getBytes(StandardCharsets.ISO_8859_1));
        output.flush();
    }

    private void publishStatus() {
        TorrentHandle handle = mHandle;
        if (handle == null || !handle.isValid()) return;
        try {
            TorrentStatus status = handle.status();
            Status value =
                    new Status(
                            mVideoTitle,
                            status.progress(),
                            status.downloadRate(),
                            status.numPeers());
            postStatus(value);
        } catch (RuntimeException ignored) {
        }
    }

    private void postStatus(Status status) {
        Listener listener = mListener;
        if (listener != null) mMain.post(() -> listener.onStatus(status));
    }

    private void postStreamReady(String url) {
        Listener listener = mListener;
        if (listener != null) mMain.post(() -> listener.onStreamReady(url, mVideoTitle, mVideoSize));
    }

    private void postError(ErrorCode error) {
        Listener listener = mListener;
        if (listener != null) mMain.post(() -> listener.onError(error));
    }

    private void stopSession() {
        if (mSession == null) return;
        try {
            if (mAlertListener != null) mSession.removeListener(mAlertListener);
            mSession.stop();
        } catch (RuntimeException ignored) {
        }
        mSession = null;
        mHandle = null;
    }

    private static boolean isVideoFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        // Keep this first browser-native player path to formats Chromium reliably recognizes.
        // Matroska, AVI and MPEG-TS are reserved for the later Media3/ExoPlayer integration.
        return lower.endsWith(".mp4")
                || lower.endsWith(".m4v")
                || lower.endsWith(".webm")
                || lower.endsWith(".ogv");
    }

    private static String mimeType(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".ogv")) return "video/ogg";
        return "video/mp4";
    }

    @Override
    public void close() {
        if (mClosed) return;
        mClosed = true;
        mEngineExecutor.execute(
                () -> {
                    if (mServer != null) {
                        try {
                            mServer.close();
                        } catch (IOException ignored) {
                        }
                    }
                    stopSession();
                    if (mTorrentInfo != null) {
                        try {
                            mTorrentInfo.close();
                        } catch (RuntimeException ignored) {
                        }
                        mTorrentInfo = null;
                    }
                    mStatusExecutor.shutdownNow();
                    mClientExecutor.shutdownNow();
                    mEngineExecutor.shutdown();
                });
    }
}

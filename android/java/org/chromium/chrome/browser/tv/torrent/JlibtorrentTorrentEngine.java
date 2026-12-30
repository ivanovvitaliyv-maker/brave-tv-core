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

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * jlibtorrent backend for the Media3 progressive data-source path.
 *
 * <p>No HTTP server or Chromium HTML5 playback is created here. Metadata is surfaced for an
 * explicit file choice; VerifiedReader reads map file offsets to libtorrent pieces and expose
 * bytes only after libtorrent reports the corresponding piece verified.
 */
public final class JlibtorrentTorrentEngine implements TvTorrentStreamSource.VerifiedReader, TvTorrentStreamSource.PausableReader {
    private static final long METADATA_TIMEOUT_SECONDS = 120;
    private static final long PIECE_TIMEOUT_MILLIS = 180_000;
    private static final long POLL_MILLIS = 100;
    private static final int MAX_MAGNET_LENGTH = 8192;

    /** Must report true only when this app process is routed through the protected VPN tunnel. */
    public interface NetworkGuard {
        boolean isVpnConnectedAndProtectingProcess();
    }

    public interface Listener {
        void onMetadata(List<VideoFile> files);
        void onReady(TvTorrentStreamSource source);
        void onStatus(Status status);
        void onError(String message);
    }

    public static final class VideoFile {
        public final int index;
        public final String name;
        public final long sizeBytes;

        private VideoFile(int index, String name, long sizeBytes) {
            this.index = index;
            this.name = name;
            this.sizeBytes = sizeBytes;
        }
    }

    public static final class Status {
        public final float progress;
        public final int downloadBytesPerSecond;
        public final int peers;
        public final boolean paused;

        private Status(float progress, int rate, int peers, boolean paused) {
            this.progress = progress;
            this.downloadBytesPerSecond = rate;
            this.peers = peers;
            this.paused = paused;
        }
    }

    private final Context mContext;
    private final NetworkGuard mNetworkGuard;
    private final Listener mListener;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mEngine = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService mMonitor = Executors.newSingleThreadScheduledExecutor();
    private final Object mReadLock = new Object();

    private volatile boolean mClosed;
    private volatile boolean mPaused;
    private volatile boolean mVpnBlocked;
    private volatile boolean mStarted;
    private volatile TorrentHandle mHandle;
    private volatile FileStorage mFiles;
    private volatile int mSelectedIndex = -1;
    private volatile long mSelectedSize;
    private volatile FileChannel mFileChannel;
    private volatile File mSelectedFile;

    private SessionManager mSession;
    private TorrentInfo mTorrentInfo;
    private AlertListener mAlerts;
    private List<VideoFile> mVideoFiles = Collections.emptyList();

    public JlibtorrentTorrentEngine(Context context, NetworkGuard networkGuard, Listener listener) {
        if (context == null || networkGuard == null || listener == null) {
            throw new IllegalArgumentException("Context, fail-closed NetworkGuard and Listener are required");
        }
        mContext = context.getApplicationContext();
        mNetworkGuard = networkGuard;
        mListener = listener;
    }

    /** Starts metadata resolution only after the user has explicitly accepted P2P upload. */
    public void start(String magnetUri, boolean userAcceptedP2pSharing) {
        mEngine.execute(() -> startInternal(magnetUri, userAcceptedP2pSharing));
    }

    private void startInternal(String magnetUri, boolean userAcceptedP2pSharing) {
        if (mClosed) return;
        if (mStarted) {
            postError("A torrent session is already active.");
            return;
        }
        if (!userAcceptedP2pSharing) {
            postError("P2P sharing was not approved.");
            return;
        }
        if (!vpnReady()) {
            postError("VPN protection is not active for this app. Torrent traffic was not started.");
            return;
        }
        if (magnetUri == null || magnetUri.length() > MAX_MAGNET_LENGTH
                || !magnetUri.regionMatches(true, 0, "magnet:?", 0, 8)) {
            postError("Invalid or oversized magnet link.");
            return;
        }

        try {
            File directory = new File(mContext.getFilesDir(), "tv-torrents");
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new IOException("Cannot create private torrent storage.");
            }

            mStarted = true;
            mSession = new SessionManager();
            mAlerts = new AlertListener() {
                @Override
                public int[] types() {
                    return new int[] {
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
                        mEngine.execute(JlibtorrentTorrentEngine.this::metadataReady);
                    } else if (alert.type() == AlertType.PIECE_FINISHED) {
                        publishStatus();
                        synchronized (mReadLock) {
                            mReadLock.notifyAll();
                        }
                    } else if (alert.type() == AlertType.TORRENT_ERROR) {
                        postError("The torrent engine reported a transfer error.");
                        try { mEngine.execute(JlibtorrentTorrentEngine.this::stopSession); }
                        catch (java.util.concurrent.RejectedExecutionException ignored) {}
                    }
                }
            };
            mSession.addListener(mAlerts);
            mSession.start();
            // Do not enable sequential mode: Media3 positions drive piece deadlines.
            mSession.download(magnetUri, directory, TorrentFlags.AUTO_MANAGED);
            mMonitor.scheduleAtFixedRate(() -> {
                monitorVpn();
                if (!mVpnBlocked) publishStatus();
            }, 1, 1, TimeUnit.SECONDS);
            mMonitor.schedule(() -> {
                if (!mClosed && mFiles == null) {
                    postError("Timed out resolving torrent metadata.");
                    try { mEngine.execute(this::stopSession); }
                    catch (java.util.concurrent.RejectedExecutionException ignored) {}
                }
            }, METADATA_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (IOException | RuntimeException exception) {
            postError("Unable to start torrent engine: " + safeMessage(exception));
            stopSession();
        }
    }

    private void metadataReady() {
        if (mClosed || !vpnReady()) {
            postError("VPN protection is unavailable; torrent session was stopped.");
            stopSession();
            return;
        }
        TorrentHandle handle = mHandle;
        if (handle == null || !handle.isValid()) return;
        try {
            mTorrentInfo = handle.torrentFile();
            if (mTorrentInfo == null) throw new IOException("Torrent metadata is unavailable.");
            mFiles = mTorrentInfo.files();

            ArrayList<VideoFile> videos = new ArrayList<>();
            for (int i = 0; i < mFiles.numFiles(); i++) {
                String name = mFiles.fileName(i);
                long size = mFiles.fileSize(i);
                if (size > 0 && isVideoFile(name)) videos.add(new VideoFile(i, name, size));
                // No file is downloaded until the user explicitly selects one.
                handle.filePriority(i, Priority.IGNORE);
            }
            if (videos.isEmpty()) {
                postError("No supported video files were found in this torrent.");
                stopSession();
                return;
            }
            mVideoFiles = Collections.unmodifiableList(videos);
            postMetadata(mVideoFiles);
        } catch (RuntimeException | IOException exception) {
            postError("Unable to read torrent metadata: " + safeMessage(exception));
        }
    }

    /** Selects one item from the metadata list; no largest-file or first-file auto-selection. */
    public void selectVideoFile(int fileIndex) {
        mEngine.execute(() -> selectInternal(fileIndex));
    }

    private void selectInternal(int fileIndex) {
        if (mClosed || mFiles == null) return;
        if (!vpnReady()) {
            postError("VPN protection is unavailable; file selection was rejected.");
            return;
        }
        VideoFile selected = null;
        for (VideoFile file : mVideoFiles) {
            if (file.index == fileIndex) selected = file;
        }
        if (selected == null) {
            postError("The selected video file is not part of this torrent.");
            return;
        }
        try {
            TorrentHandle handle = mHandle;
            if (handle == null || !handle.isValid()) throw new IOException("Torrent handle is no longer valid.");
            for (int i = 0; i < mFiles.numFiles(); i++) {
                handle.filePriority(i, i == fileIndex ? Priority.NORMAL : Priority.IGNORE);
            }

            File root = new File(handle.savePath()).getCanonicalFile();
            File target = new File(root, mFiles.fileName(fileIndex)).getCanonicalFile();
            String prefix = root.getPath() + File.separator;
            if (!target.getPath().startsWith(prefix)) {
                throw new IOException("Torrent file path escaped private storage.");
            }
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IOException("Cannot create selected file directory.");
            }
            // libtorrent owns file creation and writes. Do not preallocate or expose sparse zeroes.
            FileChannel previous = mFileChannel;
            mFileChannel = null;
            if (previous != null) previous.close();
            mSelectedFile = target;
            mSelectedIndex = fileIndex;
            mSelectedSize = selected.sizeBytes;
            mPaused = false;
            handle.resume();
            String mime = mimeType(selected.name);
            TvTorrentStreamSource source = new TvTorrentStreamSource(this, mime);
            postReady(source);
            publishStatus();
        } catch (IOException | RuntimeException exception) {
            postError("Unable to prepare selected video: " + safeMessage(exception));
        }
    }

    @Override
    public void pause() {
        mEngine.execute(() -> {
            if (mClosed) return;
            mPaused = true;
            TorrentHandle handle = mHandle;
            if (handle != null && handle.isValid()) handle.pause();
            synchronized (mReadLock) { mReadLock.notifyAll(); }
            publishStatus();
        });
    }

    /** Resume is explicit and is refused until the process is protected by the VPN again. */
    @Override
    public void resume() {
        mEngine.execute(() -> {
            if (mClosed) return;
            if (!vpnReady()) {
                postError("VPN protection is not active; torrent remains paused.");
                return;
            }
            TorrentHandle handle = mHandle;
            if (handle == null || !handle.isValid()) {
                postError("Torrent session is no longer available.");
                return;
            }
            mVpnBlocked = false;
            mPaused = false;
            handle.resume();
            synchronized (mReadLock) { mReadLock.notifyAll(); }
            publishStatus();
        });
    }

    private void monitorVpn() {
        if (mClosed) return;
        if (!vpnReady()) {
            TorrentHandle handle = mHandle;
            if (handle != null && handle.isValid()) handle.pause();
            boolean firstLoss = !mVpnBlocked;
            mVpnBlocked = true;
            synchronized (mReadLock) { mReadLock.notifyAll(); }
            if (firstLoss) postError("VPN protection was lost. Torrent traffic is paused; reconnect and resume.");
        }
    }

    private boolean vpnReady() {
        try {
            return !mClosed && mNetworkGuard.isVpnConnectedAndProtectingProcess();
        } catch (RuntimeException exception) {
            return false;
        }
    }

    @Override
    public long size() throws IOException {
        ensureReadable();
        return mSelectedSize;
    }

    /**
     * Positional, concurrent-safe read. Each request is mapped to a libtorrent piece, prioritized
     * immediately (including seeks), and copied from private storage only after havePiece() is true.
     */
    @Override
    public int readAt(long position, byte[] buffer, int offset, int length) throws IOException {
        if (buffer == null) throw new NullPointerException("buffer");
        if (offset < 0 || length < 0 || offset > buffer.length - length) {
            throw new IndexOutOfBoundsException("Invalid destination range");
        }
        ensureReadable();
        if (position < 0 || position > mSelectedSize) throw new IOException("Invalid file position.");
        if (length == 0) return 0;
        if (position == mSelectedSize) return -1;

        int requested = (int) Math.min((long) length, mSelectedSize - position);
        long deadline = System.currentTimeMillis() + PIECE_TIMEOUT_MILLIS;
        while (true) {
            ensureReadable();
            synchronized (mReadLock) {
                while (mPaused && !mClosed && !mVpnBlocked) {
                    try {
                        mReadLock.wait(POLL_MILLIS);
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new IOException("Torrent read interrupted.", exception);
                    }
                }
            }
            ensureReadable();

            TorrentHandle handle = mHandle;
            FileStorage files = mFiles;
            FileChannel channel = mFileChannel;
            if (handle == null || !handle.isValid() || files == null || channel == null || mSelectedIndex < 0) {
                throw new IOException("Selected torrent file is no longer available.");
            }

            PeerRequest mapped = files.mapFile(mSelectedIndex, position, requested);
            int piece = mapped.piece();
            int bytes = Math.min(requested, mapped.length());
            if (bytes <= 0) throw new IOException("Invalid torrent piece mapping.");
            if (handle.havePiece(piece)) {
                handle.resetPieceDeadline(piece);
                File selectedFile = mSelectedFile;
                if (selectedFile != null && selectedFile.isFile()
                        && selectedFile.length() >= position + bytes) {
                    if (channel == null || !channel.isOpen()) {
                        channel = new RandomAccessFile(selectedFile, "r").getChannel();
                        mFileChannel = channel;
                    }
                    ByteBuffer destination = ByteBuffer.wrap(buffer, offset, bytes);
                    int count = channel.read(destination, position);
                    if (count > 0) return count;
                }
                // Retry until libtorrent's verified piece has reached the selected file on disk.
            } else {
                // A zero deadline promotes this exact piece ahead of sequential background work.
                handle.setPieceDeadline(piece, 0);
            }
            if (System.currentTimeMillis() >= deadline) {
                throw new IOException("Timed out waiting for a verified torrent piece.");
            }
            synchronized (mReadLock) {
                try {
                    mReadLock.wait(POLL_MILLIS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Torrent read interrupted.", exception);
                }
            }
        }
    }

    private void ensureReadable() throws IOException {
        if (mClosed) throw new IOException("Torrent session was cancelled.");
        if (mVpnBlocked || !vpnReady()) {
            throw new IOException("VPN protection is unavailable; torrent reads are blocked.");
        }
        if (mSelectedIndex < 0) throw new IOException("No video file has been selected.");
    }

    private void publishStatus() {
        TorrentHandle handle = mHandle;
        if (handle == null || !handle.isValid() || mClosed) return;
        try {
            TorrentStatus status = handle.status();
            Status value = new Status(status.progress(), status.downloadRate(), status.numPeers(), mPaused);
            mMain.post(() -> { if (!mClosed) mListener.onStatus(value); });
        } catch (RuntimeException ignored) {
        }
    }

    private void postMetadata(List<VideoFile> files) {
        mMain.post(() -> { if (!mClosed) mListener.onMetadata(files); });
    }

    private void postReady(TvTorrentStreamSource source) {
        mMain.post(() -> {
            if (!mClosed) mListener.onReady(source);
            else source.close();
        });
    }

    private void postError(String message) {
        mMain.post(() -> { if (!mClosed) mListener.onError(message); });
    }

    private void stopSession() {
        if (mSession == null) return;
        try {
            if (mAlerts != null) mSession.removeListener(mAlerts);
            mSession.stop();
        } catch (RuntimeException ignored) {
        }
        mSession = null;
        mHandle = null;
        mStarted = false;
    }

    private static boolean isVideoFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".mp4") || lower.endsWith(".m4v") || lower.endsWith(".mkv")
                || lower.endsWith(".webm") || lower.endsWith(".mov") || lower.endsWith(".avi")
                || lower.endsWith(".ogv") || lower.endsWith(".mpg") || lower.endsWith(".mpeg")
                || lower.endsWith(".ts");
    }

    private static String mimeType(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mkv")) return "video/x-matroska";
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".mov")) return "video/quicktime";
        if (lower.endsWith(".avi")) return "video/x-msvideo";
        if (lower.endsWith(".ogv")) return "video/ogg";
        if (lower.endsWith(".ts")) return "video/mp2t";
        return "video/mp4";
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.trim().isEmpty()
                ? throwable.getClass().getSimpleName() : message;
    }

    /** Cancels metadata waits, piece waits, and the native session; safe to call more than once. */
    @Override
    public void close() {
        if (mClosed) return;
        mClosed = true;
        synchronized (mReadLock) { mReadLock.notifyAll(); }
        mMonitor.shutdownNow();
        mEngine.execute(() -> {
            try {
                FileChannel channel = mFileChannel;
                mFileChannel = null;
                if (channel != null) channel.close();
                mSelectedFile = null;
            } catch (IOException ignored) {
            }
            stopSession();
            if (mTorrentInfo != null) {
                try { mTorrentInfo.close(); } catch (RuntimeException ignored) {}
                mTorrentInfo = null;
            }
            mEngine.shutdown();
        });
    }
}

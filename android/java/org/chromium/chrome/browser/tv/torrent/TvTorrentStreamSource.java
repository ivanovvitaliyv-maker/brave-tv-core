// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv.torrent;

import org.chromium.chrome.browser.tv.TvStreamServer;

import java.io.IOException;

/**
 * Adapts a torrent engine's verified random-access reader to the Media3 stream contract.
 *
 * <p>This class deliberately contains no player, HTTP server, tracker, or VPN implementation.
 * The torrent backend owns piece scheduling and verification; Media3 reaches it through
 * TvTorrentDataSource -> TvStreamServer.StreamSource.
 */
public final class TvTorrentStreamSource implements TvStreamServer.StreamSource {
    /**
     * Backend contract. readAt must return only bytes from fully verified pieces.
     *
     * <p>Implementations must support concurrent positional reads. close must unblock any
     * outstanding readAt call (for example by cancelling the pending piece wait).
     */
    public interface VerifiedReader extends AutoCloseable {
        long size() throws IOException;
        int readAt(long position, byte[] buffer, int offset, int length) throws IOException;
        @Override void close() throws IOException;
    }

    /** Optional transport lifecycle contract used by Media3 play/pause and Activity lifecycle. */
    public interface PausableReader {
        void pause();
        void resume();
    }

    private final VerifiedReader mReader;
    private final long mSize;
    private final String mMimeType;
    private volatile boolean mClosed;

    public TvTorrentStreamSource(VerifiedReader reader, String mimeType) throws IOException {
        if (reader == null) throw new IllegalArgumentException("VerifiedReader is required");
        long size = reader.size();
        if (size <= 0L) throw new IOException("Selected torrent file has no readable content");
        mReader = reader;
        mSize = size;
        mMimeType = mimeType;
    }

    @Override
    public long size() {
        return mSize;
    }

    @Override
    public String mimeType() {
        return mMimeType;
    }

    @Override
    public int readAt(long position, byte[] buffer, int offset, int length) throws IOException {
        if (mClosed) throw new IOException("Torrent stream is closed");
        if (buffer == null) throw new NullPointerException("buffer");
        if (offset < 0 || length < 0 || offset > buffer.length - length) {
            throw new IndexOutOfBoundsException("Invalid destination range");
        }
        if (position < 0L || position > mSize) throw new IOException("Invalid torrent file position");
        if (length == 0) return 0;
        if (position == mSize) return -1;

        int requested = (int) Math.min((long) length, mSize - position);
        int count = mReader.readAt(position, buffer, offset, requested);
        if (mClosed) throw new IOException("Torrent stream was cancelled");
        if (count <= 0 || count > requested) {
            throw new IOException("Verified torrent reader returned an invalid read length");
        }
        return count;
    }

    public void pause() {
        if (!mClosed && mReader instanceof PausableReader) ((PausableReader) mReader).pause();
    }

    public void resume() {
        if (!mClosed && mReader instanceof PausableReader) ((PausableReader) mReader).resume();
    }

    @Override
    public void close() {
        if (mClosed) return;
        mClosed = true;
        try {
            mReader.close();
        } catch (IOException ignored) {
            // Closing the player is best-effort; cancellation state is already visible to readers.
        }
    }
}

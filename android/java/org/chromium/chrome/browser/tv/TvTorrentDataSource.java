// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;

import java.io.EOFException;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Media3 progressive DataSource backed by a torrent engine's verified random-access file.
 *
 * <p>Each open starts at DataSpec.position, so Media3 seeking maps to random-access piece reads.
 * Implementations of StreamSource.readAt() must block until the requested range is verified,
 * must be safe for concurrent calls, and must return -1 only at the real end of the selected file.
 */
public final class TvTorrentDataSource implements DataSource {
    private final TvStreamServer.StreamSource mSource;
    private Uri mUri;
    private long mPosition;
    private long mRemaining;
    private boolean mOpened;

    public TvTorrentDataSource(TvStreamServer.StreamSource source) {
        if (source == null) throw new IllegalArgumentException("A torrent stream source is required");
        mSource = source;
    }

    @Override
    public long open(DataSpec dataSpec) throws IOException {
        if (mOpened) throw new IOException("Torrent data source is already open");
        long size = mSource.size();
        if (size < 0L || dataSpec.position < 0L || dataSpec.position > size) {
            throw new EOFException("Invalid torrent file range");
        }
        mUri = dataSpec.uri;
        mPosition = dataSpec.position;
        long available = size - dataSpec.position;
        mRemaining = dataSpec.length == C.LENGTH_UNSET
                ? available : Math.min(dataSpec.length, available);
        mOpened = true;
        return mRemaining;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        if (!mOpened) throw new IOException("Torrent data source is not open");
        if (length == 0) return 0;
        if (mRemaining == 0L) return C.RESULT_END_OF_INPUT;
        int requested = (int) Math.min((long) length, mRemaining);
        int count = mSource.readAt(mPosition, buffer, offset, requested);
        if (count < 0) throw new EOFException("Torrent source ended before the selected file range");
        if (count == 0 || count > requested) {
            throw new IOException("Torrent source returned an invalid read length");
        }
        mPosition += count;
        mRemaining -= count;
        return count;
    }

    @Override
    public Uri getUri() {
        return mUri;
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return Collections.emptyMap();
    }

    @Override
    public void addTransferListener(TransferListener transferListener) {
        // The player does not expose per-piece transfer callbacks in its UI.
    }

    @Override
    public void close() {
        mOpened = false;
        mUri = null;
        mPosition = 0L;
        mRemaining = 0L;
    }

    public static final class Factory implements DataSource.Factory {
        private final TvStreamServer.StreamSource mSource;

        public Factory(TvStreamServer.StreamSource source) {
            if (source == null) throw new IllegalArgumentException("A torrent stream source is required");
            mSource = source;
        }

        @Override
        public DataSource createDataSource() {
            return new TvTorrentDataSource(mSource);
        }
    }
}

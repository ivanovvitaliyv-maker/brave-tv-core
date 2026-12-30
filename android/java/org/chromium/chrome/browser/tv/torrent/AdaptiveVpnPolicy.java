// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv.torrent;

/**
 * One-way adaptive VPN policy for an active torrent playback session.
 *
 * <p>Playback starts first. If a tunnel is active, the controller requests that it be brought
 * down. Download throughput is then sampled once per second. Three consecutive samples below
 * 50 KiB/s request that the tunnel be brought up. Once requested, the policy never switches it
 * back off during the same playback session.
 *
 * <p>This class deliberately has no Android, UI, provider, or networking dependencies so the
 * transition policy can be tested on the host JVM.
 */
public final class AdaptiveVpnPolicy {
    public static final long LOW_SPEED_THRESHOLD_BYTES_PER_SECOND = 50L * 1024L;
    public static final int LOW_SPEED_SAMPLES_REQUIRED = 3;

    public enum Action {
        NONE,
        DISCONNECT_VPN,
        CONNECT_VPN
    }

    private boolean mPlaybackStarted;
    private boolean mConnectRequested;
    private boolean mStopped;
    private int mConsecutiveLowSamples;

    /** Called only after Media3 reports that playback has actually begun. */
    public synchronized Action onPlaybackStarted(boolean vpnCurrentlyActive) {
        if (mStopped || mPlaybackStarted) return Action.NONE;
        mPlaybackStarted = true;
        if (vpnCurrentlyActive) return Action.DISCONNECT_VPN;
        return Action.NONE;
    }

    /** Called with the latest torrent download rate, in bytes per second. */
    public synchronized Action onDownloadRate(long bytesPerSecond) {
        if (mStopped || !mPlaybackStarted || mConnectRequested) return Action.NONE;
        if (bytesPerSecond < 0L) return Action.NONE;
        if (bytesPerSecond < LOW_SPEED_THRESHOLD_BYTES_PER_SECOND) {
            mConsecutiveLowSamples++;
            if (mConsecutiveLowSamples >= LOW_SPEED_SAMPLES_REQUIRED) {
                mConnectRequested = true;
                return Action.CONNECT_VPN;
            }
        } else {
            mConsecutiveLowSamples = 0;
        }
        return Action.NONE;
    }

    /** Marks the playback session finished; no further automatic transitions are permitted. */
    public synchronized void stop() {
        mStopped = true;
        mConsecutiveLowSamples = 0;
    }

    public synchronized boolean isConnectRequested() {
        return mConnectRequested;
    }

    public synchronized boolean isPlaybackStarted() {
        return mPlaybackStarted;
    }
}

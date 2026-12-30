// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv.torrent;

/**
 * Playback-scoped VPN policy.
 *
 * <p>As soon as torrent playback buffering begins, request VPN disconnection if a VPN is active.
 * Keep the VPN off for the entire buffering, playback, and download session. Restore the
 * pre-session VPN state only after the session has fully ended.
 *
 * <p>This policy is deliberately independent of Android and of any VPN provider. It expresses
 * desired transitions; a provider adapter must report whether it can actually perform them.
 */
public final class AdaptiveVpnPolicy {
    public enum Action {
        NONE,
        DISCONNECT_VPN,
        RESTORE_PREVIOUS_VPN
    }

    private boolean mBufferingStarted;
    private boolean mRestoreVpnAfterSession;
    private boolean mSessionEnded;

    /** Called at the first buffering event for the selected torrent video. */
    public synchronized Action onBufferingStarted(boolean vpnCurrentlyActive) {
        if (mSessionEnded || mBufferingStarted) return Action.NONE;
        mBufferingStarted = true;
        mRestoreVpnAfterSession = vpnCurrentlyActive;
        return vpnCurrentlyActive ? Action.DISCONNECT_VPN : Action.NONE;
    }

    /** Called only when playback and its associated torrent download are both finished. */
    public synchronized Action onSessionEnded() {
        if (!mBufferingStarted || mSessionEnded) return Action.NONE;
        mSessionEnded = true;
        return mRestoreVpnAfterSession ? Action.RESTORE_PREVIOUS_VPN : Action.NONE;
    }

    public synchronized boolean isBufferingStarted() {
        return mBufferingStarted;
    }

    public synchronized boolean shouldKeepVpnOff() {
        return mBufferingStarted && !mSessionEnded;
    }
}

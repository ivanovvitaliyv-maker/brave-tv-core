// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import org.chromium.chrome.R;
import org.chromium.chrome.browser.app.BraveActivity;
import org.chromium.chrome.browser.tab.Tab;
import org.chromium.chrome.browser.tab.TabHidingType;
import org.chromium.chrome.browser.tab.TabObserver;
import org.chromium.chrome.browser.tv.presentation.TvPresentation;
import org.chromium.content_public.browser.MediaSession;
import org.chromium.content_public.browser.MediaSessionObserver;
import org.chromium.content_public.browser.NavigationHandle;
import org.chromium.content_public.browser.WebContents;
import org.chromium.media_session.mojom.MediaSession.SuspendType;
import org.chromium.media_session.mojom.MediaSessionAction;
import org.chromium.services.media_session.MediaMetadata;
import org.chromium.services.media_session.MediaPosition;

import java.util.Set;

/** Native playback actions scoped to the tab that opened the panel. */
final class TvMediaPanel {
    private final BraveActivity mActivity;
    private final Tab mTab;
    private final WebContents mWebContents;
    private final @Nullable MediaSession mSession;
    private final @Nullable MediaSessionObserver mObserver;
    private final TvBrowserPanel mPanel;
    private final Runnable mOnClose;
    private final TvPresentation.Description mTrackInfo;
    private final TvPresentation.Description mPositionInfo;
    private final TvPresentation.Action mPlayPause;
    private final TvPresentation.Action mBackward;
    private final TvPresentation.Action mForward;
    private final TvPresentation.Action mSeekSettings;
    private final TvPresentation.Action mControls;
    private final SharedPreferences mPreferences;
    private int mSeekSeconds;
    private @Nullable AlertDialog mDialog;
    private @Nullable AlertDialog mSeekDialog;
    private Set<Integer> mActions = Set.of();
    private boolean mControllable;
    private boolean mSuspended;
    private boolean mDestroyed;
    private final TabObserver mTabObserver =
            new TabObserver() {
                @Override
                public void onHidden(Tab tab, @TabHidingType int type) {
                    destroy();
                }

                @Override
                public void onDestroyed(Tab tab) {
                    destroy();
                }

                @Override
                public void onContentChanged(Tab tab) {
                    destroy();
                }

                @Override
                public void onDidFinishNavigationInPrimaryMainFrame(
                        Tab tab, NavigationHandle navigation) {
                    if (navigation.hasCommitted() && !navigation.isSameDocument()) destroy();
                }
            };

    TvMediaPanel(BraveActivity activity, Tab tab, WebContents contents, Runnable onClose) {
        mActivity = activity;
        mTab = tab;
        mWebContents = contents;
        mOnClose = onClose;
        mPreferences = activity.getSharedPreferences("brave_tv_media", Context.MODE_PRIVATE);
        mSeekSeconds = TvMediaSeekSettings.normalize(
                mPreferences.getInt("seek_interval_seconds", TvMediaSeekSettings.DEFAULT_SECONDS));
        mSession = MediaSession.fromWebContents(contents);
        mControllable = mSession != null && mSession.isControllable();
        mPanel =
                new TvBrowserPanel(
                        activity,
                        activity.getString(R.string.brave_tv_playback),
                        activity.getString(R.string.brave_tv_playback_description),
                        R.string.brave_tv_play);
        mTrackInfo = mPanel.addDescription("Web media", true);
        mPositionInfo = mPanel.addDescription("Position unavailable", false);
        mPlayPause = mPanel.addAction(R.string.brave_tv_play, mControllable, this::togglePlayback);
        mBackward = mPanel.addAction(R.string.brave_tv_seek_backward, false, () -> seek(-TvMediaSeekSettings.toMillis(mSeekSeconds)));
        mForward = mPanel.addAction(R.string.brave_tv_seek_forward, false, () -> seek(TvMediaSeekSettings.toMillis(mSeekSeconds)));
        mSeekSettings = mPanel.addItem(
                TvMediaSeekSettings.label(mSeekSeconds), 0, this::showSeekIntervalDialog);
        updateSeekLabels();
        mControls = mPanel.addAction(R.string.brave_tv_controls, true, onClose);
        // Registration immediately replays cached state, so build the buttons first.
        mObserver =
                mSession == null
                        ? null
                        : new MediaSessionObserver(mSession) {
                            @Override
                            public void mediaSessionStateChanged(
                                    boolean controllable, boolean suspended) {
                                mControllable = controllable;
                                mSuspended = suspended;
                                updateButtons();
                            }

                            @Override
                            public void mediaSessionMetadataChanged(@Nullable MediaMetadata metadata) {
                                if (!isUsable()) return;
                                mTrackInfo.setText(
                                        TvMediaStatus.formatMetadata(
                                                metadata == null ? null : metadata.getTitle(),
                                                metadata == null ? null : metadata.getArtist(),
                                                metadata == null ? null : metadata.getAlbum(),
                                                metadata == null ? null : metadata.getSourceTitle()));
                            }

                            @Override
                            public void mediaSessionPositionChanged(@Nullable MediaPosition position) {
                                if (!isUsable()) return;
                                mPositionInfo.setText(
                                        position == null
                                                ? "Position unavailable"
                                                : TvMediaStatus.formatPosition(
                                                        position.getDuration(),
                                                        position.getPosition(),
                                                        position.getPlaybackRate(),
                                                        position.getLastUpdatedTime(),
                                                        SystemClock.elapsedRealtime()));
                            }

                            @Override
                            public void mediaSessionActionsChanged(Set<Integer> actions) {
                                mActions = Set.copyOf(actions);
                                updateButtons();
                            }

                            @Override
                            public void mediaSessionDestroyed() {
                                destroy();
                            }
                        };
        tab.addObserver(mTabObserver);
    }

    private boolean isUsable() {
        return !mDestroyed
                && !mActivity.isFinishing()
                && !mActivity.isDestroyed()
                && !mTab.isDestroyed()
                && mActivity.getActivityTab() == mTab
                && mTab.getWebContents() == mWebContents
                && !mWebContents.isDestroyed();
    }

    void show() {
        if (isUsable()) mDialog = mPanel.show(mOnClose);
    }

    void destroy() {
        if (mDestroyed) return;
        mDestroyed = true;
        if (mObserver != null) mObserver.stopObserving();
        mTab.removeObserver(mTabObserver);
        if (mDialog != null) mDialog.dismiss();
        if (mSeekDialog != null) mSeekDialog.dismiss();
        mDialog = null;
        mSeekDialog = null;
    }

    private void updateSeekLabels() {
        mBackward.setLabel("Back " + mSeekSeconds + "s");
        mForward.setLabel("Forward " + mSeekSeconds + "s");
        mSeekSettings.setLabel(TvMediaSeekSettings.label(mSeekSeconds));
    }

    private void showSeekIntervalDialog() {
        if (!isUsable()) return;
        TvBrowserPanel choices =
                new TvBrowserPanel(
                        mActivity, "Seek interval", "Choose a skip length", 0);
        for (int seconds : new int[] {10, 30, 60}) {
            String label = seconds + " seconds" + (seconds == mSeekSeconds ? " · Selected" : "");
            choices.addItem(
                    label,
                    seconds,
                    () -> {
                        mSeekSeconds = seconds;
                        mPreferences.edit().putInt("seek_interval_seconds", mSeekSeconds).apply();
                        updateSeekLabels();
                        if (mSeekDialog != null) mSeekDialog.dismiss();
                        mSeekDialog = null;
                    });
        }
        mSeekDialog =
                choices.show(
                        () -> {
                            if (mSeekDialog != null) mSeekDialog.dismiss();
                            mSeekDialog = null;
                        });
    }

    private boolean canSeek(int action) {
        return mControllable && mActions.contains(action);
    }

    private void updateButtons() {
        if (!isUsable()) return;
        mPlayPause.setLabel(
                mActivity.getString(mSuspended ? R.string.brave_tv_play : R.string.brave_tv_pause));
        setEnabled(mPlayPause, mControllable);
        setEnabled(mBackward, canSeek(MediaSessionAction.SEEK_BACKWARD));
        setEnabled(mForward, canSeek(MediaSessionAction.SEEK_FORWARD));
    }

    private void setEnabled(TvPresentation.Action button, boolean enabled) {
        boolean moveFocus = button.hasFocus() && !enabled;
        button.setEnabled(enabled);
        if (moveFocus) mControls.requestFocus();
    }

    private void togglePlayback() {
        if (!isUsable() || !mControllable || mSession == null) return;
        if (mSuspended) {
            mSession.resume(SuspendType.UI);
        } else {
            mSession.suspend(SuspendType.UI);
        }
    }

    private void seek(long millis) {
        int action =
                millis < 0 ? MediaSessionAction.SEEK_BACKWARD : MediaSessionAction.SEEK_FORWARD;
        if (isUsable() && canSeek(action) && mSession != null) mSession.seek(millis);
    }
}

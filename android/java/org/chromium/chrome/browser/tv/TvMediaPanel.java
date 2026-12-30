// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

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
    private final TvPresentation.Action mSeekInterval;
    private @Nullable TvPresentation.Action mStopTorrent;
    private final TvPresentation.Action mControls;
    private @Nullable AlertDialog mDialog;
    private Set<Integer> mActions = Set.of();
    private boolean mControllable;
    private boolean mSuspended;
    private String mPositionLabel;
    private String mTorrentStatus = "";
    private int mSeekIntervalSeconds;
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

    TvMediaPanel(
            BraveActivity activity,
            Tab tab,
            WebContents contents,
            String torrentStatus,
            Runnable onStopTorrent,
            Runnable onClose) {
        mActivity = activity;
        mTab = tab;
        mWebContents = contents;
        mOnClose = onClose;
        mTorrentStatus = torrentStatus == null ? "" : torrentStatus;
        mPositionLabel = activity.getString(R.string.brave_tv_media_position_unavailable);
        SharedPreferences preferences =
                activity.getSharedPreferences("brave_tv_media", android.content.Context.MODE_PRIVATE);
        mSeekIntervalSeconds =
                TvMediaSeekInterval.normalize(
                        preferences.getInt("seek_interval_seconds", TvMediaSeekInterval.DEFAULT_SECONDS));
        mSession = MediaSession.fromWebContents(contents);
        mControllable = mSession != null && mSession.isControllable();
        mPanel =
                new TvBrowserPanel(
                        activity,
                        activity.getString(R.string.brave_tv_playback),
                        activity.getString(R.string.brave_tv_playback_description),
                        R.string.brave_tv_play);
        mTrackInfo = mPanel.addDescription(activity.getString(R.string.brave_tv_media_web_media), true);
        mPositionInfo = mPanel.addDescription(activity.getString(R.string.brave_tv_media_position_unavailable), false);
        mPlayPause = mPanel.addAction(R.string.brave_tv_play, mControllable, this::togglePlayback);
        mBackward = mPanel.addAction(
                R.string.brave_tv_seek_backward, false,
                () -> seek(-TvMediaSeekInterval.toMillis(mSeekIntervalSeconds)));
        mForward = mPanel.addAction(
                R.string.brave_tv_seek_forward, false,
                () -> seek(TvMediaSeekInterval.toMillis(mSeekIntervalSeconds)));
        mSeekInterval =
                mPanel.addItem(
                        seekIntervalLabel(mSeekIntervalSeconds), 1001, this::showSeekPicker);
        mStopTorrent =
                mTorrentStatus.isEmpty()
                        ? null
                        : mPanel.addItem(mActivity.getString(R.string.brave_tv_media_stop_torrent), 1002, onStopTorrent);
        mControls = mPanel.addAction(R.string.brave_tv_controls, true, onClose);
        updatePositionLabel();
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
                                                metadata == null ? null : metadata.getSourceTitle(),
                                                mActivity.getString(R.string.brave_tv_media_web_media)));
                            }

                            @Override
                            public void mediaSessionPositionChanged(@Nullable MediaPosition position) {
                                if (!isUsable()) return;
                                mPositionLabel =
                                        position == null
                                                ? mActivity.getString(R.string.brave_tv_media_position_unavailable)
                                                : TvMediaStatus.formatPosition(
                                                        position.getDuration(),
                                                        position.getPosition(),
                                                        position.getPlaybackRate(),
                                                        position.getLastUpdatedTime(),
                                                        SystemClock.elapsedRealtime(),
                                                        mActivity.getString(R.string.brave_tv_media_live));
                                updatePositionLabel();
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
        mDialog = null;
    }

    /** Adds live torrent download status to the same compact playback readout. */
    public void setTorrentStatus(String status) {
        if (!isUsable()) return;
        mTorrentStatus = status == null ? "" : status;
        if (mStopTorrent != null) mStopTorrent.setEnabled(!mTorrentStatus.isEmpty());
        updatePositionLabel();
    }

    private void updatePositionLabel() {
        String label = mPositionLabel;
        if (!mTorrentStatus.isEmpty()) label += " · " + mTorrentStatus;
        mPositionInfo.setText(label);
    }

    private String seekIntervalLabel(int seconds) {
        return mActivity.getString(R.string.brave_tv_media_seek_interval, seconds);
    }

    private String seekOptionLabel(int seconds) {
        String label = mActivity.getString(R.string.brave_tv_media_seek_seconds, seconds);
        return (seconds == mSeekIntervalSeconds ? "✓  " : "") + label;
    }

    private void showSeekPicker() {
        if (!isUsable()) return;
        if (mDialog != null) {
            mDialog.dismiss();
            mDialog = null;
        }
        TvBrowserPanel picker =
                new TvBrowserPanel(
                        mActivity,
                        mActivity.getString(R.string.brave_tv_media_seek_interval_title),
                        mActivity.getString(R.string.brave_tv_media_seek_interval_description),
                        R.string.brave_tv_play);
        for (int seconds : TvMediaSeekInterval.OPTIONS_SECONDS) {
            picker.addItem(seekOptionLabel(seconds), seconds, () -> setSeekInterval(seconds));
        }
        mDialog = picker.show(this::show);
    }

    private void setSeekInterval(int seconds) {
        if (!isUsable()) return;
        mSeekIntervalSeconds = TvMediaSeekInterval.normalize(seconds);
        mActivity.getSharedPreferences(
                        "brave_tv_media", android.content.Context.MODE_PRIVATE)
                .edit()
                .putInt("seek_interval_seconds", mSeekIntervalSeconds)
                .apply();
        mSeekInterval.setLabel(seekIntervalLabel(mSeekIntervalSeconds));
        if (mDialog != null) {
            mDialog.dismiss();
            mDialog = null;
        }
        show();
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

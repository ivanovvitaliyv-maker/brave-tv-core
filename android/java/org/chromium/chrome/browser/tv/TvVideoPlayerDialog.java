// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.TextureView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.analytics.AnalyticsListener;

import org.chromium.chrome.browser.app.BraveActivity;
import org.chromium.chrome.browser.tv.torrent.TvTorrentStreamSource;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dedicated in-app TV movie player. It deliberately does not launch an external/system player.
 *
 * <p>Media3 owns decoding, buffering, seeking and embedded/external text tracks. A caller may
 * supply a local file URI or the tokenized loopback URL returned by TvStreamServer. The poster
 * remains a separate layer and is never applied to the video texture.
 */
public final class TvVideoPlayerDialog implements AutoCloseable {
    private static final long REBUFFER_DEBOUNCE_MS = TvVideoPlayerPolicy.REBUFFER_DEBOUNCE_MS;
    private static final long CONTROLS_TIMEOUT_MS = TvVideoPlayerPolicy.CONTROLS_TIMEOUT_MS;
    private static final int BACKGROUND = 0xFF080C11;
    private static final int ACCENT = 0xFF9FE8C3;
    private static final String PREFS = "brave_tv_media";
    private static final String SEEK_KEY = "seek_interval_seconds";

    private final BraveActivity mActivity;
    private final Uri mMediaUri;
    private final @Nullable File mMediaFile;
    private final String mTitle;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mArtworkExecutor = Executors.newSingleThreadExecutor();
    private final Dialog mDialog;
    private final FrameLayout mRoot;
    private final TvKenBurnsPosterView mPoster;
    private final VideoTextureView mVideo;
    private final ProgressBar mSpinner;
    private final LinearLayout mControls;
    private final TextView mTitleView;
    private final TextView mErrorView;
    private final TvBufferIndicatorView mBufferIndicator;
    private final Button mPlayPause;
    private final Button mBack;
    private final Button mRewind;
    private final Button mForward;
    private final Button mSubtitles;
    private final Button mSeekSetting;
    private ExoPlayer mPlayer;
    private @Nullable TvStreamServer.StreamSource mTorrentSource;
    private boolean mHasStartedPlayback;
    private boolean mPreparedOnce;
    private boolean mHasRenderedVideoFrame;
    private boolean mSubtitlesEnabled = true;
    private boolean mClosed;
    private boolean mResumeAfterLifecycleStart;
    private int mSeekSeconds;
    private @Nullable AlertDialog mSeekDialog;
    private final LifecycleEventObserver mLifecycleObserver =
            (source, event) -> {
                if (event == Lifecycle.Event.ON_STOP && mPlayer != null) {
                    mResumeAfterLifecycleStart = mPlayer.isPlaying();
                    pauseTorrentSource();
                    mPlayer.pause();
                } else if (event == Lifecycle.Event.ON_START
                        && mResumeAfterLifecycleStart && mPlayer != null) {
                    mResumeAfterLifecycleStart = false;
                    resumeTorrentSource();
                    mPlayer.play();
                } else if (event == Lifecycle.Event.ON_DESTROY) {
                    dismissPlayer();
                }
            };

    private final Runnable mShowSpinner =
            () -> {
                if (!mClosed) mSpinner.setVisibility(View.VISIBLE);
            };
    private final Runnable mHideControls =
            () -> {
                if (!mClosed && mPlayer != null && mPlayer.isPlaying()) {
                    mControls.setVisibility(View.GONE);
                    mRoot.requestFocus();
                }
            };
    private final Runnable mBufferMonitor =
            new Runnable() {
                @Override
                public void run() {
                    if (mClosed || mPlayer == null) return;
                    updateBufferState();
                    if (!mClosed) mHandler.postDelayed(this, TvStreamBufferPolicy.POLL_INTERVAL_MS);
                }
            };

    private TvVideoPlayerDialog(
            BraveActivity activity, Uri mediaUri, @Nullable File mediaFile, String title) {
        mActivity = activity;
        mMediaUri = mediaUri;
        mMediaFile = mediaFile;
        mTitle = title == null || title.trim().isEmpty() ? "Now playing" : title.trim();
        mSeekSeconds = TvMediaSeekSettings.normalize(
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .getInt(SEEK_KEY, TvMediaSeekSettings.DEFAULT_SECONDS));

        mDialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        mRoot = new FrameLayout(activity);
        mRoot.setBackgroundColor(BACKGROUND);
        mRoot.setFocusable(true);
        mRoot.setFocusableInTouchMode(true);

        mPoster = new TvKenBurnsPosterView(activity);
        mPoster.setBackgroundColor(BACKGROUND);
        mRoot.addView(mPoster, match());

        mVideo = new VideoTextureView(activity);
        mVideo.setOpaque(false);
        mVideo.setAlpha(0f);
        FrameLayout.LayoutParams videoParams =
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER);
        mRoot.addView(mVideo, videoParams);

        mSpinner = new ProgressBar(activity, null, android.R.attr.progressBarStyleSmall);
        mSpinner.setIndeterminate(true);
        mSpinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        FrameLayout.LayoutParams spinnerParams =
                new FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER);
        mRoot.addView(mSpinner, spinnerParams);

        mBufferIndicator = new TvBufferIndicatorView(activity);
        mBufferIndicator.setVisibility(View.GONE);
        FrameLayout.LayoutParams bufferParams =
                new FrameLayout.LayoutParams(dp(28), dp(34), Gravity.BOTTOM | Gravity.END);
        bufferParams.rightMargin = dp(26);
        bufferParams.bottomMargin = dp(26);
        mRoot.addView(mBufferIndicator, bufferParams);

        mTitleView = new TextView(activity);
        mTitleView.setText(mTitle);
        mTitleView.setTextColor(Color.WHITE);
        mTitleView.setTextSize(18);
        mTitleView.setMaxLines(1);
        mTitleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mTitleView.setPadding(dp(24), dp(18), dp(24), dp(18));
        FrameLayout.LayoutParams titleParams =
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP | Gravity.START);
        mRoot.addView(mTitleView, titleParams);

        mErrorView = new TextView(activity);
        mErrorView.setTextColor(Color.WHITE);
        mErrorView.setTextSize(18);
        mErrorView.setGravity(Gravity.CENTER);
        mErrorView.setText("Unable to play this video");
        mErrorView.setVisibility(View.GONE);
        mRoot.addView(mErrorView, match());

        mControls = new LinearLayout(activity);
        mControls.setOrientation(LinearLayout.HORIZONTAL);
        mControls.setGravity(Gravity.CENTER);
        mControls.setPadding(dp(14), dp(10), dp(14), dp(10));
        mControls.setBackground(background(0xCC101820, dp(18)));
        FrameLayout.LayoutParams controlsParams =
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        controlsParams.bottomMargin = dp(34);
        mRoot.addView(mControls, controlsParams);

        mBack = actionButton(activity, "Close");
        mRewind = actionButton(activity, "−" + mSeekSeconds + "s");
        mPlayPause = actionButton(activity, "Pause");
        mForward = actionButton(activity, "+" + mSeekSeconds + "s");
        mSubtitles = actionButton(activity, "CC");
        mSeekSetting = actionButton(activity, mSeekSeconds + "s");
        mControls.addView(mBack);
        mControls.addView(mRewind);
        mControls.addView(mPlayPause);
        mControls.addView(mForward);
        mControls.addView(mSubtitles);
        mControls.addView(mSeekSetting);

        mBack.setOnClickListener(view -> dismissPlayer());
        mRewind.setOnClickListener(view -> seekBy(-mSeekSeconds * 1000L));
        mPlayPause.setOnClickListener(view -> togglePlayback());
        mForward.setOnClickListener(view -> seekBy(mSeekSeconds * 1000L));
        mSubtitles.setOnClickListener(view -> toggleSubtitles());
        mSeekSetting.setOnClickListener(view -> showSeekSettings());

        mRoot.setOnKeyListener(
                (view, keyCode, event) -> {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                        dismissPlayer();
                        return true;
                    }
                    if (mControls.getVisibility() != View.VISIBLE) {
                        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                            seekBy(-mSeekSeconds * 1000L);
                            showControls();
                            return true;
                        }
                        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                            seekBy(mSeekSeconds * 1000L);
                            showControls();
                            return true;
                        }
                        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                                || keyCode == KeyEvent.KEYCODE_ENTER) {
                            showControls();
                            togglePlayback();
                            return true;
                        }
                        showControls();
                        return true;
                    }
                    return false;
                });

        mActivity.getLifecycle().addObserver(mLifecycleObserver);
        mDialog.setContentView(mRoot);
        mDialog.setOnDismissListener(ignored -> close());
        Window window = mDialog.getWindow();
        if (window != null) {
            window.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            window.setNavigationBarColor(Color.BLACK);
            window.setStatusBarColor(Color.BLACK);
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    /** Opens the player over the existing BraveActivity; no external intent is launched. */
    public static TvVideoPlayerDialog show(
            BraveActivity activity, Uri mediaUri, @Nullable File mediaFile, String title) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || mediaUri == null) {
            throw new IllegalArgumentException("A live activity and media URI are required");
        }
        TvVideoPlayerDialog player =
                new TvVideoPlayerDialog(activity, mediaUri, mediaFile, title);
        player.mDialog.show();
        player.start();
        return player;
    }

    /** Opens a torrent-backed random-access source directly through Media3. */
    public static TvVideoPlayerDialog showTorrent(
            BraveActivity activity, TvStreamServer.StreamSource source, String displayName,
            @Nullable File posterFile, String title) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || source == null) {
            throw new IllegalArgumentException("A live activity and torrent stream source are required");
        }
        String safeName = displayName == null ? "movie" : displayName.replaceAll("[^A-Za-z0-9._-]", "_");
        TvVideoPlayerDialog player = new TvVideoPlayerDialog(
                activity, Uri.parse("torrent://local/" + safeName), posterFile, title);
        player.mTorrentSource = source;
        player.mDialog.show();
        player.start();
        return player;
    }

    private void start() {
        mPoster.setVisibility(View.VISIBLE);
        mPoster.setLoading(true);
        mSpinner.setVisibility(View.VISIBLE);
        loadPosterAsync();
        try {
            DefaultLoadControl loadControl =
                    new DefaultLoadControl.Builder()
                            .setBufferDurationsMs(
                                    (int) TvStreamBufferPolicy.MIN_TARGET_BUFFER_MS,
                                    (int) TvStreamBufferPolicy.MAX_TARGET_BUFFER_MS,
                                    (int) TvStreamBufferPolicy.INITIAL_START_BUFFER_MS,
                                    (int) TvStreamBufferPolicy.REBUFFER_START_BUFFER_MS)
                            .build();
            mPlayer = new ExoPlayer.Builder(mActivity).setLoadControl(loadControl).build();
            AudioAttributes audioAttributes =
                    new AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                            .build();
            mPlayer.setAudioAttributes(audioAttributes, true);
            mPlayer.setVideoTextureView(mVideo);
            mPlayer.addListener(
                    new Player.Listener() {
                        @Override
                        public void onVideoSizeChanged(VideoSize videoSize) {
                            if (videoSize.width > 0 && videoSize.height > 0) {
                                mVideo.setVideoAspectRatio(
                                        videoSize.width * videoSize.pixelWidthHeightRatio
                                                / videoSize.height);
                            }
                        }

                        @Override
                        public void onPlaybackStateChanged(int state) {
                            if (mClosed) return;
                            if (state == Player.STATE_BUFFERING) {
                                mPoster.setVisibility(View.VISIBLE);
                                mPoster.setLoading(true);
                                mVideo.setAlpha(0f);
                                if (mPreparedOnce) {
                                    mHandler.removeCallbacks(mShowSpinner);
                                    mHandler.postDelayed(mShowSpinner, REBUFFER_DEBOUNCE_MS);
                                } else {
                                    mSpinner.setVisibility(View.VISIBLE);
                                }
                            } else if (state == Player.STATE_READY) {
                                mPreparedOnce = true;
                                mHandler.removeCallbacks(mShowSpinner);
                                if (mVideo.getAlpha() > 0f) mSpinner.setVisibility(View.GONE);
                            } else if (state == Player.STATE_ENDED) {
                                mBufferIndicator.setVisibility(View.GONE);
                                showControls();
                                mPlayPause.setText("Replay");
                            }
                        }

                        @Override
                        public void onIsPlayingChanged(boolean isPlaying) {
                            if (mClosed) return;
                            mPlayPause.setText(
                                    mErrorView.getVisibility() == View.VISIBLE ? "Retry"
                                            : mPlayer.getPlaybackState() == Player.STATE_ENDED ? "Replay"
                                            : isPlaying ? "Pause"
                                            : !mHasStartedPlayback ? "Buffering" : "Play");
                            if (isPlaying) {
                                if (mHasRenderedVideoFrame) showVideoFrame();
                                scheduleHideControls();
                            } else {
                                showControls();
                            }
                        }

                        @Override
                        public void onPlayerError(PlaybackException error) {
                            if (mClosed) return;
                            mHandler.removeCallbacks(mShowSpinner);
                            mSpinner.setVisibility(View.GONE);
                            mBufferIndicator.setVisibility(View.GONE);
                            mPoster.setLoading(false);
                            mErrorView.setVisibility(View.VISIBLE);
                            if (mTorrentSource instanceof TvTorrentStreamSource) {
                                ((TvTorrentStreamSource) mTorrentSource).pause();
                            }
                            mPlayPause.setText("Retry");
                            showControls();
                        }
                    });
            mPlayer.addAnalyticsListener(
                    new AnalyticsListener() {
                        @Override
                        public void onRenderedFirstFrame(
                                EventTime eventTime, Object output, long renderTimeMs) {
                            mHandler.post(
                                    () -> {
                                        if (mClosed) return;
                                        mHasRenderedVideoFrame = true;
                                        showVideoFrame();
                                    });
                        }
                    });
            MediaItem mediaItem = buildMediaItem();
            if (mTorrentSource != null) {
                mPlayer.setMediaSource(
                        new ProgressiveMediaSource.Factory(
                                new TvTorrentDataSource.Factory(mTorrentSource))
                                .createMediaSource(mediaItem));
            } else {
                mPlayer.setMediaItem(mediaItem);
            }
            mPlayer.prepare();
            mPlayPause.setText("Buffering");
            mBufferIndicator.setVisibility(View.GONE);
            mHandler.removeCallbacks(mBufferMonitor);
            mHandler.post(mBufferMonitor);
        } catch (RuntimeException failure) {
            mSpinner.setVisibility(View.GONE);
            mPoster.setLoading(false);
            mErrorView.setVisibility(View.VISIBLE);
            mPlayPause.setVisibility(View.GONE);
            if (mPlayer != null) {
                mPlayer.release();
                mPlayer = null;
            }
        }
        mRoot.requestFocus();
    }

    private void updateBufferState() {
        if (mPlayer == null || mClosed) return;
        long bufferedAheadMs = TvStreamBufferPolicy.bufferedAheadMs(
                mPlayer.getBufferedPosition(), mPlayer.getCurrentPosition());
        long durationMs = mPlayer.getDuration();
        if (!mHasStartedPlayback
                && TvStreamBufferPolicy.shouldStartPlayback(bufferedAheadMs, durationMs)) {
            mHasStartedPlayback = true;
            mPlayer.play();
        }
        boolean fullyBuffered = TvStreamBufferPolicy.isFullyBuffered(
                mPlayer.getBufferedPosition(), durationMs);
        boolean showIndicator = mHasStartedPlayback && mPlayer.getPlayWhenReady()
                && !fullyBuffered
                && TvStreamBufferPolicy.shouldShowLowBufferIndicator(
                        mBufferIndicator.getVisibility() == View.VISIBLE, bufferedAheadMs);
        mBufferIndicator.setVisibility(showIndicator ? View.VISIBLE : View.GONE);
    }

    private void showVideoFrame() {
        if (!mHasRenderedVideoFrame || mClosed) return;
        mHandler.removeCallbacks(mShowSpinner);
        mVideo.setAlpha(1f);
        mPoster.setLoading(false);
        mPoster.setVisibility(View.GONE);
        mSpinner.setVisibility(View.GONE);
        mErrorView.setVisibility(View.GONE);
    }

    private MediaItem buildMediaItem() {
        MediaItem.Builder builder = new MediaItem.Builder().setUri(mMediaUri);
        List<MediaItem.SubtitleConfiguration> subtitles = new ArrayList<>();
        File subtitle = findSidecarSubtitle(mMediaFile);
        if (subtitle != null) {
            String lower = subtitle.getName().toLowerCase(java.util.Locale.ROOT);
            String mime = lower.endsWith(".vtt") ? MimeTypes.TEXT_VTT : MimeTypes.APPLICATION_SUBRIP;
            subtitles.add(
                    new MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subtitle))
                            .setMimeType(mime)
                            .setLanguage("und")
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build());
        }
        if (!subtitles.isEmpty()) builder.setSubtitleConfigurations(subtitles);
        if (mTorrentSource != null) {
            String mimeType = mTorrentSource.mimeType();
            if (mimeType != null && mimeType.matches("[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+")) {
                builder.setMimeType(mimeType);
            }
        }
        return builder.build();
    }

    private void loadPosterAsync() {
        if (mMediaFile == null) return;
        int targetWidth = Math.max(1280, mActivity.getResources().getDisplayMetrics().widthPixels);
        int targetHeight = Math.max(720, mActivity.getResources().getDisplayMetrics().heightPixels);
        mArtworkExecutor.execute(
                () -> {
                    Bitmap bitmap = decodeBestPoster(mMediaFile, targetWidth, targetHeight);
                    if (bitmap == null) return;
                    mHandler.post(
                            () -> {
                                if (mClosed || !mDialog.isShowing()) {
                                    bitmap.recycle();
                                    return;
                                }
                                mPoster.setPoster(bitmap);
                                mPoster.setLoading(true);
                            });
                });
    }

    private static @Nullable Bitmap decodeBestPoster(File mediaFile, int targetWidth, int targetHeight) {
        // TvPosterResolver has already ordered candidates by filename preference and size.
        // Keep that order: an exact movie-name poster wins over generic folder artwork.
        int targetLongestEdge = Math.max(targetWidth, targetHeight);
        for (File candidate : TvPosterResolver.findCandidates(mediaFile)) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(candidate.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue;

            int sample = 1;
            while (Math.max(bounds.outWidth / (sample * 2), bounds.outHeight / (sample * 2))
                    >= targetLongestEdge) {
                sample *= 2;
            }
            BitmapFactory.Options decode = new BitmapFactory.Options();
            decode.inSampleSize = sample;
            decode.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bitmap = BitmapFactory.decodeFile(candidate.getAbsolutePath(), decode);
            if (bitmap != null) return bitmap;
        }
        return null;
    }

    private static @Nullable File findSidecarSubtitle(@Nullable File mediaFile) {
        if (mediaFile == null) return null;
        String name = mediaFile.getName();
        int dot = name.lastIndexOf('.');
        String stem = (dot > 0 ? name.substring(0, dot) : name)
                .toLowerCase(java.util.Locale.ROOT);
        File parent = mediaFile.getParentFile();
        if (parent == null || !parent.isDirectory()) return null;
        File[] entries = parent.listFiles();
        if (entries == null || entries.length > 512) return null;
        try {
            File canonicalParent = parent.getCanonicalFile();
            for (String extension : new String[] {".srt", ".vtt"}) {
                String expectedName = stem + extension;
                for (File candidate : entries) {
                    if (!candidate.getName().toLowerCase(java.util.Locale.ROOT)
                            .equals(expectedName)) continue;
                    if (candidate.isFile() && candidate.length() > 0
                            && candidate.getCanonicalFile().getParentFile().equals(canonicalParent)) {
                        return candidate;
                    }
                }
            }
        } catch (java.io.IOException ignored) {
            // Ignore invalid or inaccessible sidecars.
        }
        return null;
    }

    private void pauseTorrentSource() {
        if (mTorrentSource instanceof TvTorrentStreamSource) {
            ((TvTorrentStreamSource) mTorrentSource).pause();
        }
    }

    private void resumeTorrentSource() {
        if (mTorrentSource instanceof TvTorrentStreamSource) {
            ((TvTorrentStreamSource) mTorrentSource).resume();
        }
    }

    private void togglePlayback() {
        if (mPlayer == null || mClosed) return;
        if (mPlayer.getPlaybackState() == Player.STATE_IDLE) {
            resumeTorrentSource();
            mPreparedOnce = false;
            mHasRenderedVideoFrame = false;
            mHasStartedPlayback = false;
            mVideo.setAlpha(0f);
            mErrorView.setVisibility(View.GONE);
            mPoster.setVisibility(View.VISIBLE);
            mPoster.setLoading(true);
            mSpinner.setVisibility(View.VISIBLE);
            mPlayer.prepare();
            mPlayPause.setText("Buffering");
        } else if (mPlayer.isPlaying()) {
            pauseTorrentSource();
            mPlayer.pause();
        } else if (mPlayer.getPlaybackState() == Player.STATE_ENDED) {
            resumeTorrentSource();
            mHasStartedPlayback = false;
            mPlayer.seekTo(0);
            mPlayPause.setText("Buffering");
        } else if (mHasStartedPlayback) {
            resumeTorrentSource();
            mPlayer.play();
        } else {
            updateBufferState();
        }
        mHandler.removeCallbacks(mBufferMonitor);
        mHandler.post(mBufferMonitor);
        showControls();
    }

    private void seekBy(long deltaMs) {
        if (mPlayer == null || mClosed) return;
        long duration = mPlayer.getDuration();
        if (duration == C.TIME_UNSET) duration = 0;
        long position = TvVideoPlayerPolicy.boundedSeekTarget(
                mPlayer.getCurrentPosition(), deltaMs, duration);
        mPlayer.seekTo(position);
        showControls();
    }

    private void toggleSubtitles() {
        if (mPlayer == null || mClosed) return;
        mSubtitlesEnabled = !mSubtitlesEnabled;
        TrackSelectionParameters updated =
                mPlayer.getTrackSelectionParameters()
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !mSubtitlesEnabled)
                        .build();
        mPlayer.setTrackSelectionParameters(updated);
        mSubtitles.setText(mSubtitlesEnabled ? "CC On" : "CC Off");
        showControls();
    }

    private void showSeekSettings() {
        if (mClosed) return;
        mSeekDialog =
                new AlertDialog.Builder(mActivity)
                        .setTitle("Seek interval")
                        .setSingleChoiceItems(
                                TvMediaSeekSettings.options(),
                                TvMediaSeekSettings.optionIndex(mSeekSeconds),
                                (dialog, which) -> {
                                    mSeekSeconds = TvMediaSeekSettings.secondsForOption(which);
                                    mActivity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                                            .edit().putInt(SEEK_KEY, mSeekSeconds).apply();
                                    mSeekSetting.setText(mSeekSeconds + "s");
                                    mRewind.setText("−" + mSeekSeconds + "s");
                                    mForward.setText("+" + mSeekSeconds + "s");
                                    dialog.dismiss();
                                    showControls();
                                })
                        .setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss())
                        .create();
        mSeekDialog.show();
    }

    private void showControls() {
        if (mClosed) return;
        boolean wasHidden = mControls.getVisibility() != View.VISIBLE;
        mControls.setVisibility(View.VISIBLE);
        if (wasHidden) mPlayPause.requestFocus();
        mHandler.removeCallbacks(mHideControls);
        if (mPlayer != null && mPlayer.isPlaying()) scheduleHideControls();
    }

    private void scheduleHideControls() {
        mHandler.removeCallbacks(mHideControls);
        mHandler.postDelayed(mHideControls, CONTROLS_TIMEOUT_MS);
    }

    private void dismissPlayer() {
        if (mClosed) return;
        mClosed = true;
        mActivity.getLifecycle().removeObserver(mLifecycleObserver);
        mResumeAfterLifecycleStart = false;
        mHandler.removeCallbacksAndMessages(null);
        mBufferIndicator.setVisibility(View.GONE);
        if (mSeekDialog != null) {
            mSeekDialog.dismiss();
            mSeekDialog = null;
        }
        mPoster.setLoading(false);
        mPoster.setPoster(null);
        if (mPlayer != null) {
            mPlayer.stop();
            mPlayer.clearVideoTextureView(mVideo);
            mPlayer.release();
            mPlayer = null;
        }
        mArtworkExecutor.shutdownNow();
        if (mTorrentSource != null) {
            try {
                mTorrentSource.close();
            } catch (RuntimeException ignored) {
                // The player is already closing; do not retain its torrent stream owner.
            }
            mTorrentSource = null;
        }
        if (mDialog.isShowing()) mDialog.dismiss();
    }

    @Override
    public void close() {
        dismissPlayer();
    }

    private static final class VideoTextureView extends TextureView {
        private float mVideoAspectRatio;

        VideoTextureView(Context context) {
            super(context);
        }

        void setVideoAspectRatio(float aspectRatio) {
            mVideoAspectRatio = Float.isFinite(aspectRatio) && aspectRatio > 0
                    ? aspectRatio : 0f;
            requestLayout();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            int height = MeasureSpec.getSize(heightMeasureSpec);
            if (mVideoAspectRatio > 0 && width > 0 && height > 0) {
                float availableRatio = (float) width / height;
                if (availableRatio > mVideoAspectRatio) {
                    width = Math.round(height * mVideoAspectRatio);
                } else {
                    height = Math.round(width / mVideoAspectRatio);
                }
            }
            setMeasuredDimension(width, height);
        }
    }

    private static Button actionButton(Context context, String label) {
        Button button = new Button(context);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setMinWidth(dp(context, 76));
        button.setMinHeight(dp(context, 54));
        button.setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8));
        button.setFocusable(true);
        button.setFocusableInTouchMode(true);
        button.setBackground(background(0xEE202A35, dp(context, 12)));
        button.setOnFocusChangeListener(
                (view, focused) -> view.setBackground(
                        background(focused ? 0xFF263B38 : 0xEE202A35,
                                dp(context, 12), focused ? ACCENT : 0xFF44515E)));
        return button;
    }

    private static GradientDrawable background(int color, int radius) {
        return background(color, radius, 0x00000000);
    }

    private static GradientDrawable background(int color, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        if (stroke != 0) drawable.setStroke(dpValue(radius > 0 ? 2 : 1), stroke);
        return drawable;
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
    }

    private int dp(int value) {
        return dp(mActivity, value);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static int dpValue(int value) {
        return value;
    }
}

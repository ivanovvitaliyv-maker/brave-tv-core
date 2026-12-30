// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * Poster-only cinematic background for the dedicated TV player.
 *
 * <p>Ken Burns motion runs only while the caller reports that the movie is preparing/buffering.
 * It never animates or overlays the video surface. The host player owns the centred loading
 * indicator and must call setLoading(false) as soon as playback resumes.
 */
public final class TvKenBurnsPosterView extends FrameLayout {
    private static final long ANIMATION_DURATION_MS = 20000L;
    private static final int SCRIM_COLOR = 0x66000000;

    private final ImageView mPoster;
    private final View mScrim;
    private ValueAnimator mAnimator;
    private boolean mLoading;
    private float mMotionFraction;

    public TvKenBurnsPosterView(Context context) {
        this(context, null);
    }

    public TvKenBurnsPosterView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClipChildren(true);
        setClipToPadding(true);
        setClickable(false);
        setFocusable(false);

        mPoster = new ImageView(context);
        mPoster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mPoster.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(mPoster, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        mScrim = new View(context);
        mScrim.setBackgroundColor(SCRIM_COLOR);
        mScrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(mScrim, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    /** Supplies an already resolution-aware, sampled bitmap; null clears the artwork. */
    public void setPoster(Bitmap bitmap) {
        boolean hadPoster = mPoster.getDrawable() != null;
        mPoster.setImageBitmap(bitmap);
        if (bitmap == null) {
            stopMotion();
            resetMotion();
        } else {
            if (!hadPoster) resetMotion();
            if (mLoading && isAttachedToWindow()) startMotion();
        }
    }

    /** The player calls true only for initial prepare/rebuffer, false on playback or error. */
    public void setLoading(boolean loading) {
        if (mLoading == loading) return;
        mLoading = loading;
        if (loading && mPoster.getDrawable() != null && isAttachedToWindow()) {
            startMotion();
        } else {
            stopMotion();
        }
    }

    private void startMotion() {
        if (mAnimator != null || mPoster.getDrawable() == null) return;
        mAnimator = ValueAnimator.ofFloat(mMotionFraction, 1.0f, 0.0f);
        mAnimator.setDuration(ANIMATION_DURATION_MS);
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.setRepeatMode(ValueAnimator.REVERSE);
        mAnimator.setInterpolator(new LinearInterpolator());
        mAnimator.addUpdateListener(animation -> {
            float fraction = (float) animation.getAnimatedValue();
            mMotionFraction = fraction;
            mPoster.setScaleX(TvKenBurnsMotion.scale(fraction));
            mPoster.setScaleY(TvKenBurnsMotion.scale(fraction));
            mPoster.setTranslationX(
                    TvKenBurnsMotion.translationX(fraction, getWidth()));
        });
        mAnimator.start();
    }

    private void stopMotion() {
        if (mAnimator != null) {
            mAnimator.cancel();
            mAnimator = null;
        }
    }

    private void resetMotion() {
        mMotionFraction = 0.0f;
        mPoster.setScaleX(1.0f);
        mPoster.setScaleY(1.0f);
        mPoster.setTranslationX(0.0f);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mLoading && mPoster.getDrawable() != null) startMotion();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopMotion();
        super.onDetachedFromWindow();
    }
}

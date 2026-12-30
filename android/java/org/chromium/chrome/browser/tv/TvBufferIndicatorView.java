// Copyright (c) 2026 brave-tv contributors.
// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this file,
// You can obtain one at https://mozilla.org/MPL/2.0/.

package org.chromium.chrome.browser.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** Small animated hourglass shown only when playable buffer is critically low. */
public final class TvBufferIndicatorView extends View {
    private static final int ACCENT = 0xFF9FE8C3;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ValueAnimator mAnimator;
    private float mSandPhase;

    public TvBufferIndicatorView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        mPaint.setColor(ACCENT);
        mPaint.setStrokeWidth(dp(1.8f));
        mPaint.setStrokeCap(Paint.Cap.ROUND);
        mPaint.setStrokeJoin(Paint.Join.ROUND);
        mPaint.setStyle(Paint.Style.STROKE);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float scale = Math.min(getWidth() / dp(24f), getHeight() / dp(30f));
        if (scale <= 0f) return;
        canvas.save();
        canvas.translate((getWidth() - dp(24f) * scale) / 2f,
                (getHeight() - dp(30f) * scale) / 2f);
        canvas.scale(scale, scale);

        Path frame = new Path();
        frame.moveTo(4f, 3f);
        frame.lineTo(20f, 3f);
        frame.moveTo(4f, 27f);
        frame.lineTo(20f, 27f);
        frame.moveTo(5f, 4f);
        frame.lineTo(19f, 26f);
        frame.moveTo(19f, 4f);
        frame.lineTo(5f, 26f);
        canvas.drawPath(frame, mPaint);

        mPaint.setStyle(Paint.Style.FILL);
        Path upperSand = new Path();
        float upperHeight = 7f * (1f - mSandPhase);
        upperSand.moveTo(7f, 5f);
        upperSand.lineTo(17f, 5f);
        upperSand.lineTo(12f, 5f + upperHeight);
        upperSand.close();
        canvas.drawPath(upperSand, mPaint);

        Path lowerSand = new Path();
        float lowerHeight = 2f + 7f * mSandPhase;
        lowerSand.moveTo(7f, 25f);
        lowerSand.lineTo(17f, 25f);
        lowerSand.lineTo(12f, 25f - lowerHeight);
        lowerSand.close();
        canvas.drawPath(lowerSand, mPaint);

        if (mSandPhase > 0.08f && mSandPhase < 0.92f) {
            canvas.drawLine(12f, 12f, 12f, 18f, mPaint);
        }
        mPaint.setStyle(Paint.Style.STROKE);
        canvas.restore();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateAnimation();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (changedView == this) updateAnimation();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimation();
        super.onDetachedFromWindow();
    }

    private void updateAnimation() {
        if (getVisibility() != VISIBLE || !isAttachedToWindow()) {
            stopAnimation();
            return;
        }
        if (mAnimator != null) return;
        mAnimator = ValueAnimator.ofFloat(0f, 1f);
        mAnimator.setDuration(1400L);
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.setInterpolator(new LinearInterpolator());
        mAnimator.addUpdateListener(animation -> {
            mSandPhase = (float) animation.getAnimatedValue();
            invalidate();
        });
        mAnimator.start();
    }

    private void stopAnimation() {
        if (mAnimator != null) {
            mAnimator.cancel();
            mAnimator = null;
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}

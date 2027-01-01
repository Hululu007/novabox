// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.marcomovie;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * NovaBox aurora-box + nova-star brand loader matching {@code logo_mark.png}, {@code
 * StartupIntro.BrandView}, and the launcher icons.
 *
 * <ul>
 *   <li>Cycle period: {@code 1600ms} ({@link MotionTokens#DURATION_LOGO_LOOP_MS}). First half
 *       traces the rounded box frame; the star ignites at its center; second half sweeps a diagonal
 *       aurora specular sheen.
 *   <li>Reduce motion ({@code Prefs.REDUCED}): renders the static full mark with calm breathing
 *       opacity between {@code 0.72} and {@code 1.0}.
 *   <li>Zero per-frame object allocations in {@link #onDraw(Canvas)}, and stops {@link MotionLoop}
 *       immediately when detached, invisible, window-hidden, or inactive.
 * </ul>
 */
public final class BrandLogoLoaderView extends View {
    private static final float CYCLE_SECONDS = MotionTokens.DURATION_LOGO_LOOP_MS / 1000f;

    private final Path framePath = new Path();
    private final Path tracePath = new Path();
    private final Path starPath = new Path();
    private final Path sparkPath = new Path();
    private final PathMeasure pathMeasure = new PathMeasure();
    private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sparkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix sheenMatrix = new Matrix();

    private LinearGradient frameGradient;
    private LinearGradient sheenGradient;
    private float pathLength;
    private float centerX;
    private float centerY;

    private final MainActivity hostActivity;
    private Boolean reducedMotionOverride;
    private boolean active = true;
    private boolean loopRunning;
    private float phase;

    private final MotionLoop.Step frameStep = this::advanceFrame;

    public BrandLogoLoaderView(Context context) {
        super(context);
        setTag("brand-logo-loader");
        setFocusable(false);
        setContentDescription("正在加载");

        this.hostActivity = (context instanceof MainActivity) ? (MainActivity) context : null;

        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setStrokeCap(Paint.Cap.ROUND);
        guidePaint.setStrokeJoin(Paint.Join.ROUND);
        guidePaint.setColor(0xFF9FAEC9);

        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setStrokeCap(Paint.Cap.ROUND);
        framePaint.setStrokeJoin(Paint.Join.ROUND);

        sheenPaint.setStyle(Paint.Style.STROKE);
        sheenPaint.setStrokeCap(Paint.Cap.ROUND);
        sheenPaint.setStrokeJoin(Paint.Join.ROUND);

        starPaint.setStyle(Paint.Style.FILL);
        sparkPaint.setStyle(Paint.Style.FILL);
        sparkPaint.setColor(0xFFFFC46B);
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static float easeInOutCubic(float t) {
        float x = clamp01(t);
        if (x < 0.5f) {
            return 4f * x * x * x;
        }
        float inv = -2f * x + 2f;
        return 1f - (inv * inv * inv) * 0.5f;
    }

    /** Normalized traced fraction {@code [0, 1]} along the rounded box frame. */
    public static float computeStrokeFraction(float phase, boolean reducedMotion) {
        if (reducedMotion) return 1f;
        float p = clamp01(phase);
        if (p >= 0.56f) return 1f;
        return easeInOutCubic(p / 0.56f);
    }

    /** Normalized diagonal sheen sweep progress {@code [0, 1]}, or {@code -1} when inactive. */
    public static float computeSheenProgress(float phase, boolean reducedMotion) {
        if (reducedMotion) return -1f;
        float p = clamp01(phase);
        if (p < 0.48f || p > 0.90f) return -1f;
        return easeInOutCubic((p - 0.48f) / (0.90f - 0.48f));
    }

    /**
     * Brand mark opacity at {@code phase}. Under {@code reducedMotion}, breathes gently within
     * {@code [0.72, 1.0]} ({@link MotionTokens#REDUCE_MOTION_LOGO_MIN_ALPHA} ..
     * {@link MotionTokens#REDUCE_MOTION_LOGO_MAX_ALPHA}).
     */
    public static float computeRibbonAlpha(float phase, boolean reducedMotion) {
        float p = clamp01(phase);
        if (reducedMotion) {
            float minA = MotionTokens.REDUCE_MOTION_LOGO_MIN_ALPHA;
            float maxA = MotionTokens.REDUCE_MOTION_LOGO_MAX_ALPHA;
            return minA + (maxA - minA) * (float) (0.5 + 0.5 * Math.cos(2.0 * Math.PI * p));
        }
        if (p <= 0.90f) return 1f;
        if (p <= 0.97f) {
            float t = (p - 0.90f) / 0.07f;
            return 1f - 0.65f * t;
        }
        float t = (p - 0.97f) / 0.03f;
        return 0.35f + 0.65f * t;
    }

    /** Pure lifecycle predicate controlling whether the 1.6s loader clock may tick. */
    public static boolean shouldRunLoop(
            boolean attached, boolean viewVisible, boolean windowVisible, boolean active) {
        return attached && viewVisible && windowVisible && active;
    }

    public void setActive(boolean active) {
        if (this.active == active) return;
        this.active = active;
        syncLoop();
    }

    /** Resolves effective reduce-motion state (explicit override takes precedence over host). */
    public static boolean resolveEffectiveReducedMotion(
            Boolean explicitOverride, boolean hostReduced) {
        return explicitOverride != null ? explicitOverride.booleanValue() : hostReduced;
    }

    private boolean isReducedMotionEffective() {
        return resolveEffectiveReducedMotion(
                reducedMotionOverride, hostActivity != null && hostActivity.reduced);
    }

    public void setReducedMotion(boolean reduced) {
        Boolean next = Boolean.valueOf(reduced);
        if (next.equals(this.reducedMotionOverride)) return;
        this.reducedMotionOverride = next;
        invalidate();
    }

    public boolean isLoopRunning() {
        return loopRunning;
    }

    private boolean canAnimate() {
        return shouldRunLoop(
                UiCompat.isAttached(this),
                getVisibility() == View.VISIBLE && isShown(),
                getWindowVisibility() == View.VISIBLE,
                active);
    }

    private void syncLoop() {
        if (canAnimate()) {
            if (!loopRunning) {
                loopRunning = true;
                MotionLoop.add(frameStep);
            }
        } else if (loopRunning) {
            loopRunning = false;
            MotionLoop.remove(frameStep);
        }
    }

    private boolean advanceFrame(float dtSeconds) {
        if (!canAnimate()) {
            loopRunning = false;
            return false;
        }
        phase = (phase + Math.min(dtSeconds, 0.05f) / CYCLE_SECONDS) % 1f;
        invalidate();
        return true;
    }

    private static void buildStarPath(Path path, float cx, float cy, float radius) {
        float waist = radius * 0.42f * 0.28f;
        float arm = radius * 0.62f;
        path.reset();
        path.moveTo(cx, cy - radius);
        path.quadTo(cx + waist, cy - waist, cx + arm, cy);
        path.quadTo(cx + waist, cy + waist, cx, cy + radius);
        path.quadTo(cx - waist, cy + waist, cx - arm, cy);
        path.quadTo(cx - waist, cy - waist, cx, cy - radius);
        path.close();
    }

    private void rebuildGeometry(int w, int h) {
        float minDim = Math.min(w, h);
        centerX = w / 2f;
        centerY = h / 2f;
        float outer = minDim * 0.78f;
        float stroke = outer * (46f / 386f);
        float radius = outer * (119f / 386f);

        guidePaint.setStrokeWidth(stroke);
        framePaint.setStrokeWidth(stroke);
        sheenPaint.setStrokeWidth(stroke * 0.96f);

        RectF frameRect =
                new RectF(
                        centerX - outer / 2f + stroke / 2f,
                        centerY - outer / 2f + stroke / 2f,
                        centerX + outer / 2f - stroke / 2f,
                        centerY + outer / 2f - stroke / 2f);
        framePath.reset();
        framePath.addRoundRect(
                frameRect,
                Math.max(0f, radius - stroke / 2f),
                Math.max(0f, radius - stroke / 2f),
                Path.Direction.CW);
        pathMeasure.setPath(framePath, false);
        pathLength = pathMeasure.getLength();

        float scale = outer / 386f;
        buildStarPath(starPath, centerX, centerY, 126f * scale);
        buildStarPath(sparkPath, centerX + 138f * scale, centerY - 140f * scale, 42f * scale);

        frameGradient =
                new LinearGradient(
                        centerX - outer / 2f,
                        centerY - outer / 2f,
                        centerX + outer / 2f,
                        centerY + outer / 2f,
                        new int[] {0xFF34DFFF, 0xFF5C8BFF, 0xFF9A6BFF},
                        new float[] {0f, 0.52f, 1f},
                        Shader.TileMode.CLAMP);
        framePaint.setShader(frameGradient);

        starPaint.setShader(
                new LinearGradient(
                        centerX - 126f * scale,
                        centerY - 126f * scale,
                        centerX + 108f * scale,
                        centerY + 126f * scale,
                        new int[] {0xFFFFFFFF, 0xFFEAF8FF, 0xFF9FE4FF},
                        new float[] {0f, 0.55f, 1f},
                        Shader.TileMode.CLAMP));

        float band = w * 0.28f;
        sheenGradient =
                new LinearGradient(
                        -band,
                        0.15f * h,
                        band,
                        0.85f * h,
                        new int[] {0x00FFFFFF, 0xD9FFFFFF, 0x8CDFF6FF, 0x00FFFFFF},
                        new float[] {0f, 0.46f, 0.62f, 1f},
                        Shader.TileMode.CLAMP);
        sheenPaint.setShader(sheenGradient);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float density = getResources().getDisplayMetrics().density;
        int defaultPx = Math.max(1, Math.round(44f * density));
        int w = resolveSize(defaultPx, widthMeasureSpec);
        int h = resolveSize(defaultPx, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            rebuildGeometry(w, h);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || pathLength <= 0f) return;

        boolean reducedNow = isReducedMotionEffective();
        float strokeFraction = computeStrokeFraction(phase, reducedNow);
        float sheenProgress = computeSheenProgress(phase, reducedNow);
        float alpha = computeRibbonAlpha(phase, reducedNow);

        // 1) Grounded guide silhouette (zero allocations).
        guidePaint.setAlpha(Math.round(255f * 0.16f * alpha));
        canvas.drawPath(framePath, guidePaint);

        // 2) Continuous rounded-box frame trace (reuse tracePath via rewind()).
        Path activePath;
        if (strokeFraction >= 0.999f) {
            activePath = framePath;
        } else {
            tracePath.rewind();
            pathMeasure.getSegment(0f, pathLength * strokeFraction, tracePath, true);
            activePath = tracePath;
        }

        framePaint.setAlpha(Math.round(255f * alpha));
        canvas.drawPath(activePath, framePaint);

        // 3) Nova star ignites at the center once the frame is mostly drawn.
        float starReveal = clamp01((strokeFraction - 0.30f) / 0.38f);
        if (starReveal > 0f) {
            float starScale = 0.78f + 0.22f * starReveal;
            int save = canvas.save();
            canvas.scale(starScale, starScale, centerX, centerY);
            starPaint.setAlpha(Math.round(255f * alpha * starReveal));
            canvas.drawPath(starPath, starPaint);
            canvas.restoreToCount(save);

            float sparkReveal = clamp01((strokeFraction - 0.62f) / 0.28f);
            if (sparkReveal > 0f) {
                sparkPaint.setAlpha(Math.round(255f * alpha * sparkReveal));
                canvas.drawPath(sparkPath, sparkPaint);
            }
        }

        // 4) Diagonal aurora specular sheen sweep (translate pre-allocated Matrix only).
        if (sheenProgress >= 0f && sheenProgress <= 1f && sheenGradient != null) {
            float sweepX = (-0.35f + 1.70f * sheenProgress) * w;
            sheenMatrix.setTranslate(sweepX, 0f);
            sheenGradient.setLocalMatrix(sheenMatrix);
            sheenPaint.setAlpha(Math.round(255f * alpha));
            canvas.drawPath(activePath, sheenPaint);
        }
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        syncLoop();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncLoop();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncLoop();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncLoop();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (loopRunning) {
            loopRunning = false;
            MotionLoop.remove(frameStep);
        }
        super.onDetachedFromWindow();
    }
}

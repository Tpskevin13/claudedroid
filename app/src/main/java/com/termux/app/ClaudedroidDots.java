package com.termux.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;

/**
 * Claudedroid: the three "typing" dots of the chat and the quick question, that rise and brighten
 * one after the other. They are drawn here, 30 times a second, and only while the screen shows
 * them: moving three views would draw at the screen's full speed and tell the accessibility
 * services about each step, all the time Claude works.
 */
final class ClaudedroidDots extends View {

    private static final int DOTS = 3, PERIOD_MS = 900, STEP_MS = 150, FRAME_MS = 33;

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float mSize, mGap, mRise;
    /** Animations turned off in Android's settings. */
    private final boolean mStill = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled();

    ClaudedroidDots(Context context, int color) {
        super(context);
        float density = getResources().getDisplayMetrics().density;
        mSize = 8 * density;
        mGap = 5 * density;
        mRise = 4 * density;
        mPaint.setColor(color);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(Math.round(DOTS * mSize + (DOTS - 1) * mGap), Math.round(mSize + mRise));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long time = SystemClock.uptimeMillis(); // the same for all: drawn again elsewhere, they go on
        for (int i = 0; i < DOTS; i++) {
            float turn = (time - i * STEP_MS) % PERIOD_MS / (float) PERIOD_MS;
            float up = mStill ? 0 : (1 - (float) Math.cos(2 * Math.PI * turn)) / 2;
            mPaint.setAlpha(Math.round(255 * (0.4f + 0.6f * up)));
            canvas.drawCircle(mSize / 2 + i * (mSize + mGap), getHeight() - mSize / 2 - up * mRise, mSize / 2, mPaint);
        }
        if (!mStill) postInvalidateDelayed(FRAME_MS);
    }
}

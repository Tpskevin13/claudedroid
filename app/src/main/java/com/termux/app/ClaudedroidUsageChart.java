package com.termux.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

import com.termux.R;

import java.util.Locale;

/**
 * Claudedroid: the usage of each day as columns, with the limit as a line. Tapping anywhere over or
 * under a column chooses its day. The highest one, or the chosen one, says how much it is.
 */
@SuppressLint("ViewConstructor")
final class ClaudedroidUsageChart extends View {

    interface OnDay {
        /** @param index the day that was tapped */
        void onDay(int index);
    }

    /** Not more lines than this over the base. */
    private static final int MAX_LINES = 4;

    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mPath = new Path();
    private final int mAccent, mText, mSecondary, mLines, mSurface;
    private final double[] mValues;
    private final String[] mLabels;
    private final boolean mInCost;
    private final double mLimit;
    private final String mLimitText;
    private final int mChosen;
    private final OnDay mOnDay;
    private final double mStep, mTop;
    private float mTouchX = -1;

    /**
     * @param labels    under each column, or "" for none
     * @param limit     0 for none
     * @param chosen    the day that stands out, or -1
     */
    ClaudedroidUsageChart(Context context, double[] values, String[] labels, boolean inCost, double limit, int chosen, OnDay onDay) {
        super(context);
        mValues = values;
        mLabels = labels;
        mInCost = inCost;
        mChosen = chosen;
        mOnDay = onDay;
        mAccent = ClaudedroidTheme.accent(context);
        mText = ClaudedroidTheme.color(context, R.attr.cdText);
        mSecondary = ClaudedroidTheme.color(context, R.attr.cdTextSecondary);
        mLines = ClaudedroidTheme.color(context, R.attr.cdTrack);
        mSurface = ClaudedroidTheme.color(context, R.attr.cdSurface);
        double highest = 0;
        for (double value : values) highest = Math.max(highest, value);
        // A limit that is far above would leave the columns flat: the text under the chart says it anyway.
        mLimit = limit <= highest * 2 ? limit : 0;
        mLimitText = context.getString(R.string.claudedroid_usage_limit_line, ClaudedroidUsage.format(limit, inCost));
        mStep = step(Math.max(highest, mLimit), inCost);
        mTop = mStep * Math.max(1, Math.ceil(Math.max(highest, mLimit) / mStep - 1e-9));
    }

    /** The distance between the lines, a round number (1, 2 or 5 and zeros), with {@link #MAX_LINES} at most. */
    static double step(double highest, boolean inCost) {
        if (highest <= 0) return inCost ? 1 : 1000;
        double raw = highest / MAX_LINES, power = Math.pow(10, Math.floor(Math.log10(raw)));
        for (int round : new int[]{1, 2, 5}) if (raw <= round * power * (1 + 1e-9)) return round * power;
        return 10 * power;
    }

    /** "$2", "$0.50", "500k", "2M": without decimals that say nothing. */
    static String axisLabel(double value, double step, boolean inCost) {
        if (inCost) return value == 0 ? "$0" : String.format(Locale.US, step >= 1 ? "$%.0f" : step >= 0.01 ? "$%.2f" : "$%.4f", value);
        return ClaudedroidUsage.formatTokens(Math.round(value));
    }

    @Override
    protected void onMeasure(int width, int height) {
        setMeasuredDimension(MeasureSpec.getSize(width), Math.round(dp(200)));
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private float textSize() {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11, getResources().getDisplayMetrics());
    }

    /** Where the columns start, after the numbers of the lines. */
    private float left() {
        mPaint.setTextSize(textSize());
        mPaint.setTypeface(Typeface.DEFAULT);
        float widest = 0;
        for (double value = 0; value <= mTop + mStep / 2; value += mStep) widest = Math.max(widest, mPaint.measureText(axisLabel(value, mStep, mInCost)));
        return widest + dp(8);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float left = left(), right = getWidth(), text = textSize();
        float top = text + dp(8), base = getHeight() - text - dp(10); // the number over a column, the days under them
        float slot = (right - left) / mValues.length;

        for (double value = 0; value <= mTop + mStep / 2; value += mStep) {
            float y = Math.round(base - (float) (value / mTop) * (base - top)) + 0.5f;
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(dp(1));
            mPaint.setColor(mLines);
            canvas.drawLine(left, y, right, y, mPaint);
            text(canvas, axisLabel(value, mStep, mInCost), left - dp(8), y + text / 3, Paint.Align.RIGHT, mSecondary, false);
        }

        int labelled = mChosen;
        for (int i = 0; mChosen < 0 && i < mValues.length; i++) if (mValues[i] > 0 && (labelled < 0 || mValues[i] >= mValues[labelled])) labelled = i;
        float width = Math.min(dp(24), slot - dp(2));
        for (int i = 0; i < mValues.length; i++) {
            float center = left + slot * (i + 0.5f);
            if (!mLabels[i].isEmpty()) {
                float half = mPaint.measureText(mLabels[i]) / 2; // the last one does not leave the chart
                text(canvas, mLabels[i], Math.min(center, right - half), getHeight() - dp(3), Paint.Align.CENTER, i == mChosen ? mText : mSecondary, i == mChosen);
            }
            if (mValues[i] <= 0) continue;
            float y = Math.min(base - dp(2), base - (float) (mValues[i] / mTop) * (base - top)); // something is not nothing
            float round = Math.min(Math.min(dp(4), width / 2), base - y);
            mPath.rewind();
            mPath.addRoundRect(new RectF(center - width / 2, y, center + width / 2, base), new float[]{round, round, round, round, 0, 0, 0, 0}, Path.Direction.CW);
            mPaint.setStyle(Paint.Style.FILL);
            mPaint.setColor(mAccent);
            if (mChosen >= 0 && i != mChosen) mPaint.setAlpha(90);
            canvas.drawPath(mPath, mPaint);
            mPaint.setAlpha(255);
        }

        String number = labelled >= 0 && mValues[labelled] > 0 ? ClaudedroidUsage.format(mValues[labelled], mInCost) : null;
        float half = 0, numberX = 0, numberY = 0;
        if (number != null) {
            mPaint.setTypeface(Typeface.DEFAULT_BOLD);
            half = mPaint.measureText(number) / 2 + dp(2);
            numberX = Math.max(left + half, Math.min(right - half, left + slot * (labelled + 0.5f)));
            numberY = base - (float) (mValues[labelled] / mTop) * (base - top) - dp(5);
            mPaint.setTypeface(Typeface.DEFAULT);
        }

        if (mLimit > 0) {
            float y = base - (float) (mLimit / mTop) * (base - top);
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(dp(1.5f));
            mPaint.setColor(mSecondary);
            mPaint.setPathEffect(new DashPathEffect(new float[]{dp(5), dp(4)}, 0));
            mPath.rewind();
            mPath.moveTo(left, y);
            mPath.lineTo(right, y);
            canvas.drawPath(mPath, mPaint);
            mPaint.setPathEffect(null);
            // Its name goes where it covers less: 1 is a column, and 2 the number of one.
            float name = mPaint.measureText(mLimitText) + dp(6);
            int atStart = 0, atEnd = 0;
            for (int i = 0; i < mValues.length; i++) {
                if (mValues[i] <= mLimit) continue;
                if (left + slot * i < left + name) atStart = 1;
                if (left + slot * (i + 1) > right - name) atEnd = 1;
            }
            if (number != null && Math.abs(numberY - y + dp(4)) < text + dp(2)) {
                if (numberX - half < left + name) atStart = 2;
                if (numberX + half > right - name) atEnd = 2;
            }
            boolean end = atEnd < atStart;
            text(canvas, mLimitText, end ? right - dp(2) : left + dp(2), y - dp(4), end ? Paint.Align.RIGHT : Paint.Align.LEFT, mSecondary, false);
        }
        if (number != null) text(canvas, number, numberX, numberY, Paint.Align.CENTER, mText, true);
    }

    /** With the card's color around, so it is read over a line or a column. */
    private void text(Canvas canvas, String text, float x, float y, Paint.Align align, int color, boolean bold) {
        mPaint.setTextSize(textSize());
        mPaint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        mPaint.setTextAlign(align);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeWidth(dp(3));
        mPaint.setStrokeJoin(Paint.Join.ROUND);
        mPaint.setColor(mSurface);
        canvas.drawText(text, x, y, mPaint);
        mPaint.setStyle(Paint.Style.FILL);
        mPaint.setColor(color);
        canvas.drawText(text, x, y, mPaint);
        mPaint.setTextAlign(Paint.Align.LEFT);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) return true; // a scroll cancels it
        if (event.getActionMasked() != MotionEvent.ACTION_UP) return super.onTouchEvent(event);
        mTouchX = event.getX();
        performClick();
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        int index = dayAt(mTouchX);
        if (index >= 0) mOnDay.onDay(index);
        return true;
    }

    /** The day at this place, or -1. */
    int dayAt(float x) {
        float left = left();
        if (x < left || x >= getWidth()) return -1;
        return Math.min(mValues.length - 1, (int) ((x - left) / (getWidth() - left) * mValues.length));
    }
}

package com.termux.app;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import androidx.core.util.Consumer;

import com.termux.R;

/**
 * Claudedroid: the bar of the effort's panel that turns Ultracode on. A tap lights it up from side
 * to side, and the panel stays where it is: the bar has the same size on and off.
 */
final class ClaudedroidUltracodeBar extends LinearLayout {

    private final GradientDrawable mBack = new GradientDrawable();
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArgbEvaluator mMix = new ArgbEvaluator();
    private final TextView mTitle, mText;
    private final View mKnob;
    private final int mOff, mTrack, mAccent, mOnAccent, mTitleOff, mTextOff;
    private boolean mOn;
    /** 0 off, 1 on; between them while it lights up. */
    private float mLight;
    private ValueAnimator mAnimator;

    ClaudedroidUltracodeBar(Context context, boolean on, Consumer<Boolean> changed) {
        super(context);
        mOff = ClaudedroidTheme.color(context, R.attr.cdBackground);
        mTrack = ClaudedroidTheme.color(context, R.attr.cdTrack);
        mAccent = ClaudedroidTheme.accent(context) | 0xFF000000;
        mOnAccent = ClaudedroidTheme.onAccent(context);
        mTitleOff = ClaudedroidTheme.color(context, R.attr.cdText);
        mTextOff = ClaudedroidTheme.color(context, R.attr.cdTextSecondary);
        mBack.setCornerRadius(dp(16));
        setBackground(mBack);
        setWillNotDraw(false);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(16), dp(14), dp(14), dp(14));

        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(VERTICAL);
        mTitle = text(16);
        mTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mTitle.setText(R.string.claudedroid_ultracode);
        labels.addView(mTitle);
        mText = text(13);
        mText.setText(R.string.claudedroid_ultracode_text);
        mText.setPadding(0, dp(2), 0, 0);
        labels.addView(mText);
        addView(labels, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        mKnob = new View(context) {
            @Override
            protected void onDraw(Canvas canvas) {
                float height = getHeight(), radius = height / 2, inset = dp(3);
                mPaint.setColor(mix(mTrack, (mOnAccent & 0xFFFFFF) | 0x55000000));
                canvas.drawRoundRect(0, 0, getWidth(), height, radius, radius, mPaint);
                mPaint.setColor(mix(mTextOff, mOnAccent));
                float from = rtl() ? getWidth() - radius : radius, to = getWidth() - from;
                canvas.drawCircle(from + (to - from) * mLight, radius, radius - inset, mPaint);
            }
        };
        LayoutParams knob = new LayoutParams(dp(46), dp(26));
        knob.setMarginStart(dp(14));
        addView(mKnob, knob);

        LayoutParams params = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        setLayoutParams(params);
        mOn = on;
        light(on ? 1 : 0);
        setOnClickListener(v -> {
            mOn = !mOn;
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            animateLight();
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
            changed.accept(mOn);
        });
    }

    boolean isOn() {
        return mOn;
    }

    private void animateLight() {
        if (mAnimator != null) mAnimator.cancel(); // tapped again: it goes back from where it was
        mAnimator = ValueAnimator.ofFloat(mLight, mOn ? 1 : 0).setDuration(380);
        mAnimator.addUpdateListener(animation -> light((float) animation.getAnimatedValue()));
        mAnimator.start();
    }

    private void light(float light) {
        mLight = light;
        mBack.setColor(light == 1 ? mAccent : mOff);
        mBack.setStroke(dp(1), mix(mTrack, mAccent));
        mTitle.setTextColor(mix(mTitleOff, mOnAccent));
        mText.setTextColor(mix(mTextOff, mOnAccent));
        invalidate();
        mKnob.invalidate();
    }

    /** The light, on its way over the bar. */
    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mLight == 0 || mLight == 1) return;
        float edge = getWidth() * mLight;
        canvas.save();
        if (rtl()) canvas.clipRect(getWidth() - edge, 0, getWidth(), getHeight());
        else canvas.clipRect(0, 0, edge, getHeight());
        mPaint.setColor(mAccent);
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), dp(16), dp(16), mPaint);
        canvas.restore();
    }

    /** For TalkBack it is a switch. */
    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(Switch.class.getName());
        info.setCheckable(true);
        info.setChecked(mOn);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mAnimator != null) mAnimator.cancel();
    }

    private int mix(int off, int on) {
        return (int) mMix.evaluate(mLight, off, on);
    }

    private boolean rtl() {
        return getLayoutDirection() == LAYOUT_DIRECTION_RTL;
    }

    private TextView text(int sp) {
        TextView view = new TextView(getContext());
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

package com.termux.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.termux.R;

/**
 * Claudedroid: the first-time tour of the chat. The screen goes dark except the button being
 * explained, with a card next to it (Next / Skip). Shown once; Settings > About shows it again.
 */
final class ClaudedroidTutorial {

    private static final String PREFS = "claudedroid_tutorial";
    private static final String KEY_DONE = "done";

    /** A step: the view to light up (0: none, the card in the middle), its title and text. */
    static final class Step {
        final int target, title, text;

        Step(int target, int title, int text) {
            this.target = target;
            this.title = title;
            this.text = text;
        }
    }

    static boolean isDone(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DONE, false);
    }

    static void setDone(Context context, boolean done) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DONE, done).apply();
    }

    private final Activity mActivity;
    private final Step[] mSteps;
    private final Runnable mOnEnd;
    private final FrameLayout mRoot;
    private Spotlight mSpotlight;
    private LinearLayout mCard;
    private int mIndex;

    private ClaudedroidTutorial(Activity activity, Step[] steps, Runnable onEnd) {
        mActivity = activity;
        mSteps = steps;
        mOnEnd = onEnd;
        mRoot = activity.findViewById(android.R.id.content);
    }

    /** Shows the tour over the activity; onEnd runs when it ends (finished or skipped). */
    static ClaudedroidTutorial show(Activity activity, Step[] steps, Runnable onEnd) {
        ClaudedroidTutorial tutorial = new ClaudedroidTutorial(activity, steps, onEnd);
        tutorial.start();
        return tutorial;
    }

    boolean isShowing() {
        return mSpotlight != null;
    }

    private void start() {
        coverScreen(true);
        mSpotlight = new Spotlight(mActivity);
        mRoot.addView(mSpotlight, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mSpotlight.setAlpha(0f);
        mSpotlight.animate().alpha(1f).setDuration(250).start();
        showStep(0);
    }

    /** The screen under the tour cannot be touched: with TalkBack either. */
    private void coverScreen(boolean covered) {
        mRoot.getChildAt(0).setImportantForAccessibility(covered ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    /** Ends it (Back, Skip or the last step). */
    void end() {
        if (mSpotlight == null) return;
        setDone(mActivity, true);
        coverScreen(false);
        View spotlight = mSpotlight, card = mCard;
        mSpotlight = null;
        mCard = null;
        spotlight.animate().alpha(0f).setDuration(200).withEndAction(() -> mRoot.removeView(spotlight)).start();
        if (card != null) card.animate().alpha(0f).setDuration(150).withEndAction(() -> mRoot.removeView(card)).start();
        mOnEnd.run();
    }

    private void showStep(int index) {
        mIndex = index;
        Step step = mSteps[index];
        View target = step.target == 0 ? null : mActivity.findViewById(step.target);
        if (target != null && (!target.isShown() || target.getWidth() == 0)) target = null;

        RectF hole = null;
        if (target != null) {
            int[] at = new int[2], root = new int[2];
            target.getLocationInWindow(at);
            mRoot.getLocationInWindow(root);
            float left = at[0] - root[0], top = at[1] - root[1];
            hole = new RectF(left - dp(6), top - dp(6), left + target.getWidth() + dp(6), top + target.getHeight() + dp(6));
        }
        mSpotlight.setHole(hole);

        if (mCard != null) mRoot.removeView(mCard);
        mCard = card(step, index);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = params.rightMargin = dp(20);
        if (hole == null) {
            params.gravity = Gravity.CENTER_VERTICAL;
        } else if (hole.centerY() < mRoot.getHeight() / 2f) {
            params.gravity = Gravity.TOP; // under the button
            params.topMargin = Math.round(hole.bottom + dp(14));
        } else {
            params.gravity = Gravity.BOTTOM; // above it
            params.bottomMargin = Math.round(mRoot.getHeight() - hole.top + dp(14));
        }
        mRoot.addView(mCard, params);
        mCard.setAlpha(0f);
        mCard.setTranslationY(dp(8));
        mCard.animate().alpha(1f).translationY(0).setDuration(220).start();
    }

    private LinearLayout card(Step step, int index) {
        LinearLayout card = new LinearLayout(mActivity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.claudedroid_panel);
        card.setElevation(dp(10));
        card.setPadding(dp(20), dp(16), dp(20), dp(12));
        card.setClickable(true); // taps on it do not reach the dark layer

        TextView counter = text(12, ClaudedroidTheme.color(mActivity, R.attr.cdTextSecondary));
        counter.setText(mActivity.getString(R.string.claudedroid_tutorial_step, index + 1, mSteps.length));
        card.addView(counter);

        TextView title = text(18, ClaudedroidTheme.color(mActivity, R.attr.cdText));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText(step.title);
        title.setPadding(0, dp(4), 0, dp(6));
        card.addView(title);

        TextView text = text(15, ClaudedroidTheme.color(mActivity, R.attr.cdText));
        text.setText(step.text);
        text.setLineSpacing(0, 1.15f);
        card.addView(text);

        LinearLayout buttons = new LinearLayout(mActivity);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(0, dp(14), 0, 0);
        boolean last = index == mSteps.length - 1;
        TextView skip = text(15, ClaudedroidTheme.color(mActivity, R.attr.cdTextSecondary));
        skip.setText(R.string.claudedroid_tutorial_skip);
        skip.setPadding(0, dp(10), dp(16), dp(10));
        skip.setOnClickListener(v -> end());
        skip.setVisibility(last ? View.INVISIBLE : View.VISIBLE);
        buttons.addView(skip);
        buttons.addView(new View(mActivity), new LinearLayout.LayoutParams(0, 1, 1));
        if (index > 0) {
            TextView back = text(15, ClaudedroidTheme.accent(mActivity));
            back.setText(R.string.claudedroid_tutorial_back);
            back.setPadding(dp(16), dp(10), dp(16), dp(10));
            back.setOnClickListener(v -> showStep(mIndex - 1));
            buttons.addView(back);
        }
        TextView next = text(15, ClaudedroidTheme.onAccent(mActivity));
        next.setTypeface(Typeface.DEFAULT_BOLD);
        next.setText(last ? R.string.claudedroid_tutorial_done : R.string.claudedroid_tutorial_next);
        next.setBackgroundResource(R.drawable.claudedroid_lock_button);
        next.setPadding(dp(22), dp(10), dp(22), dp(10));
        next.setOnClickListener(v -> {
            if (mIndex >= mSteps.length - 1) end();
            else showStep(mIndex + 1);
        });
        buttons.addView(next);
        card.addView(buttons);
        return card;
    }

    private TextView text(int sp, int color) {
        TextView view = new TextView(mActivity);
        view.setTextSize(sp);
        view.setTextColor(color);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * mActivity.getResources().getDisplayMetrics().density);
    }

    /** The dark layer with a lit hole (and an orange ring) around the button being explained. */
    private static final class Spotlight extends View {
        private final Paint mDim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();
        @Nullable private RectF mHole;

        Spotlight(Context context) {
            super(context);
            mDim.setColor(0xC8000000);
            mRing.setStyle(Paint.Style.STROKE);
            mRing.setStrokeWidth(2.5f * context.getResources().getDisplayMetrics().density);
            mRing.setColor(ClaudedroidTheme.accent(context));
            setElevation(9 * context.getResources().getDisplayMetrics().density); // over the panel and the chat
        }

        void setHole(@Nullable RectF hole) {
            mHole = hole;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            mPath.reset();
            mPath.setFillType(Path.FillType.EVEN_ODD);
            mPath.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
            if (mHole != null) {
                float radius = Math.min(mHole.width(), mHole.height()) / 2f;
                mPath.addRoundRect(mHole, radius, radius, Path.Direction.CW);
            }
            canvas.drawPath(mPath, mDim);
            if (mHole != null) {
                float radius = Math.min(mHole.width(), mHole.height()) / 2f;
                canvas.drawRoundRect(mHole, radius, radius, mRing);
            }
        }

        /** The tour is done with its buttons: the rest of the screen waits. */
        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return true;
        }
    }
}

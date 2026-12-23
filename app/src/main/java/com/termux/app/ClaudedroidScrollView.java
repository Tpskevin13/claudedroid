package com.termux.app;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ScrollView;

import androidx.annotation.Nullable;

/**
 * Claudedroid: the messages. The last lines on screen stay in sight when there is less room, or
 * more again: the keyboard, a longer text in the box, the phone turned.
 */
public final class ClaudedroidScrollView extends ScrollView {

    /** Of the last layout: this view, and the height of all the messages. */
    private int mWidth, mHeight, mContent;
    /** How tall it gets with what is inside, then it scrolls. 0 = no limit. */
    private int mMaxHeight;

    public ClaudedroidScrollView(Context context, @Nullable AttributeSet attributes) {
        super(context, attributes);
    }

    void setMaxHeight(int height) {
        mMaxHeight = height;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        if (mMaxHeight > 0 && (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED || MeasureSpec.getSize(heightSpec) > mMaxHeight))
            heightSpec = MeasureSpec.makeMeasureSpec(mMaxHeight, MeasureSpec.AT_MOST);
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int y = getScrollY(); // before Android limits it to the new height: at the end, with more room, it would move twice
        super.onLayout(changed, left, top, right, bottom);
        int width = right - left, height = bottom - top;
        int content = getChildCount() == 0 ? 0 : getChildAt(0).getHeight();
        if (mHeight > 0 && width != mWidth) { // turned: the lines are others
            if (mContent - mHeight - y < mHeight / 5) scrollTo(0, content);
        } else if (mHeight > 0 && height != mHeight) {
            scrollTo(0, y + mHeight - height);
        }
        mWidth = width;
        mHeight = height;
        mContent = content;
    }
}

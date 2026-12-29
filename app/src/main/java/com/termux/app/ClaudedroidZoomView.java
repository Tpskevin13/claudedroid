package com.termux.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

import androidx.annotation.Nullable;

/** Claudedroid: a picture that is seen whole, and closer with two fingers or a double tap. */
@SuppressLint("AppCompatCustomView")
final class ClaudedroidZoomView extends ImageView {

    interface Listener {
        void onTap();
        /** A swipe with the whole picture on screen: 1 for the next one, -1 for the one before. */
        void onSwipe(int direction);
    }

    private static final float MAX_ZOOM = 8, DOUBLE_TAP_ZOOM = 3;

    private final Matrix mMatrix = new Matrix();
    private final GestureDetector mGestures;
    private final ScaleGestureDetector mScales;
    /** 1: whole. */
    private float mZoom = 1;
    /** Where the picture is, from the middle. */
    private float mX, mY;

    ClaudedroidZoomView(Context context, Listener listener) {
        super(context);
        setScaleType(ScaleType.MATRIX);
        mScales = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                zoom(mZoom * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
        mGestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                performClick();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                zoom(mZoom > 1 ? 1 : DOUBLE_TAP_ZOOM, e.getX(), e.getY());
                return true;
            }

            @Override
            public boolean onScroll(@Nullable MotionEvent from, MotionEvent to, float x, float y) {
                if (mZoom <= 1) return false;
                mX -= x;
                mY -= y;
                place();
                return true;
            }

            @Override
            public boolean onFling(@Nullable MotionEvent from, MotionEvent to, float x, float y) {
                if (mZoom > 1 || Math.abs(x) < 2 * Math.abs(y)) return false;
                listener.onSwipe(x < 0 ? 1 : -1);
                return true;
            }
        });
        setOnClickListener(v -> listener.onTap());
    }

    @SuppressLint("ClickableViewAccessibility") // onSingleTapConfirmed calls performClick
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        mScales.onTouchEvent(event);
        if (!mScales.isInProgress()) mGestures.onTouchEvent(event);
        return true;
    }

    @Override
    public void setImageDrawable(@Nullable Drawable drawable) {
        super.setImageDrawable(drawable);
        mZoom = 1;
        mX = mY = 0;
        if (mMatrix != null) place(); // null: called by the constructor
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        place();
    }

    /** What is under these fingers stays there. */
    private void zoom(float zoom, float x, float y) {
        zoom = Math.max(1, Math.min(MAX_ZOOM, zoom));
        float change = zoom / mZoom, fromX = x - getWidth() / 2f, fromY = y - getHeight() / 2f;
        mX = fromX - (fromX - mX) * change;
        mY = fromY - (fromY - mY) * change;
        mZoom = zoom;
        place();
    }

    private void place() {
        Drawable picture = getDrawable();
        if (picture == null || picture.getIntrinsicWidth() <= 0 || getWidth() == 0) return;
        float width = picture.getIntrinsicWidth(), height = picture.getIntrinsicHeight();
        float scale = Math.min(getWidth() / width, getHeight() / height) * mZoom;
        // Never past its edge.
        float maxX = Math.max(0, (width * scale - getWidth()) / 2), maxY = Math.max(0, (height * scale - getHeight()) / 2);
        mX = Math.max(-maxX, Math.min(maxX, mX));
        mY = Math.max(-maxY, Math.min(maxY, mY));
        mMatrix.setScale(scale, scale);
        mMatrix.postTranslate((getWidth() - width * scale) / 2 + mX, (getHeight() - height * scale) / 2 + mY);
        setImageMatrix(mMatrix);
    }
}

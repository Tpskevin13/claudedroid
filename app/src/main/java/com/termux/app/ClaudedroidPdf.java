package com.termux.app;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.ListView;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Claudedroid: the pages of a PDF, one under the other, for the preview of files. Android draws them
 * ({@link PdfRenderer}, one page at a time): on another thread, and only the ones on screen.
 */
final class ClaudedroidPdf extends HorizontalScrollView {

    interface Listener {
        /** @param page the first one on screen, from 1 */
        void onPage(int page, int count);
        /** @param locked it has a password; otherwise it is damaged */
        void onFailed(boolean locked);
    }

    /** What the pages kept in memory take at most, in KB. */
    private static final int MEMORY = (int) Math.min(96 * 1024, Runtime.getRuntime().maxMemory() / 1024 / 4);
    /** A page as tall as this many times its width is not a page. */
    private static final float MAX_RATIO = 6;

    private final Activity mActivity;
    private final Listener mListener;
    private final ListView mList;
    private final Pages mPages = new Pages();
    private final ExecutorService mWorker = Executors.newSingleThreadExecutor();
    /** Used on the worker thread only. */
    @Nullable private PdfRenderer mRenderer;
    @Nullable private ParcelFileDescriptor mFile;
    /** Height over width of each page, to have its place before drawing it. */
    private float[] mRatios = new float[0];
    private int mZoom = 1;
    /** The width there is on screen. */
    private int mWidth;
    /** Goes up when the pages change (another size, read again): what was being drawn no longer counts. */
    private int mGeneration;
    private volatile boolean mClosed;

    ClaudedroidPdf(Activity activity, Listener listener) {
        super(activity);
        mActivity = activity;
        mListener = listener;
        mList = new ListView(activity) {
            /** As wide as the zoom says: what it is in lets it have any width. */
            @Override
            protected void onMeasure(int width, int height) {
                super.onMeasure(MeasureSpec.makeMeasureSpec(mWidth * mZoom, MeasureSpec.EXACTLY), height);
            }
        };
        mList.setDivider(null);
        mList.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        mList.setAdapter(mPages);
        mList.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {}
            @Override
            public void onScroll(AbsListView view, int first, int visible, int total) {
                if (total > 0) mListener.onPage(Math.min(first + 1, total), total);
            }
        });
        addView(mList, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    static boolean isPdf(File file) {
        byte[] start = new byte[5];
        try (FileInputStream in = new FileInputStream(file)) {
            return in.read(start) == 5 && start[0] == '%' && start[1] == 'P' && start[2] == 'D' && start[3] == 'F' && start[4] == '-';
        } catch (IOException e) {
            return false;
        }
    }

    /** Opens the file, or reads it again. */
    void show(File file) {
        mWorker.execute(() -> {
            closeFile();
            float[] ratios;
            try {
                mFile = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                mRenderer = new PdfRenderer(mFile);
                ratios = new float[mRenderer.getPageCount()];
                for (int i = 0; i < ratios.length; i++)
                    try (PdfRenderer.Page page = mRenderer.openPage(i)) {
                        ratios[i] = Math.min(MAX_RATIO, page.getHeight() / (float) Math.max(1, page.getWidth()));
                    }
            } catch (Exception e) { // SecurityException: with a password
                Logger.logError("ClaudedroidPdf", "Could not open the PDF: " + e.getMessage());
                closeFile();
                mActivity.runOnUiThread(() -> {
                    if (!mClosed) mListener.onFailed(e instanceof SecurityException);
                });
                return;
            }
            mActivity.runOnUiThread(() -> {
                if (mClosed) return;
                mRatios = ratios;
                changed();
            });
        });
    }

    /** From the width of the screen to twice as big, and back. */
    void zoom() {
        if (mRatios.length == 0) return;
        int page = mList.getFirstVisiblePosition();
        mZoom = mZoom == 1 ? 2 : 1;
        mList.requestLayout();
        changed();
        mList.post(() -> mList.setSelection(page));
    }

    private void changed() {
        mGeneration++;
        mPages.drawn.evictAll();
        mPages.drawing.clear();
        mPages.notifyDataSetChanged();
    }

    @Override
    protected void onMeasure(int width, int height) {
        mWidth = MeasureSpec.getSize(width);
        super.onMeasure(width, height);
    }

    /** Another width (the phone was turned): the pages are drawn again. */
    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (width != oldWidth) post(this::changed);
    }

    void close() {
        mClosed = true;
        mWorker.execute(this::closeFile);
        mWorker.shutdown(); // after what it is doing, and closing the file
    }

    private void closeFile() {
        if (mRenderer != null) mRenderer.close(); // the file too
        else if (mFile != null) try { mFile.close(); } catch (IOException ignored) {}
        mRenderer = null;
        mFile = null;
    }

    private final class Pages extends BaseAdapter {
        /** The last ones drawn, up to a few screens of memory. */
        final LruCache<Integer, Bitmap> drawn = new LruCache<Integer, Bitmap>(MEMORY) {
            @Override
            protected int sizeOf(Integer page, Bitmap picture) {
                return picture.getByteCount() / 1024;
            }
        };
        final Set<Integer> drawing = new HashSet<>();

        @Override public int getCount() { return mRatios.length; }
        @Override public Object getItem(int page) { return page; }
        @Override public long getItemId(int page) { return page; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int page) { return false; }

        @Override
        public View getView(int page, View old, ViewGroup parent) {
            int gap = ClaudedroidViews.dp(mActivity, 6);
            ImageView view = old instanceof ImageView ? (ImageView) old : new ImageView(mActivity);
            view.setScaleType(ImageView.ScaleType.FIT_XY);
            view.setPadding(0, 0, 0, gap);
            view.setContentDescription(mActivity.getString(R.string.claudedroid_preview_page, page + 1, getCount()));
            int width = mWidth * mZoom;
            view.setLayoutParams(new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(width * mRatios[page]) + gap));
            Bitmap picture = drawn.get(page);
            if (picture != null) view.setImageBitmap(picture);
            else {
                view.setImageDrawable(new android.graphics.drawable.ColorDrawable(Color.WHITE)); // the paper, meanwhile
                draw(page, width);
            }
            return view;
        }

        private void draw(int page, int fullWidth) {
            if (mClosed || fullWidth < 2 || !drawing.add(page)) return;
            // At most a third of the memory each, or two pages would not fit at once: a smaller picture, stretched.
            double pixels = fullWidth * (double) fullWidth * mRatios[page], most = MEMORY * 1024.0 / 4 / 3;
            int width = (int) (fullWidth * Math.min(1, Math.sqrt(most / pixels)));
            int generation = mGeneration, height = Math.max(1, Math.round(width * mRatios[page]));
            try {
                mWorker.execute(() -> {
                    Bitmap picture = null;
                    // Its place on the list may have gone by already, in a long one.
                    if (mRenderer != null && page < mRenderer.getPageCount() && !mClosed) {
                        try (PdfRenderer.Page source = mRenderer.openPage(page)) {
                            picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                            picture.eraseColor(Color.WHITE); // a PDF has no paper of its own
                            source.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        } catch (Exception | OutOfMemoryError e) {
                            Logger.logError("ClaudedroidPdf", "Could not draw page " + (page + 1) + ": " + e.getMessage());
                            picture = null;
                        }
                    }
                    Bitmap result = picture;
                    mActivity.runOnUiThread(() -> {
                        if (mClosed || generation != mGeneration) return;
                        if (result == null) return; // it stays blank, and is not tried again and again
                        drawing.remove(page);
                        drawn.put(page, result);
                        if (page >= mList.getFirstVisiblePosition() && page <= mList.getLastVisiblePosition()) notifyDataSetChanged();
                    });
                });
            } catch (RejectedExecutionException ignored) {} // closed
        }
    }
}

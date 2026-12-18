package com.termux.app;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.termux.R;

/**
 * Claudedroid: a panel that slides up from the bottom, in the theme's colors, with a title and
 * a list of options (a name, a description and a check on the selected one). Used for the model,
 * the permission mode, pictures, earlier chats, projects and the message menu.
 */
final class ClaudedroidSheet {

    private final Activity mActivity;
    private final Dialog mDialog;
    private final LinearLayout mList;
    private final TextView mTitle;

    ClaudedroidSheet(Activity activity, @Nullable CharSequence title) {
        mActivity = activity;
        mDialog = new Dialog(activity, R.style.Theme_Claudedroid_Sheet);
        mDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(mDialog.getContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.claudedroid_sheet);
        root.setPadding(dp(12), dp(10), dp(12), dp(16));

        View handle = new View(mDialog.getContext());
        handle.setBackgroundResource(R.drawable.claudedroid_sheet_handle);
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(36), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(10);
        root.addView(handle, handleParams);

        mTitle = text(18, R.attr.cdText);
        mTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mTitle.setPadding(dp(12), dp(4), dp(12), dp(10));
        mTitle.setText(title);
        mTitle.setVisibility(title == null ? View.GONE : View.VISIBLE);
        root.addView(mTitle);

        mList = new LinearLayout(mDialog.getContext());
        mList.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(mDialog.getContext());
        scroll.addView(mList);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mDialog.setContentView(root);

        Window window = mDialog.getWindow();
        if (window != null) {
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        // At most 75% of the screen: longer lists scroll.
        int max = activity.getResources().getDisplayMetrics().heightPixels * 3 / 4;
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (scroll.getHeight() > max) scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, max));
        });
    }

    /**
     * An option. A tap runs the action and closes the panel.
     *
     * @param description shown under the name, or null.
     */
    ClaudedroidSheet option(CharSequence name, @Nullable CharSequence description, boolean selected, Runnable action) {
        View row = row(name, description, selected, R.attr.cdText);
        row.setOnClickListener(v -> {
            mDialog.dismiss();
            action.run();
        });
        return this;
    }

    /** An option with a long-press action too (the panel stays open for it). */
    ClaudedroidSheet option(CharSequence name, @Nullable CharSequence description, boolean selected, Runnable action, Runnable longPress) {
        option(name, description, selected, action);
        mList.getChildAt(mList.getChildCount() - 1).setOnLongClickListener(v -> {
            longPress.run();
            return true;
        });
        return this;
    }

    /** An action in orange ("+ New project"...). */
    ClaudedroidSheet action(CharSequence name, Runnable action) {
        View row = row(name, null, false, 0);
        row.setOnClickListener(v -> {
            mDialog.dismiss();
            action.run();
        });
        return this;
    }

    /** A small gray heading or note between options. */
    ClaudedroidSheet note(CharSequence value) {
        TextView note = text(13, R.attr.cdTextSecondary);
        note.setText(value);
        note.setPadding(dp(12), dp(12), dp(12), dp(6));
        mList.addView(note);
        return this;
    }

    void show() {
        mDialog.show();
    }

    void dismiss() {
        mDialog.dismiss();
    }

    boolean isShowing() {
        return mDialog.isShowing();
    }

    private View row(CharSequence name, @Nullable CharSequence description, boolean selected, int nameColor) {
        LinearLayout row = new LinearLayout(mDialog.getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(selected ? R.drawable.claudedroid_sheet_option_selected : R.drawable.claudedroid_sheet_option);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.setMinimumHeight(dp(52));

        LinearLayout labels = new LinearLayout(mDialog.getContext());
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(16, nameColor);
        title.setText(name);
        if (selected) title.setTypeface(Typeface.DEFAULT_BOLD);
        labels.addView(title);
        if (description != null && description.length() > 0) {
            TextView text = text(13, R.attr.cdTextSecondary);
            text.setText(description);
            text.setPadding(0, dp(2), 0, 0);
            labels.addView(text);
        }
        row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        if (selected) {
            TextView check = text(18, 0);
            check.setText("✓");
            check.setPadding(dp(12), 0, 0, 0);
            row.addView(check);
        }

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(4);
        mList.addView(row, params);
        return row;
    }

    /** @param color a theme attribute, or 0 for orange. */
    private TextView text(int sp, int color) {
        TextView view = new TextView(mDialog.getContext());
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color == 0 ? mActivity.getColor(R.color.claudedroid_orange) : ClaudedroidTheme.color(mDialog.getContext(), color));
        return view;
    }

    private int dp(int value) {
        return Math.round(value * mActivity.getResources().getDisplayMetrics().density);
    }
}

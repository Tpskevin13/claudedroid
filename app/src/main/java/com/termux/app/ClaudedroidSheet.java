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
import android.widget.ImageView;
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
    private final LinearLayout mRoot;
    /** The search box, when there is one. */
    private android.widget.EditText mSearch;
    /** Rows that a search filters, with the text it looks in. */
    private final java.util.Map<View, String> mSearchable = new java.util.LinkedHashMap<>();

    ClaudedroidSheet(Activity activity, @Nullable CharSequence title) {
        mActivity = activity;
        mDialog = new Dialog(activity, R.style.Theme_Claudedroid_Sheet);
        mDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = mRoot = new LinearLayout(mDialog.getContext()) {
            /** At most 85% of the screen, and never under the keyboard: a longer list scrolls. */
            @Override
            protected void onMeasure(int width, int height) {
                int max = getResources().getDisplayMetrics().heightPixels * 17 / 20;
                if (MeasureSpec.getMode(height) == MeasureSpec.UNSPECIFIED || MeasureSpec.getSize(height) > max)
                    height = MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST);
                super.onMeasure(width, height);
            }
        };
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

    /**
     * A search box above the options: it hides the rows (marked with {@link #searchText}) that do
     * not contain what is typed.
     */
    ClaudedroidSheet search(CharSequence hint) {
        android.widget.EditText box = mSearch = new android.widget.EditText(mDialog.getContext());
        box.setHint(hint);
        box.setSingleLine(true);
        box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        box.setTextColor(ClaudedroidTheme.color(mDialog.getContext(), R.attr.cdText));
        box.setHintTextColor(ClaudedroidTheme.color(mDialog.getContext(), R.attr.cdTextSecondary));
        box.setBackgroundResource(R.drawable.claudedroid_input);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));
        box.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(android.text.Editable text) {
                String query = ClaudedroidText.fold(text.toString().trim());
                for (java.util.Map.Entry<View, String> row : mSearchable.entrySet())
                    row.getKey().setVisibility(query.isEmpty() || row.getValue().contains(query) ? View.VISIBLE : View.GONE);
            }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(4), 0, dp(4), dp(10));
        mRoot.addView(box, mRoot.indexOfChild(mTitle) + 1, params);
        return this;
    }

    /**
     * The search goes on with the "/" being written in a box: the keyboard stays open, the keys
     * pressed before this panel had it are taken from there, and Enter chooses the first row left.
     *
     * @param closed called with the search's text when the panel is closed without choosing.
     */
    ClaudedroidSheet typingFrom(android.widget.EditText from, androidx.core.util.Consumer<String> closed) {
        android.text.TextWatcher move = new android.text.TextWatcher() {
            private int mMoved;
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(android.text.Editable text) {
                if (!mDialog.isShowing() || text.length() == 0) return;
                String keys = text.toString();
                text.clear();
                mSearch.getText().insert(Math.min(mMoved, mSearch.length()), keys);
                mMoved += keys.length();
            }
        };
        from.addTextChangedListener(move);
        mDialog.setOnDismissListener(dialog -> from.removeTextChangedListener(move));
        mSearch.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        mSearch.setOnEditorActionListener((view, action, event) -> {
            boolean pressed = event == null || event.getAction() == android.view.KeyEvent.ACTION_DOWN;
            if (!pressed || mSearch.length() == 0) return true;
            String name = "/" + ClaudedroidText.fold(mSearch.getText().toString().trim());
            View first = null;
            for (java.util.Map.Entry<View, String> row : mSearchable.entrySet()) {
                if (row.getKey().getVisibility() != View.VISIBLE) continue;
                boolean named = row.getValue().startsWith(name); // before one that only mentions it
                if (first == null || named) first = row.getKey();
                if (named) break;
            }
            if (first != null) first.performClick();
            else mDialog.cancel(); // none: what was typed is the message
            return true;
        });
        mSearch.requestFocus();
        if (mDialog.getWindow() != null)
            mDialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        mDialog.setOnCancelListener(dialog -> closed.accept(mSearch.getText().toString()));
        return this;
    }

    /** What the search looks in for the last option added. */
    ClaudedroidSheet searchText(String text) {
        mSearchable.put(mList.getChildAt(mList.getChildCount() - 1), ClaudedroidText.fold(text));
        return this;
    }

    /** An icon before the last option or action added (orange, or in the theme color attr given). */
    ClaudedroidSheet icon(int drawable) {
        return icon(drawable, 0);
    }

    ClaudedroidSheet icon(int drawable, int colorAttr) {
        LinearLayout row = (LinearLayout) mList.getChildAt(mList.getChildCount() - 1);
        ImageView icon = new ImageView(mDialog.getContext());
        icon.setImageDrawable(colorAttr == 0 ? mActivity.getDrawable(drawable)
            : ClaudedroidTheme.icon(mActivity, drawable, ClaudedroidTheme.color(mDialog.getContext(), colorAttr)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(22), dp(22));
        params.setMarginEnd(dp(14));
        row.addView(icon, 0, params);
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

    /** Something else than options, that whoever adds it draws. */
    ClaudedroidSheet view(View view) {
        mList.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return this;
    }

    /** The same, above the options. */
    ClaudedroidSheet first(View view) {
        mList.addView(view, 0);
        return this;
    }

    void show() {
        if (mActivity.isFinishing() || mActivity.isDestroyed()) return; // it was being prepared and the screen closed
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
            ImageView check = new ImageView(mDialog.getContext());
            check.setImageResource(R.drawable.claudedroid_ic_check);
            LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(dp(22), dp(22));
            checkParams.setMarginStart(dp(12));
            row.addView(check, checkParams);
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
        view.setTextColor(color == 0 ? ClaudedroidTheme.accent(mActivity) : ClaudedroidTheme.color(mDialog.getContext(), color));
        return view;
    }

    private int dp(int value) {
        return Math.round(value * mActivity.getResources().getDisplayMetrics().density);
    }
}

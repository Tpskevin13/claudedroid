package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.termux.R;

/**
 * Claudedroid: a screen made in code (Git, the file editor, usage): a bar with close, a title, a
 * line under it and buttons, and the content below. In the app's theme and language, behind its lock.
 */
abstract class ClaudedroidScreen extends Activity {

    private LinearLayout mBar;
    private TextView mTitle;
    private TextView mSubtitle;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ClaudedroidTheme.apply(this);
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ClaudedroidSecurity.onResume(this); // the app lock covers this screen too
    }

    @Override
    protected void onPause() {
        super.onPause();
        ClaudedroidSecurity.onPause(this);
    }

    /** The screen with its bar and nothing else: the content is added to it. */
    LinearLayout createScreen(CharSequence title) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        mBar = new LinearLayout(this);
        mBar.setGravity(Gravity.CENTER_VERTICAL);
        mBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        addButton(R.drawable.claudedroid_ic_close, R.string.claudedroid_close, this::onBackPressed);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        mTitle = ClaudedroidViews.newText(this, 16, R.attr.cdText);
        mTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mSubtitle = ClaudedroidViews.newText(this, 12, R.attr.cdTextSecondary);
        for (TextView text : new TextView[]{mTitle, mSubtitle}) {
            text.setSingleLine(true);
            text.setEllipsize(text == mTitle ? TextUtils.TruncateAt.END : TextUtils.TruncateAt.MIDDLE);
            titles.addView(text);
        }
        mTitle.setText(title);
        mSubtitle.setVisibility(View.GONE);
        mBar.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(mBar, ClaudedroidViews.matchWidth());
        setContentView(root);
        ClaudedroidTheme.paintContent(this);
        return root;
    }

    void setTitles(CharSequence title, @Nullable CharSequence subtitle) {
        mTitle.setText(title);
        mSubtitle.setText(subtitle);
        mSubtitle.setVisibility(TextUtils.isEmpty(subtitle) ? View.GONE : View.VISIBLE);
    }

    /** A button at the end of the bar. */
    ImageButton addButton(int icon, int description, Runnable action) {
        ImageButton button = new ImageButton(this, null, android.R.attr.borderlessButtonStyle);
        button.setImageDrawable(ClaudedroidTheme.icon(this, icon, ClaudedroidTheme.color(this, R.attr.cdText)));
        button.setContentDescription(getString(description));
        button.setOnClickListener(v -> action.run());
        button.setPadding(dp(10), dp(10), dp(10), dp(10));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mBar.addView(button, new LinearLayout.LayoutParams(dp(44), dp(44)));
        return button;
    }

    /** A line of the content: an icon (0: none), a title and what is under it (or null). */
    LinearLayout newRow(int icon, CharSequence title, @Nullable CharSequence text, @Nullable Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setBackgroundResource(R.drawable.claudedroid_drawer_row); // before the padding: its inset would replace it
        row.setPadding(dp(20), dp(8), dp(20), dp(8));
        if (action != null) row.setOnClickListener(v -> action.run());
        if (icon != 0) {
            ImageView image = new ImageView(this);
            image.setImageDrawable(ClaudedroidTheme.icon(this, icon, ClaudedroidTheme.color(this, R.attr.cdText)));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(22), dp(22));
            params.setMarginEnd(dp(16));
            row.addView(image, params);
        }
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView first = ClaudedroidViews.newText(this, 15, R.attr.cdText);
        first.setText(title);
        texts.addView(first);
        if (!TextUtils.isEmpty(text)) {
            TextView second = ClaudedroidViews.newText(this, 12, R.attr.cdTextSecondary);
            second.setText(text);
            texts.addView(second);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    /** The name of a part of the content. */
    TextView newHeader(CharSequence title) {
        TextView header = ClaudedroidViews.newText(this, 12, R.attr.cdTextSecondary);
        header.setText(title);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setAllCaps(true);
        ClaudedroidViews.heading(header);
        header.setPadding(dp(20), dp(18), dp(20), dp(6));
        return header;
    }

    /** Under the bar, while something is running: it is there all the time, and only seen then. */
    ProgressBar newProgress() {
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(ClaudedroidTheme.accent(this)));
        progress.setVisibility(View.INVISIBLE);
        return progress;
    }

    TextView newNote(CharSequence text) {
        TextView note = ClaudedroidViews.newText(this, 14, R.attr.cdTextSecondary);
        note.setText(text);
        note.setPadding(dp(20), dp(6), dp(20), dp(6));
        return note;
    }

    /** A line for {@link #addMain}, {@link #addChip} and {@link #addChoice}. */
    LinearLayout newButtons() {
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(dp(16), dp(8), dp(16), dp(6));
        return buttons;
    }

    void addMain(LinearLayout buttons, String text, Runnable action) {
        Button button = ClaudedroidViews.newButton(this, 0, R.attr.cdText);
        button.setText(text);
        button.setTextColor(ClaudedroidTheme.onAccent(this));
        button.setBackgroundResource(R.drawable.claudedroid_lock_button);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(20), 0, dp(20), 0);
        button.setOnClickListener(v -> action.run());
        addTo(buttons, button);
    }

    void addChip(LinearLayout buttons, int icon, String text, Runnable action) {
        TextView chip = newChip(text, action);
        chip.setCompoundDrawablesRelative(ClaudedroidViews.small(this, icon, R.attr.cdText), null, null, null);
        chip.setCompoundDrawablePadding(dp(6));
        addTo(buttons, chip);
    }

    /** One of several to choose from. */
    void addChoice(LinearLayout buttons, String text, boolean chosen, Runnable action) {
        TextView chip = newChip(text, action);
        chip.setSelected(chosen);
        if (chosen) {
            chip.setTextColor(ClaudedroidTheme.accent(this));
            chip.setTypeface(Typeface.DEFAULT_BOLD);
        }
        addTo(buttons, chip);
    }

    private TextView newChip(String text, Runnable action) {
        TextView chip = ClaudedroidViews.newText(this, 14, R.attr.cdText);
        chip.setText(text);
        chip.setGravity(Gravity.CENTER);
        chip.setBackgroundResource(R.drawable.claudedroid_chip_outline);
        chip.setPadding(dp(14), 0, dp(16), 0);
        chip.setOnClickListener(v -> action.run());
        return chip;
    }

    private void addTo(LinearLayout buttons, View button) {
        button.setMinimumHeight(dp(40)); // higher when the phone's letter is big
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginEnd(dp(8));
        buttons.addView(button, params);
    }

    int dp(int value) {
        return ClaudedroidViews.dp(this, value);
    }
}

package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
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
        header.setPadding(dp(20), dp(18), dp(20), dp(6));
        return header;
    }

    int dp(int value) {
        return ClaudedroidViews.dp(this, value);
    }
}

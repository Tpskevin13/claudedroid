package com.termux.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.termux.R;

/**
 * Claudedroid: the small pieces that screens built in code share: sizes, texts, buttons and icons
 * in the theme's colors.
 */
final class ClaudedroidViews {

    private ClaudedroidViews() {}

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** @param color a theme attribute (R.attr.cdText...) or the orange color resource. */
    static int resolve(Context context, int color) {
        return color == R.color.claudedroid_orange ? ClaudedroidTheme.accent(context) : ClaudedroidTheme.color(context, color);
    }

    /** @param color as in {@link #resolve} */
    static TextView newText(Context context, int sp, int color) {
        TextView text = new TextView(context);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        text.setTextColor(resolve(context, color));
        return text;
    }

    /** @param text a string, or 0 to set it later. @param color as in {@link #resolve} */
    static Button newButton(Context context, int text, int color) {
        Button button = new Button(context, null, android.R.attr.borderlessButtonStyle);
        if (text != 0) button.setText(text);
        button.setTextColor(resolve(context, color));
        button.setAllCaps(false);
        return button;
    }

    /** An icon at text size, for chips and options (colorAttr 0: orange). */
    static android.graphics.drawable.Drawable small(Context context, int drawable, int colorAttr) {
        android.graphics.drawable.Drawable icon = colorAttr == 0 ? context.getDrawable(drawable).mutate()
            : ClaudedroidTheme.icon(context, drawable, ClaudedroidTheme.color(context, colorAttr));
        icon.setBounds(0, 0, dp(context, 18), dp(context, 18));
        return icon;
    }

    /** A small arrow at the end of a button that opens a list (colorAttr 0: orange). */
    static void chevron(TextView view, int colorAttr) {
        view.setCompoundDrawablePadding(dp(view.getContext(), 2));
        android.graphics.drawable.Drawable icon = small(view.getContext(), R.drawable.claudedroid_ic_chevron_down, colorAttr);
        icon.setBounds(0, 0, dp(view.getContext(), 14), dp(view.getContext(), 14));
        view.setCompoundDrawablesRelative(null, null, icon, null);
    }

    static LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** The name of a part of a screen: with TalkBack one goes from one to the next. */
    static void heading(View view) {
        androidx.core.view.ViewCompat.setAccessibilityHeading(view, true);
    }

    /** What TalkBack says before a text (who wrote it), and what keeping it pressed does. The text itself stays the same. */
    static void say(TextView view, String before, String longPress) {
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setText(android.text.TextUtils.concat(before, ": ", view.getText()));
                info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                    android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, longPress));
            }
        });
    }

    /** In the browser, or the address on screen when there is none. */
    static void openUrl(Context context, String url) {
        try {
            context.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            android.widget.Toast.makeText(context, url, android.widget.Toast.LENGTH_LONG).show();
        }
    }

    static void copy(Context context, String label, String text) {
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText(label, text));
    }
}

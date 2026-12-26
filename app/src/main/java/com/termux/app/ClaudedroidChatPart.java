package com.termux.app;

import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Claudedroid: a part of the chat screen (its side menu, its messages...), kept in a class of its
 * own. It has the screen, the chat and short names for what every part draws with.
 */
abstract class ClaudedroidChatPart {

    final ClaudedroidChatActivity mActivity;
    /** The chat on screen: another one can take its place ({@link #setChat}). */
    ClaudedroidChat mChat;

    ClaudedroidChatPart(ClaudedroidChatActivity activity, ClaudedroidChat chat) {
        mActivity = activity;
        mChat = chat;
    }

    void setChat(ClaudedroidChat chat) {
        mChat = chat;
    }

    final String getString(int text) {
        return mActivity.getString(text);
    }

    final String getString(int text, Object... arguments) {
        return mActivity.getString(text, arguments);
    }

    final int dp(int value) {
        return ClaudedroidViews.dp(mActivity, value);
    }

    /** @param color a theme attribute (R.attr.cdText...) or the orange color resource. */
    final TextView newText(int sp, int color) {
        return ClaudedroidViews.newText(mActivity, sp, color);
    }

    final Button newButton(int text, int color) {
        return ClaudedroidViews.newButton(mActivity, text, color);
    }

    /** An icon at text size (colorAttr 0: orange). */
    final android.graphics.drawable.Drawable small(int drawable, int colorAttr) {
        return ClaudedroidViews.small(mActivity, drawable, colorAttr);
    }

    static LinearLayout.LayoutParams matchWidth() {
        return ClaudedroidViews.matchWidth();
    }

    static LinearLayout.LayoutParams wrap() {
        return ClaudedroidViews.wrap();
    }
}

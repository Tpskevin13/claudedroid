package com.termux.app;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

import com.termux.R;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Claudedroid: looks for words in the open chat. Its bar takes the place of the top one, and the
 * arrows go from one place to the next, from the last message up.
 */
final class ClaudedroidChatSearch extends ClaudedroidChatPart {

    private static final long DELAY_MS = 200;

    /** A place where the words are. */
    private static final class Match {
        final ClaudedroidChat.Item item;
        /** Which one, of the ones in that message. */
        final int number;

        Match(ClaudedroidChat.Item item, int number) {
            this.item = item;
            this.number = number;
        }
    }

    private final View mTopBar, mBar, mButton, mUp, mDown;
    private final EditText mInput;
    private final TextView mCount;
    private List<Match> mMatches = new ArrayList<>();
    private int mCurrent = -1;
    /** The messages as they are searched, while the bar is open. */
    private final Map<ClaudedroidChat.Item, String> mTexts = new IdentityHashMap<>();
    private final Runnable mSearch = () -> search(false);

    ClaudedroidChatSearch(ClaudedroidChatActivity activity, ClaudedroidChat chat) {
        super(activity, chat);
        mTopBar = activity.findViewById(R.id.claudedroid_chat_top_bar);
        mBar = activity.findViewById(R.id.claudedroid_chat_search_bar);
        mButton = activity.findViewById(R.id.claudedroid_chat_search_button);
        mUp = activity.findViewById(R.id.claudedroid_chat_search_up);
        mDown = activity.findViewById(R.id.claudedroid_chat_search_down);
        mInput = activity.findViewById(R.id.claudedroid_chat_search_input);
        mCount = activity.findViewById(R.id.claudedroid_chat_search_count);
        mButton.setOnClickListener(v -> open());
        activity.findViewById(R.id.claudedroid_chat_search_close).setOnClickListener(v -> close());
        mUp.setOnClickListener(v -> move(-1));
        mDown.setOnClickListener(v -> move(1));
        mInput.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            keyboard(false);
            return true;
        });
        mInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) {
                mInput.removeCallbacks(mSearch);
                if (isOpen()) mInput.postDelayed(mSearch, DELAY_MS);
            }
        });
    }

    boolean isOpen() {
        return mBar.getVisibility() == View.VISIBLE;
    }

    /** Nothing to look for in an empty chat. */
    void update() {
        mButton.setVisibility(mChat.getItems().isEmpty() ? View.GONE : View.VISIBLE);
    }

    void open() {
        mActivity.mPanel.close();
        mTopBar.setVisibility(View.GONE);
        mBar.setVisibility(View.VISIBLE);
        mInput.setText("");
        search(false);
        mInput.requestFocus();
        mInput.post(() -> keyboard(true));
    }

    /** With words already looked for in the side menu: at the first message that has them. */
    void open(String words) {
        mTopBar.setVisibility(View.GONE);
        mBar.setVisibility(View.VISIBLE);
        mInput.setText(words);
        mInput.setSelection(words.length());
        mInput.removeCallbacks(mSearch);
        search(true);
    }

    void close() {
        if (!isOpen()) return;
        mInput.removeCallbacks(mSearch);
        keyboard(false);
        mBar.setVisibility(View.GONE);
        mTopBar.setVisibility(View.VISIBLE);
        mActivity.mMessages.clearMark();
        mMatches.clear();
        mTexts.clear();
        mCurrent = -1;
    }

    private void keyboard(boolean show) {
        InputMethodManager keyboard = (InputMethodManager) mActivity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (show) keyboard.showSoftInput(mInput, InputMethodManager.SHOW_IMPLICIT);
        else keyboard.hideSoftInputFromWindow(mInput.getWindowToken(), 0);
    }

    private String words() {
        return ClaudedroidText.spaced(mInput.getText().toString().trim());
    }

    private void search(boolean first) {
        find();
        mCurrent = first ? 0 : mMatches.size() - 1;
        show();
    }

    /** The chat can have grown since the last time. */
    private void find() {
        mMatches = new ArrayList<>();
        String words = words();
        if (words.isEmpty()) return;
        for (ClaudedroidChat.Item item : mChat.getItems()) {
            if (item.type == ClaudedroidChat.Type.THINKING || item.type == ClaudedroidChat.Type.PERMISSION || item.type == ClaudedroidChat.Type.USAGE) continue;
            String text = mTexts.get(item);
            if (text == null) {
                text = ClaudedroidText.spaced(ClaudedroidText.plain(item.text.toString()));
                if (item.type != ClaudedroidChat.Type.ASSISTANT || !mChat.isBusy()) mTexts.put(item, text); // or it is still being written
            }
            int count = item.type == ClaudedroidChat.Type.TOOL ? Math.min(1, ClaudedroidText.count(text, words)) : ClaudedroidText.count(text, words);
            for (int i = 0; i < count; i++) mMatches.add(new Match(item, i));
        }
    }

    private void move(int step) {
        Match current = mCurrent >= 0 && mCurrent < mMatches.size() ? mMatches.get(mCurrent) : null;
        find();
        if (mMatches.isEmpty()) {
            mCurrent = -1;
        } else {
            int at = -1;
            for (int i = 0; current != null && i < mMatches.size() && at < 0; i++)
                if (mMatches.get(i).item == current.item && mMatches.get(i).number == current.number) at = i;
            // From the first one up, the last; and the other way round.
            mCurrent = at < 0 ? mMatches.size() - 1 : (at + step + mMatches.size()) % mMatches.size();
        }
        show();
    }

    private void show() {
        boolean words = !words().isEmpty(), some = mCurrent >= 0;
        mCount.setText(!words ? "" : some ? getString(R.string.claudedroid_search_place, mCurrent + 1, mMatches.size()) : "0");
        mCount.setContentDescription(!words ? "" : some ? getString(R.string.claudedroid_search_place_spoken, mCurrent + 1, mMatches.size())
            : getString(R.string.claudedroid_search_none));
        for (View arrow : new View[]{mUp, mDown}) {
            arrow.setEnabled(some);
            arrow.setAlpha(some ? 1f : 0.35f);
        }
        if (some) mActivity.mMessages.reveal(mMatches.get(mCurrent).item, words(), mMatches.get(mCurrent).number);
        else mActivity.mMessages.clearMark();
    }

    @Override
    void setChat(ClaudedroidChat chat) {
        super.setChat(chat);
        close();
    }
}

package com.termux.app;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.R;

import java.util.ArrayList;
import java.util.List;

import io.noties.markwon.Markwon;

/**
 * Claudedroid: the widget's panel. A card over the home screen to ask Claude, talk to it, follow
 * what it does and allow or deny what it asks, without opening the whole app. Closing it does not
 * stop Claude: the widget and the notification keep following the answer.
 *
 * It has its own task (taskAffinity ""), so opening it does not bring the app's screens forward.
 */
public class ClaudedroidQuickAskActivity extends Activity implements ClaudedroidChat.Listener {

    private static final String EXTRA_VOICE = "voice";
    private static final String EXTRA_TEXT = "text";
    /** Rows of the current turn shown at most (the app has the whole chat). */
    private static final int MAX_ROWS = 40;
    /** Streamed text comes in small pieces: the card is drawn again at most this often. */
    private static final long RENDER_DELAY_MS = 120;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRender = this::render;

    private ClaudedroidChat mChat;
    private Markwon mMarkwon;
    private View mScrim;
    private View mCard;
    private View mSpinner;
    private TextView mStatus;
    private ScrollView mScroll;
    private LinearLayout mItems;
    private View mTipsScroll;
    private LinearLayout mTips;
    private EditText mInput;
    private ImageButton mSend;
    private ClaudedroidVoiceInput mVoice;
    private boolean mClosing;

    /** The panel with a text in its box (selected text, the assistant button), or listening (voice). */
    static Intent ask(Context context, @Nullable String text, boolean voice) {
        return new Intent(context, ClaudedroidQuickAskActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_VOICE, voice)
            .putExtra(EXTRA_TEXT, text);
    }

    /** For the widget: the panel, listening at once (voice) or with a text to ask (may be null). */
    static PendingIntent intent(Context context, boolean voice, @Nullable String text, int requestCode) {
        Intent intent = new Intent(context, ClaudedroidQuickAskActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_VOICE, voice)
            .putExtra(EXTRA_TEXT, text);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getActivity(context, requestCode, intent, flags);
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase)); // app language
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!ClaudedroidWidget.isChatReady(this)) { // setup, sign in...: the app does it
            openApp();
            return;
        }
        setContentView(R.layout.activity_claudedroid_quick_ask);
        mChat = ClaudedroidChat.get(this);
        mMarkwon = Markwon.builder(this)
            .usePlugin(ClaudedroidFileLinks.plugin(this, () -> mChat.getProject().getDirectory())).build();

        mScrim = findViewById(R.id.claudedroid_quick_scrim);
        mCard = findViewById(R.id.claudedroid_quick_card);
        mSpinner = findViewById(R.id.claudedroid_quick_spinner);
        mStatus = findViewById(R.id.claudedroid_quick_status);
        mScroll = findViewById(R.id.claudedroid_quick_scroll);
        mItems = findViewById(R.id.claudedroid_quick_items);
        mTipsScroll = findViewById(R.id.claudedroid_quick_tips_scroll);
        mTips = findViewById(R.id.claudedroid_quick_tips);
        mInput = findViewById(R.id.claudedroid_quick_input);
        mSend = findViewById(R.id.claudedroid_quick_send);

        mScrim.setOnClickListener(v -> close());
        findViewById(R.id.claudedroid_quick_close).setOnClickListener(v -> close());
        findViewById(R.id.claudedroid_quick_open).setOnClickListener(v -> openApp());
        mSend.setOnClickListener(v -> {
            if (stops()) mChat.interrupt();
            else send();
        });
        mInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEND) return false;
            send();
            return true;
        });
        mVoice = new ClaudedroidVoiceInput(this, mInput, findViewById(R.id.claudedroid_quick_mic),
            findViewById(R.id.claudedroid_quick_pulse));
        mInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable text) { updateSend(); }
        });
        fillTips();

        // The card rises from the bottom while the home screen darkens.
        float rise = 220 * getResources().getDisplayMetrics().density;
        mScrim.setAlpha(0f);
        mScrim.animate().alpha(1f).setDuration(220).start();
        mCard.setTranslationY(rise);
        mCard.setAlpha(0f);
        mCard.animate().translationY(0f).alpha(1f).setInterpolator(new DecelerateInterpolator(2.2f)).setDuration(380).start();

        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (mChat != null) handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        String text = intent.getStringExtra(EXTRA_TEXT);
        if (!TextUtils.isEmpty(text)) {
            mInput.setText(text);
            mInput.setSelection(text.length());
        }
        boolean voice = intent.getBooleanExtra(EXTRA_VOICE, false);
        // Talking from the widget: the words are sent when recognized.
        mVoice.setOnResult(voice ? () -> {
            mVoice.setOnResult(null);
            send();
        } : null);
        if (voice && !mChat.isBusy()) mInput.post(() -> mVoice.listen());
        else if (!mChat.isBusy()) mInput.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mChat == null) return;
        ClaudedroidSecurity.onResume(this);
        mChat.setListener(this);
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mChat == null) return;
        ClaudedroidSecurity.onPause(this);
        mChat.removeListener(this);
        mVoice.cancel();
        mHandler.removeCallbacks(mRender);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == ClaudedroidVoiceInput.PERMISSION_REQUEST_CODE)
            mVoice.onPermissionResult(grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == ClaudedroidVoiceInput.SPEECH_REQUEST_CODE) mVoice.onActivityResult(resultCode, data);
    }

    @Override
    public void onBackPressed() {
        close();
    }

    // ---------------------------------------------------------------- actions

    /** The button stops Claude, unless there is something written: then it is sent, or queued. */
    private boolean stops() {
        return mChat.isBusy() && mInput.getText().toString().trim().isEmpty();
    }

    private void updateSend() {
        boolean stop = stops();
        mSend.setImageResource(stop ? R.drawable.claudedroid_ic_stop : R.drawable.claudedroid_ic_send);
        mSend.setContentDescription(getString(stop ? R.string.claudedroid_widget_stop
            : mChat.isBusy() ? R.string.claudedroid_queue_add : R.string.claudedroid_chat_send));
    }

    private void send() {
        String text = mInput.getText().toString().trim();
        if (text.isEmpty()) return;
        mVoice.cancel();
        mChat.sendOrQueue(text, new ArrayList<>(), new ArrayList<>());
        mInput.setText("");
        render();
    }

    /** The card goes down, then the panel closes. Claude keeps working. */
    private void close() {
        if (mClosing) return;
        mClosing = true;
        if (mCard == null) {
            finish();
            return;
        }
        mScrim.animate().alpha(0f).setDuration(200).start();
        mCard.animate().translationY(mCard.getHeight() + 40 * getResources().getDisplayMetrics().density)
            .alpha(0.4f).setDuration(220).withEndAction(() -> {
                finish();
                overridePendingTransition(0, 0);
            }).start();
    }

    private void openApp() {
        startActivity(new Intent(this, ClaudedroidInstallActivity.class)
            .setAction(Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
        overridePendingTransition(0, 0);
    }

    private void fillTips() {
        List<String> tips = new ArrayList<>();
        List<String> phrases = mChat.getPhrases();
        for (int i = 0; i < phrases.size() && i < 3; i++) tips.add(phrases.get(i));
        for (String tip : getResources().getStringArray(R.array.claudedroid_widget_tips)) tips.add(tip);
        for (String tip : tips) {
            TextView chip = new TextView(this);
            chip.setText(tip);
            chip.setTextColor(0xFFDAD6CE);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            chip.setMaxLines(1);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setMaxWidth(dp(240));
            chip.setBackgroundResource(R.drawable.claudedroid_widget_pill);
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            chip.setOnClickListener(v -> {
                mInput.setText(tip);
                mInput.setSelection(tip.length());
                mInput.requestFocus();
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd(dp(8));
            mTips.addView(chip, params);
        }
    }

    // ---------------------------------------------------------------- ClaudedroidChat.Listener

    @Override public void onItemAdded(ClaudedroidChat.Item item) { scheduleRender(); }
    @Override public void onItemChanged(ClaudedroidChat.Item item) { scheduleRender(); }
    @Override public void onBusyChanged(boolean busy) { scheduleRender(); }
    @Override public void onCleared() { scheduleRender(); }
    @Override public void onModelsChanged() {}
    @Override public void onStatusChanged() { scheduleRender(); }

    private void scheduleRender() {
        mHandler.removeCallbacks(mRender);
        mHandler.postDelayed(mRender, RENDER_DELAY_MS);
    }

    // ---------------------------------------------------------------- drawing

    /** The current turn (from the last question on), the status and the send / stop button. */
    private void render() {
        boolean busy = mChat.isBusy();
        mSpinner.setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
        List<ClaudedroidChat.Queued> queue = mChat.getQueue();
        mStatus.setText(!queue.isEmpty() ? getString(R.string.claudedroid_queue_chip, queue.get(0).label())
            : busy ? getString(R.string.claudedroid_widget_status_working) + "…" : mChat.getProject().name);
        updateSend();

        List<ClaudedroidChat.Item> items = mChat.getItems();
        int start = -1;
        for (int i = items.size() - 1; i >= 0; i--)
            if (items.get(i).type == ClaudedroidChat.Type.USER) {
                start = i;
                break;
            }
        boolean empty = start < 0;
        mTipsScroll.setVisibility(empty ? View.VISIBLE : View.GONE);
        mScroll.setVisibility(empty ? View.GONE : View.VISIBLE);
        mItems.removeAllViews();
        if (empty) return;

        start = Math.max(start, items.size() - MAX_ROWS);
        for (int i = start; i < items.size(); i++) {
            View row = row(items.get(i));
            if (row != null) mItems.addView(row);
        }
        if (busy && !hasPendingPermission(items)) mItems.addView(typing());

        boolean atBottom = !mScroll.canScrollVertically(1);
        mScroll.post(() -> {
            // Up to half the screen; then it scrolls.
            int max = getResources().getDisplayMetrics().heightPixels / 2;
            ViewGroup.LayoutParams params = mScroll.getLayoutParams();
            int height = Math.min(mItems.getHeight(), max);
            if (params.height != height) {
                params.height = height;
                mScroll.setLayoutParams(params);
            }
            if (atBottom) mScroll.post(() -> mScroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    private static boolean hasPendingPermission(List<ClaudedroidChat.Item> items) {
        for (int i = items.size() - 1; i >= 0; i--) {
            ClaudedroidChat.Item item = items.get(i);
            if (item.type == ClaudedroidChat.Type.USER) return false;
            if (item.type == ClaudedroidChat.Type.PERMISSION && item.permission == ClaudedroidChat.PENDING) return true;
        }
        return false;
    }

    @Nullable
    private View row(ClaudedroidChat.Item item) {
        switch (item.type) {
            case USER: {
                TextView text = text(14, 0xFFF2EFE9);
                text.setText(item.text.toString().trim());
                text.setBackgroundResource(R.drawable.claudedroid_widget_pill);
                text.setPadding(dp(14), dp(8), dp(14), dp(8));
                LinearLayout.LayoutParams params = wrap();
                params.gravity = Gravity.END;
                params.setMarginStart(dp(48));
                params.bottomMargin = dp(8);
                text.setLayoutParams(params);
                return text;
            }
            case ASSISTANT: {
                if (item.text.toString().trim().isEmpty()) return null;
                TextView text = text(14, 0xFFF2EFE9);
                text.setLineSpacing(0, 1.15f);
                text.setTextIsSelectable(true);
                text.setMovementMethod(ClaudedroidFileLinks.TapMovement.get()); // after: selecting has its own
                ClaudedroidFileLinks.show(this, mMarkwon, text, ClaudedroidChat.shortenPath(item.text.toString().trim()),
                    mChat.getProject().getDirectory());
                LinearLayout.LayoutParams params = wrap();
                params.bottomMargin = dp(8);
                text.setLayoutParams(params);
                return text;
            }
            case TOOL: {
                TextView text = text(12, 0xFFA8A49C);
                String detail = item.text.toString().trim();
                text.setText("▸ " + item.tool + (detail.isEmpty() ? "" : "  " + detail));
                text.setTypeface(Typeface.MONOSPACE);
                text.setMaxLines(1);
                text.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams params = wrap();
                params.bottomMargin = dp(6);
                text.setLayoutParams(params);
                return text;
            }
            case ERROR: {
                TextView text = text(13, 0xFFF28B82);
                text.setText(item.text.toString().trim());
                LinearLayout.LayoutParams params = wrap();
                params.bottomMargin = dp(8);
                text.setLayoutParams(params);
                return text;
            }
            case PERMISSION:
                return permission(item);
            default:
                return null; // usage
        }
    }

    /** Claude asks: Allow / Deny here; questions and plans are answered in the app. */
    private View permission(ClaudedroidChat.Item item) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.claudedroid_widget_card);
        card.setPadding(dp(14), dp(10), dp(14), dp(12));
        LinearLayout.LayoutParams cardParams = wrap();
        cardParams.bottomMargin = dp(8);
        card.setLayoutParams(cardParams);

        boolean inApp = item.isQuestion() || item.isPlan() || item.isPower();
        TextView title = text(13, 0xFFF0A080);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText(item.isQuestion() ? getString(R.string.claudedroid_widget_question)
            : item.isPlan() ? getString(R.string.claudedroid_widget_plan)
            : getString(R.string.claudedroid_widget_permission, item.tool));
        card.addView(title);
        String detail = item.text.toString().trim();
        if (!inApp && !detail.isEmpty()) {
            TextView text = text(12, 0xFFDAD6CE);
            text.setTypeface(Typeface.MONOSPACE);
            text.setText(detail.length() > 600 ? detail.substring(0, 600) + "…" : detail);
            text.setPadding(0, dp(4), 0, 0);
            card.addView(text);
        }

        if (item.permission != ClaudedroidChat.PENDING) {
            TextView done = text(12, 0xFFA8A49C);
            done.setText(item.permission == ClaudedroidChat.ALLOWED ? R.string.claudedroid_widget_allowed : R.string.claudedroid_widget_denied);
            done.setPadding(0, dp(6), 0, 0);
            card.addView(done);
            return card;
        }

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(10), 0, 0);
        if (inApp) {
            buttons.addView(button(getString(R.string.claudedroid_quick_open), true, v -> openApp()), weight());
        } else {
            buttons.addView(button(getString(R.string.claudedroid_widget_allow), true, v -> mChat.answerPermission(item, true)), weight());
            LinearLayout.LayoutParams deny = weight();
            deny.setMarginStart(dp(8));
            buttons.addView(button(getString(R.string.claudedroid_widget_deny), false, v -> mChat.answerPermission(item, false)), deny);
        }
        card.addView(buttons);
        return card;
    }

    /** Three dots that rise one after the other while Claude works. */
    private View typing() {
        LinearLayout dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setPadding(dp(2), dp(4), 0, dp(8));
        for (int i = 0; i < 3; i++) {
            View dot = new View(this);
            dot.setBackgroundResource(R.drawable.claudedroid_widget_dot);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(7), dp(7));
            if (i > 0) params.setMarginStart(dp(5));
            dots.addView(dot, params);
            bounce(dot, i * 140L);
        }
        return dots;
    }

    private void bounce(View dot, long delay) {
        dot.animate().translationY(-dp(4)).alpha(1f).setStartDelay(delay).setDuration(260).withEndAction(() ->
            dot.animate().translationY(0).alpha(0.35f).setStartDelay(0).setDuration(260).withEndAction(() -> {
                if (dot.isAttachedToWindow()) bounce(dot, 160);
            }).start()).start();
    }

    private TextView button(String label, boolean primary, View.OnClickListener listener) {
        TextView button = text(14, primary ? 0xFFFFFFFF : 0xFFF2EFE9);
        button.setText(label);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(38));
        button.setBackgroundResource(primary ? R.drawable.claudedroid_widget_pill_primary : R.drawable.claudedroid_widget_pill);
        button.setOnClickListener(listener);
        return button;
    }

    private TextView text(int sp, int color) {
        TextView text = new TextView(this);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        text.setTextColor(color);
        return text;
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

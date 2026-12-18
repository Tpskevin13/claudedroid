package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.R;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import io.noties.markwon.Markwon;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;
import io.noties.markwon.linkify.LinkifyPlugin;

/**
 * Claudedroid: chat screen, the app's main screen once Claude Code is installed. Shows the
 * conversation kept by {@link ClaudedroidChat}; the terminal and the settings are one tap away
 * (top bar). The title shows the current project; tapping it changes the project.
 */
public class ClaudedroidChatActivity extends Activity implements ClaudedroidChat.Listener {

    /** Starts with a new, empty chat (the "New chat" shortcut). */
    static final String EXTRA_NEW_CHAT = "new_chat";

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase)); // app language
    }

    /** How often streamed text is re-rendered as Markdown. */
    private static final long RENDER_DELAY_MS = 120;

    private ClaudedroidChat mChat;
    private Markwon mMarkwon;

    private ScrollView mScroll;
    private LinearLayout mList;
    private TextView mEmpty;
    private TextView mThinking;
    private TextView mMode;
    private EditText mInput;
    private ImageButton mSend;
    private TextView mProject;
    private ClaudedroidVoiceInput mVoice;

    private final Map<ClaudedroidChat.Item, View> mViews = new HashMap<>();
    private final Set<ClaudedroidChat.Item> mPendingRender = new HashSet<>();

    /** Theme and language this screen was created with: if Settings changes them, it is recreated. */
    private String mTheme;
    private String mLanguage;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ClaudedroidTheme.apply(this);
        mTheme = ClaudedroidTheme.get(this);
        mLanguage = ClaudedroidLocale.current(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_claudedroid_chat);

        mChat = ClaudedroidChat.get(this);
        mMarkwon = Markwon.builder(this)
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(LinkifyPlugin.create())
            .build();

        mScroll = findViewById(R.id.claudedroid_chat_scroll);
        mList = findViewById(R.id.claudedroid_chat_list);
        mEmpty = findViewById(R.id.claudedroid_chat_empty);
        mThinking = findViewById(R.id.claudedroid_chat_thinking);
        mMode = findViewById(R.id.claudedroid_chat_mode);
        mInput = findViewById(R.id.claudedroid_chat_input);
        mSend = findViewById(R.id.claudedroid_chat_send);
        mProject = findViewById(R.id.claudedroid_chat_project);
        mVoice = new ClaudedroidVoiceInput(this, mInput, findViewById(R.id.claudedroid_chat_mic),
            findViewById(R.id.claudedroid_chat_mic_pulse));

        mSend.setOnClickListener(v -> onSendClicked());
        mMode.setOnClickListener(v -> {
            mChat.cycleMode();
            updateMode();
        });
        findViewById(R.id.claudedroid_chat_new).setOnClickListener(v -> confirmNewChat());
        findViewById(R.id.claudedroid_chat_terminal).setOnClickListener(v -> openTerminal());
        findViewById(R.id.claudedroid_chat_settings).setOnClickListener(v -> openSettings());
        findViewById(R.id.claudedroid_chat_project_button).setOnClickListener(v -> chooseProject());

        ClaudedroidPermissions.requestOnStart(this);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!mTheme.equals(ClaudedroidTheme.get(this)) || !mLanguage.equals(ClaudedroidLocale.current(this))) {
            recreate();
            return;
        }
        mChat.setListener(this);
        rebuild();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mChat.setListener(null);
        mVoice.cancel();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == ClaudedroidPermissions.REQUEST_CODE) ClaudedroidPermissions.onRuntimePermissionsResult(this);
        else if (requestCode == ClaudedroidVoiceInput.PERMISSION_REQUEST_CODE)
            mVoice.onPermissionResult(grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == ClaudedroidVoiceInput.SPEECH_REQUEST_CODE) mVoice.onActivityResult(resultCode, data);
    }

    // ---------------------------------------------------------------- actions

    private void onSendClicked() {
        if (mChat.isBusy()) {
            mChat.interrupt();
            return;
        }
        String text = mInput.getText().toString().trim();
        if (text.isEmpty()) return;
        mInput.setText("");
        mChat.send(text);
        scrollToBottom();
    }

    private void confirmNewChat() {
        if (mChat.getItems().isEmpty()) return;
        new AlertDialog.Builder(this)
            .setMessage(R.string.claudedroid_chat_new_confirm)
            .setPositiveButton(R.string.claudedroid_chat_new, (dialog, which) -> mChat.clear())
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private void openTerminal() {
        startActivity(new Intent(this, TermuxActivity.class));
    }

    private void openSettings() {
        startActivity(new Intent(this, ClaudedroidSettingsActivity.class));
    }

    private void chooseProject() {
        ClaudedroidProjects.showPicker(this, project -> {
            if (!mChat.switchProject(project))
                Toast.makeText(this, R.string.claudedroid_project_busy, Toast.LENGTH_LONG).show();
        });
    }

    /** Shortcut "New chat" (long press on the app icon). */
    private void handleIntent(@Nullable Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_NEW_CHAT, false)) return;
        intent.removeExtra(EXTRA_NEW_CHAT);
        if (!mChat.isBusy()) mChat.clear();
    }

    private void updateMode() {
        switch (mChat.getMode()) {
            case "acceptEdits": mMode.setText(R.string.claudedroid_chat_mode_acceptEdits); break;
            case "plan": mMode.setText(R.string.claudedroid_chat_mode_plan); break;
            default: mMode.setText(R.string.claudedroid_chat_mode_default); break;
        }
    }

    private void updateBusy() {
        boolean busy = mChat.isBusy();
        mThinking.setVisibility(busy ? View.VISIBLE : View.GONE);
        mSend.setImageResource(busy ? R.drawable.claudedroid_ic_stop : R.drawable.claudedroid_ic_send);
        mSend.setContentDescription(getString(busy ? R.string.claudedroid_chat_stop : R.string.claudedroid_chat_send));
    }

    // ---------------------------------------------------------------- ClaudedroidChat.Listener

    @Override
    public void onItemAdded(ClaudedroidChat.Item item) {
        boolean atBottom = isAtBottom();
        addView(item);
        mEmpty.setVisibility(View.GONE);
        if (atBottom || item.type == ClaudedroidChat.Type.USER || item.type == ClaudedroidChat.Type.PERMISSION)
            scrollToBottom();
    }

    @Override
    public void onItemChanged(ClaudedroidChat.Item item) {
        if (item.type == ClaudedroidChat.Type.ASSISTANT) {
            // Streaming text: render at most every RENDER_DELAY_MS.
            if (mPendingRender.add(item)) {
                mList.postDelayed(() -> {
                    mPendingRender.remove(item);
                    boolean atBottom = isAtBottom();
                    View view = mViews.get(item);
                    if (view != null) bindAssistant((TextView) view, item);
                    if (atBottom) scrollToBottom();
                }, RENDER_DELAY_MS);
            }
        } else if (item.type == ClaudedroidChat.Type.PERMISSION) {
            View old = mViews.get(item);
            if (old == null) return;
            int index = mList.indexOfChild(old);
            mList.removeView(old);
            View view = createView(item);
            mViews.put(item, view);
            mList.addView(view, index);
        }
    }

    @Override
    public void onBusyChanged(boolean busy) {
        updateBusy();
    }

    @Override
    public void onCleared() {
        rebuild();
    }

    // ---------------------------------------------------------------- views

    private void rebuild() {
        mList.removeAllViews();
        mViews.clear();
        for (ClaudedroidChat.Item item : mChat.getItems()) addView(item);
        mEmpty.setVisibility(mChat.getItems().isEmpty() ? View.VISIBLE : View.GONE);
        ClaudedroidProjects.Project project = mChat.getProject();
        mProject.setText(project.isGeneral() ? project.name + "  ▾" : project.name + "  ·  " + project.path + "  ▾");
        mEmpty.setText(project.isGeneral() ? getString(R.string.claudedroid_chat_empty)
            : getString(R.string.claudedroid_chat_empty_project, project.name));
        updateMode();
        updateBusy();
        scrollToBottom();
    }

    private void addView(ClaudedroidChat.Item item) {
        View view = createView(item);
        mViews.put(item, view);
        mList.addView(view);
    }

    private View createView(ClaudedroidChat.Item item) {
        switch (item.type) {
            case USER: {
                TextView text = newText(16, R.attr.cdText);
                text.setText(item.text);
                text.setBackgroundResource(R.drawable.claudedroid_bubble_user);
                text.setPadding(dp(14), dp(10), dp(14), dp(10));
                text.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 4 / 5);
                text.setTextIsSelectable(true);
                LinearLayout.LayoutParams params = wrap();
                params.gravity = Gravity.END;
                params.topMargin = dp(16);
                params.bottomMargin = dp(4);
                text.setLayoutParams(params);
                return text;
            }
            case ASSISTANT: {
                TextView text = newText(16, R.attr.cdText);
                text.setLineSpacing(0, 1.15f);
                text.setTextIsSelectable(true);
                text.setMovementMethod(LinkMovementMethod.getInstance());
                text.setLinkTextColor(getColor(R.color.claudedroid_orange));
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = dp(8);
                params.bottomMargin = dp(4);
                text.setLayoutParams(params);
                bindAssistant(text, item);
                return text;
            }
            case TOOL: {
                TextView text = newText(13, R.attr.cdTextSecondary);
                text.setText(getString(R.string.claudedroid_chat_tool_line, item.tool, item.text));
                text.setTypeface(Typeface.MONOSPACE);
                text.setMaxLines(3);
                text.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = dp(4);
                params.bottomMargin = dp(4);
                text.setLayoutParams(params);
                return text;
            }
            case PERMISSION:
                return createPermissionCard(item);
            case ERROR:
            default: {
                TextView text = newText(14, R.attr.cdError);
                text.setText(item.text);
                text.setTextIsSelectable(true);
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = dp(8);
                params.bottomMargin = dp(8);
                text.setLayoutParams(params);
                return text;
            }
        }
    }

    private View createPermissionCard(ClaudedroidChat.Item item) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.claudedroid_card);
        card.setPadding(dp(14), dp(12), dp(14), dp(8));
        LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = dp(8);
        params.bottomMargin = dp(8);
        card.setLayoutParams(params);

        TextView title = newText(15, R.attr.cdText);
        title.setText(getString(R.string.claudedroid_chat_permission, item.tool));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title, matchWidth());

        if (item.text.length() > 0) {
            TextView detail = newText(13, R.attr.cdTextSecondary);
            detail.setText(item.text);
            detail.setTypeface(Typeface.MONOSPACE);
            detail.setTextIsSelectable(true);
            detail.setMaxLines(8);
            detail.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams detailParams = matchWidth();
            detailParams.topMargin = dp(6);
            card.addView(detail, detailParams);
        }

        if (item.permission == ClaudedroidChat.PENDING) {
            LinearLayout buttons = new LinearLayout(this);
            buttons.setGravity(Gravity.END);
            Button deny = newButton(R.string.claudedroid_chat_deny, R.attr.cdTextSecondary);
            deny.setOnClickListener(v -> mChat.answerPermission(item, false));
            Button allow = newButton(R.string.claudedroid_chat_allow, R.color.claudedroid_orange);
            allow.setOnClickListener(v -> mChat.answerPermission(item, true));
            buttons.addView(deny);
            buttons.addView(allow);
            card.addView(buttons, matchWidth());
        } else {
            boolean allowed = item.permission == ClaudedroidChat.ALLOWED;
            TextView status = newText(13, allowed ? R.color.claudedroid_orange : R.attr.cdTextSecondary);
            status.setText(allowed ? R.string.claudedroid_chat_allowed : R.string.claudedroid_chat_denied);
            status.setGravity(Gravity.END);
            status.setPadding(0, dp(6), 0, dp(4));
            card.addView(status, matchWidth());
        }
        return card;
    }

    private void bindAssistant(TextView view, ClaudedroidChat.Item item) {
        mMarkwon.setMarkdown(view, item.text.toString());
    }

    /** @param color a theme attribute (R.attr.cdText...) or the orange color resource. */
    private TextView newText(int sp, int color) {
        TextView text = new TextView(this);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        text.setTextColor(resolve(color));
        return text;
    }

    private int resolve(int color) {
        return color == R.color.claudedroid_orange ? getColor(color) : ClaudedroidTheme.color(this, color);
    }

    private Button newButton(int textRes, int colorRes) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(textRes);
        button.setTextColor(resolve(colorRes));
        button.setAllCaps(false);
        return button;
    }

    private LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private boolean isAtBottom() {
        int bottom = mList.getHeight() - mScroll.getHeight() - mScroll.getScrollY();
        return bottom < dp(120);
    }

    private void scrollToBottom() {
        mScroll.post(() -> mScroll.scrollTo(0, mList.getHeight()));
    }
}

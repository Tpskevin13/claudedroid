package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.termux.R;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Claudedroid: chat screen, the app's main screen once Claude Code is installed. Shows the
 * conversation kept by {@link ClaudedroidChat}; the terminal and the settings are one tap away
 * (top bar). The title shows the current project; tapping it changes the project.
 */
public class ClaudedroidChatActivity extends Activity implements ClaudedroidChat.Listener {

    /** Starts with a new, empty chat (the "New chat" shortcut). */
    static final String EXTRA_NEW_CHAT = "new_chat";
    /** Widget and tile: start the microphone when the chat opens. */
    static final String EXTRA_VOICE = "voice";
    /** Text shared from another app (Share → Claudedroid): goes into the message box. */
    static final String EXTRA_SHARED_TEXT = "shared_text";
    /** Pictures and files shared from another app (a list of addresses, with read permission): attached. */
    static final String EXTRA_SHARED_FILES = "shared_files";
    /** Text the app wrote for Claude (Git, the file editor): goes into the message box, to send it or change it. */
    private static final String EXTRA_DRAFT = "draft";
    /** With that text: it is sent as it is, with these files (a list of paths), instead of going to the box. */
    private static final String EXTRA_DRAFT_SEND = "draft_send";
    /** What goes with that text: a picture made for it, and a file that stays where it is. */
    private static final String EXTRA_DRAFT_PICTURE = "draft_picture", EXTRA_DRAFT_FILE = "draft_file";
    /** The message that was being written, for when Android closes the app. */
    private static final String PREFS_DRAFT = "claudedroid_draft";

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase)); // app language
    }

    private ClaudedroidChat mChat;

    // The parts of the screen, each in its class.
    ClaudedroidChatMenu mMenu;
    ClaudedroidChatPanel mPanel;
    ClaudedroidChatMessages mMessages;
    ClaudedroidChatStatus mStatus;
    ClaudedroidChatAttachments mAttachments;
    ClaudedroidChatCommands mCommands;
    private ClaudedroidChatShare mShare;
    ClaudedroidChatSearch mSearch;

    private TextView mEmpty;
    /** The greeting with the ideas to start with, while the chat is empty. */
    private View mEmptyBox;
    private LinearLayout mIdeas;
    /** Under the project name: tokens and/or cost of the chat (Settings > Appearance). */
    private TextView mUsage;
    /** Options that need the screen built again when they change. */
    private String mOptions = "";
    private TextView mMode;
    private EditText mInput;
    private ImageButton mSend;
    private TextView mProject;
    private TextView mModel, mEffort;
    private View mImprove;
    private ClaudedroidVoiceInput mVoice;
    ClaudedroidHandsFree mHandsFree;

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
        ClaudedroidTheme.paintContent(this);
        ClaudedroidPc.resume(this); // "Use from computer" was on when Android closed the app

        mChat = ClaudedroidChat.get(this);

        mEmpty = findViewById(R.id.claudedroid_chat_empty);
        mEmptyBox = findViewById(R.id.claudedroid_chat_empty_box);
        mIdeas = findViewById(R.id.claudedroid_chat_ideas);
        mMode = findViewById(R.id.claudedroid_chat_mode);
        mInput = findViewById(R.id.claudedroid_chat_input);
        mSend = findViewById(R.id.claudedroid_chat_send);
        mProject = findViewById(R.id.claudedroid_chat_project);
        mModel = findViewById(R.id.claudedroid_chat_model);
        mEffort = findViewById(R.id.claudedroid_chat_effort);
        mUsage = findViewById(R.id.claudedroid_chat_usage);
        mOptions = ClaudedroidOptions.layoutStamp(this);
        mVoice = new ClaudedroidVoiceInput(this, mInput, findViewById(R.id.claudedroid_chat_mic),
            findViewById(R.id.claudedroid_chat_mic_pulse));
        mMenu = new ClaudedroidChatMenu(this, mChat);
        mPanel = new ClaudedroidChatPanel(this, mChat);
        mMessages = new ClaudedroidChatMessages(this, mChat);
        mStatus = new ClaudedroidChatStatus(this, mChat);
        mAttachments = new ClaudedroidChatAttachments(this, mChat);
        mCommands = new ClaudedroidChatCommands(this, mChat);
        mShare = new ClaudedroidChatShare(this, mChat);
        mSearch = new ClaudedroidChatSearch(this, mChat);
        mHandsFree = new ClaudedroidHandsFree(this, mChat, mVoice);
        mScreenWidth = getResources().getConfiguration().screenWidthDp;
        mScreenHeight = getResources().getConfiguration().screenHeightDp;
        fitWidth();
        findViewById(R.id.claudedroid_chat_mic).setOnLongClickListener(v -> {
            mHandsFree.start();
            return true;
        });

        mSend.setOnClickListener(v -> onSendClicked());
        mMode.setOnClickListener(v -> chooseMode());
        mModel.setOnClickListener(v -> chooseModel());
        mEffort.setOnClickListener(v -> chooseEffort());
        mImprove = findViewById(R.id.claudedroid_chat_improve);
        mImprove.setOnClickListener(v -> improve());
        // "/" typed alone in the box opens the quick commands.
        mInput.addTextChangedListener(new android.text.TextWatcher() {
            private boolean mTyped;
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                mTyped = before == 0; // not what is left of a longer text
            }
            @Override public void afterTextChanged(android.text.Editable text) {
                if (mTyped && mCommands.isSlash(text)) {
                    text.clear();
                    mCommands.choose(true);
                }
                updateSend();
            }
        });
        findViewById(R.id.claudedroid_chat_new).setOnClickListener(v -> confirmNewChat());
        findViewById(R.id.claudedroid_chat_title).setOnClickListener(v -> chooseProject());
        if (ClaudedroidOptions.isEnterSends(this)) {
            // The keyboard's Enter key sends (a new line is still possible by pasting).
            mInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
            mInput.setRawInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
            mInput.setOnEditorActionListener((view, action, event) -> {
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEND) return false;
                if (!stops()) onSendClicked();
                return true;
            });
        }
        ClaudedroidChats.warmUp(this); // the side menu's chats
        // Settings opens with everything already found out (account, versions).
        mInput.postDelayed(() -> {
            ClaudedroidSettingsActivity.prefetch(this);
            ClaudedroidUpdater.schedule(this); // the automatic update, if on (after an app update or a restore)
            ClaudedroidDrive.onAppOpened(this); // and the automatic copy
            ClaudedroidSchedule.reschedule(this); // alarms of scheduled tasks (lost when the app is updated)
            ClaudedroidPlan.scheduleBack(this); // the "plan is back" alarm (lost too)
            mChat.continueIfPlanBack(); // the answer the plan stopped goes on, if the plan is back and that is on
            ClaudedroidReview.maybeInvite(this); // once, after a few days, invites a review
            ClaudedroidTriggers.look(this, null); // and new files in the folders of the others
        }, 4000);

        if (savedInstanceState != null) mAttachments.restoreState(savedInstanceState);
        else restoreDraft();
        mAttachments.show();

        ClaudedroidPermissions.requestOnStart(this);
        handleIntent(getIntent());
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        mAttachments.saveState(outState);
    }

    /** Another chat is on screen. */
    private void useChat(ClaudedroidChat chat) {
        if (chat == mChat) return;
        mHandsFree.leave(); // it was a conversation with the other one
        mChat = chat;
        for (ClaudedroidChatPart part : new ClaudedroidChatPart[]{mMenu, mPanel, mMessages, mStatus, mAttachments, mCommands, mShare, mSearch, mHandsFree}) part.setChat(chat);
    }

    private void saveDraft() {
        android.content.SharedPreferences.Editor draft = getSharedPreferences(PREFS_DRAFT, MODE_PRIVATE).edit()
            .putString("text", mInput.getText().toString());
        mAttachments.saveDraft(draft);
        draft.apply();
    }

    private void restoreDraft() {
        android.content.SharedPreferences draft = getSharedPreferences(PREFS_DRAFT, MODE_PRIVATE);
        mInput.setText(draft.getString("text", ""));
        mInput.setSelection(mInput.length());
        mAttachments.restoreDraft(draft);
    }

    @Override
    public void onConfigurationChanged(@NonNull android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        mScreenWidth = configuration.screenWidthDp;
        mScreenHeight = configuration.screenHeightDp;
        fitWidth(); // the phone was turned, or its window has another size
    }

    /** Longer lines are hard to read: on a wide screen the chat is a column in the middle. */
    private static final int COLUMN_DP = 760;
    /** In dp. */
    private int mScreenWidth, mScreenHeight;

    /** The side menu and the chat's column, for the width the screen has now. */
    void fitWidth() {
        int available = dp(mScreenWidth) - mMenu.place(mScreenWidth, mScreenHeight);
        int width = Math.min(available, dp(COLUMN_DP)), side = (available - width) / 2;
        for (int[] view : new int[][]{{R.id.claudedroid_chat_list, 16}, {R.id.claudedroid_chat_ideas, 28}, {R.id.claudedroid_chat_attachments_scroll, 12}}) {
            View padded = findViewById(view[0]);
            padded.setPaddingRelative(dp(view[1]) + side, padded.getPaddingTop(), dp(view[1]) + side, padded.getPaddingBottom());
        }
        for (int[] view : new int[][]{{R.id.claudedroid_chat_composer, 10}, {R.id.claudedroid_chat_status, 12}, {R.id.claudedroid_chat_hands_free, 12}, {R.id.claudedroid_panel_box, 12}}) {
            View apart = findViewById(view[0]);
            android.view.ViewGroup.MarginLayoutParams margins = (android.view.ViewGroup.MarginLayoutParams) apart.getLayoutParams();
            margins.setMarginStart(dp(view[1]) + side);
            margins.setMarginEnd(dp(view[1]) + side);
            apart.setLayoutParams(margins);
        }
        mMessages.fitWidth(width);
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
        if (ClaudedroidTheme.recreateIfStyleChanged(this)) return;
        ClaudedroidSecurity.onResume(this);
        if (!mTheme.equals(ClaudedroidTheme.get(this)) || !mLanguage.equals(ClaudedroidLocale.current(this))
            || !mOptions.equals(ClaudedroidOptions.layoutStamp(this))) {
            recreate();
            return;
        }
        useChat(ClaudedroidChat.get(this)); // it can have changed from another screen
        mChat.setListener(this);
        Runnable linkChanged = () -> {
            mPanel.updateButton();
            if (mPanel.isOpen()) mPanel.fill();
        };
        ClaudedroidRemote.setListener(linkChanged);
        ClaudedroidRemote.setMessageListener(() -> {
            // A message from claude.ai or the Claude app: its chat is in the side menu.
            if (mMenu.isOpen()) mMenu.fill();
            Toast.makeText(this, R.string.claudedroid_remote_message, Toast.LENGTH_LONG).show();
        });
        ClaudedroidWebLink.setListener(linkChanged);
        // Back from a file or Settings with nothing new: the messages stay as they were.
        if (mMessages.isBuilt() && mLeftVersion == ClaudedroidChat.getVersion()) refresh();
        else mMessages.rebuild();
        // Back from the Accessibility settings: the phone row shows whether it is on now.
        linkChanged.run();
        ClaudedroidPhone.updateIndicator(this);
        mInput.post(this::showTutorialOrNews);
    }

    /** The chat's version when this screen was left. */
    private long mLeftVersion;

    @Override
    protected void onPause() {
        mLeftVersion = ClaudedroidChat.getVersion();
        super.onPause();
        ClaudedroidSecurity.onPause(this);
        mChat.removeListener(this);
        saveDraft();
        ClaudedroidRemote.setListener(null);
        ClaudedroidRemote.setMessageListener(null);
        ClaudedroidWebLink.setListener(null);
        mHandsFree.leave();
        mVoice.cancel();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == ClaudedroidPermissions.REQUEST_CODE) ClaudedroidPermissions.onRuntimePermissionsResult(this);
        else if (requestCode == ClaudedroidVoiceInput.PERMISSION_REQUEST_CODE) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (!mHandsFree.onPermissionResult(granted)) mVoice.onPermissionResult(granted);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == ClaudedroidVoiceInput.SPEECH_REQUEST_CODE) mVoice.onActivityResult(resultCode, data);
        else mAttachments.onActivityResult(requestCode, resultCode, data);
    }

    // ---------------------------------------------------------------- actions

    /** Without Claude Code nothing can be asked: says so, offers to install it, and returns true. */
    boolean needsInstall() {
        if (ClaudedroidInstaller.isInstalled()) return false;
        hideKeyboard();
        ClaudedroidInstaller.askInstall(this);
        return true;
    }

    /** The button stops Claude, unless there is something to send: then it is sent, or waits its turn. */
    private boolean stops() {
        return mChat.isBusy() && typedText().isEmpty() && mAttachments.isEmpty();
    }

    void updateSend() {
        boolean stop = stops();
        mSend.setImageResource(stop ? R.drawable.claudedroid_ic_stop : R.drawable.claudedroid_ic_send);
        mSend.setContentDescription(getString(stop ? R.string.claudedroid_chat_stop
            : mChat.isBusy() ? R.string.claudedroid_queue_add : R.string.claudedroid_chat_send));
        mImprove.setVisibility(ClaudedroidImprove.isFor(typedText()) ? View.VISIBLE : View.GONE);
    }

    /** A message waiting for Claude to end: send it now, change it or drop it. */
    void showQueued(ClaudedroidChat.Queued queued) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, queued.label());
        if (!mChat.isBusy())
            sheet.option(getString(R.string.claudedroid_queue_send), null, false, () -> mChat.sendQueued(queued))
                .icon(R.drawable.claudedroid_ic_send);
        sheet.option(getString(R.string.claudedroid_message_edit), null, false, () -> {
                if (!mChat.getQueue().contains(queued)) return; // sent meanwhile
                mChat.removeQueued(queued);
                editMessage(queued.text, queued.images, queued.files);
            }).icon(R.drawable.claudedroid_ic_edit)
            .option(getString(R.string.claudedroid_queue_remove), null, false, () -> mChat.removeQueued(queued))
            .icon(R.drawable.claudedroid_ic_delete, R.attr.cdError)
            .show();
    }

    /** A message back in the box, to change it: after what is already written there, never instead of it. */
    void editMessage(String text, List<String> images, List<String> files) {
        String typed = mInput.getText().toString().trim();
        mCommands.insert(typed.isEmpty() || typed.equals(text.trim()) ? text : text.trim().isEmpty() ? typed : typed + "\n\n" + text);
        mAttachments.addAll(images, files);
    }

    private void onSendClicked() {
        if (stops()) {
            mChat.interrupt();
            return;
        }
        send();
    }

    /** While a copy is coming back nothing can be sent: it says so. */
    static boolean waitsForCopy(Context context) {
        if (!ClaudedroidChat.isRestoring()) return false;
        Toast.makeText(context, R.string.claudedroid_restore_wait, Toast.LENGTH_LONG).show();
        return true;
    }

    /** As many chats as the phone can take are working: says so, and the message stays in the box. */
    static boolean waitsForOthers(Activity activity, ClaudedroidChat chat) {
        if (!chat.isFull()) return false;
        Toast.makeText(activity, ClaudedroidChat.fullText(activity), Toast.LENGTH_LONG).show();
        return true;
    }

    private boolean waitsForOthers(ClaudedroidChat chat) {
        return waitsForOthers(this, chat);
    }

    String typedText() {
        return mInput.getText().toString().trim();
    }

    /** With the cursor at the end. */
    void setText(String text) {
        mInput.setText(text);
        mInput.setSelection(mInput.length());
    }

    private void improve() {
        if (needsInstall()) return;
        hideKeyboard();
        ClaudedroidImprove.start(this, typedText(), this::setText);
    }

    void send() {
        if (needsInstall() || waitsForCopy(this)) return; // the text stays in the box
        mVoice.cancel(); // or the words still being recognized would come back into the box
        ClaudedroidSpeech.stop(); // a new question: the last answer no longer needs reading
        String text = typedText();
        if (text.isEmpty() && mAttachments.isEmpty()) return;
        if (ClaudedroidChat.isClear(text) && !mChat.isBusy() && mAttachments.isEmpty()) {
            mInput.setText("");
            mChat.clear();
            return;
        }
        if (waitsForOthers(mChat)) return;
        mInput.setText("");
        mChat.sendOrQueue(text, mAttachments.getImages(), mAttachments.getFiles());
        mAttachments.sent();
        mMessages.scrollToBottom();
    }

    // ---------------------------------------------------------------- mode and model

    private void chooseMode() {
        boolean all = ClaudedroidOptions.isAllowAll(this);
        String current = all ? "" : mChat.getMode(); // with everything allowed, no mode counts
        new ClaudedroidSheet(this, getString(R.string.claudedroid_mode_title))
            .option(getString(R.string.claudedroid_chat_mode_default), getString(R.string.claudedroid_mode_default_text),
                "default".equals(current), () -> setMode("default"))
            .option(getString(R.string.claudedroid_chat_mode_acceptEdits), getString(R.string.claudedroid_mode_acceptEdits_text),
                "acceptEdits".equals(current), () -> setMode("acceptEdits"))
            .option(getString(R.string.claudedroid_chat_mode_plan), getString(R.string.claudedroid_mode_plan_text),
                "plan".equals(current), () -> setMode("plan"))
            .option(getString(R.string.claudedroid_allow_all), getString(all ? R.string.claudedroid_allow_all_is_on
                : R.string.claudedroid_allow_all_text), all, () -> startActivity(new Intent(this, ClaudedroidSettingsActivity.class)
                .putExtra(ClaudedroidSettingsActivity.EXTRA_SECTION, ClaudedroidSettingsActivity.SECTION_SECURITY))).icon(R.drawable.claudedroid_ic_key)
            .option(getString(R.string.claudedroid_rules_title), ClaudedroidRules.summary(this, mChat.getProject().id), false,
                () -> ClaudedroidRules.show(this, mChat.getProject(), () -> {})).icon(R.drawable.claudedroid_ic_lock)
            .show();
    }

    private void setMode(String mode) {
        mChat.setMode(mode);
        updateMode();
    }

    /** Open while the list of models is loading: refreshed when it arrives. */
    @Nullable private ClaudedroidSheet mModelSheet;

    private void chooseModel() {
        ClaudedroidSheet sheet = ClaudedroidModelSheets.models(this, mChat.getModel(), model -> mChat.setModel(model));
        if (ClaudedroidModels.isKnown()) {
            sheet.note(getString(R.string.claudedroid_model_note));
            offerForNewChats(sheet);
            mModelSheet = null;
        } else {
            mModelSheet = sheet;
            mChat.loadModels();
        }
        sheet.show();
    }

    private void chooseEffort() {
        ClaudedroidSheet sheet = ClaudedroidModelSheets.efforts(this, mChat.getEffortLevels(), mChat.getEffort(), effort -> mChat.setEffort(effort));
        if (mChat.hasUltracode()) {
            ClaudedroidChat chat = mChat; // the panel stays open: this one's, whatever is on screen then
            sheet.first(new ClaudedroidUltracodeBar(this, chat.isUltracode(), chat::setUltracode));
        }
        sheet.note(getString(R.string.claudedroid_effort_note));
        offerForNewChats(sheet);
        sheet.show();
    }

    /** Each chat has its own model and effort: this one's can be the new chats' too. */
    private void offerForNewChats(ClaudedroidSheet sheet) {
        if (!mChat.isOwnModel()) return;
        String effort = mChat.getEffort();
        sheet.action(getString(R.string.claudedroid_model_for_new, ClaudedroidModels.getName(mChat.getModel())
            + (effort.isEmpty() ? "" : " · " + ClaudedroidModelSheets.effortName(this, effort))), () -> mChat.useModelInNewChats());
    }

    private void updateModel() {
        mModel.setText(ClaudedroidModels.getName(mChat.getModel()));
        String effort = ClaudedroidModelSheets.effortName(this, mChat.getEffort());
        boolean ultracode = mChat.isUltracode();
        // The three buttons fit in the row of a phone: short, and without arrows.
        mEffort.setText(ultracode ? getString(R.string.claudedroid_ultracode) : mChat.getEffort().isEmpty() ? getString(R.string.claudedroid_effort_auto_short) : effort);
        mEffort.setTextColor(ultracode ? ClaudedroidTheme.accent(this) : ClaudedroidTheme.color(this, R.attr.cdText));
        mEffort.setContentDescription(getString(R.string.claudedroid_effort_button, ultracode ? getString(R.string.claudedroid_ultracode) + " · " + effort : effort));
        mEffort.setVisibility(mChat.getEffortLevels().isEmpty() ? View.GONE : View.VISIBLE); // Haiku 4.5 has none
        if (ultracode) { // its name says it all
            mEffort.setCompoundDrawablesRelative(null, null, null, null);
            return;
        }
        android.graphics.drawable.Drawable icon = ClaudedroidViews.small(this, R.drawable.claudedroid_ic_effort, R.attr.cdText);
        icon.setBounds(0, 0, dp(14), dp(14));
        mEffort.setCompoundDrawablePadding(dp(4));
        mEffort.setCompoundDrawablesRelative(icon, null, null, null); // "High" alone would not say of what
    }

    @Override
    public void onSettingsChanged() {
        updateMode();
        updateModel();
    }

    @Override
    public void onModelsChanged() {
        updateModel();
        if (mModelSheet != null && mModelSheet.isShowing()) {
            mModelSheet.dismiss();
            chooseModel();
        }
    }

    /** The keyboard would cover the menu's lower rows. */
    void hideKeyboard() {
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
            .hideSoftInputFromWindow(mInput.getWindowToken(), 0);
        mInput.clearFocus();
    }

    @Override
    public void onBackPressed() {
        if (mTutorial != null && mTutorial.isShowing()) mTutorial.end();
        else if (mPanel.isOpen()) mPanel.close();
        else if (mMenu.onBack()) return;
        else if (mSearch.isOpen()) mSearch.close();
        else super.onBackPressed();
    }

    // ---------------------------------------------------------------- first time: tour; after an update: what is new

    @Nullable private ClaudedroidTutorial mTutorial;

    private void showTutorialOrNews() {
        if (isFinishing() || mTutorial != null && mTutorial.isShowing()) return;
        if (!ClaudedroidTutorial.isDone(this)) {
            hideKeyboard();
            mPanel.close();
            mMenu.close();
            mTutorial = ClaudedroidTutorial.show(this, new ClaudedroidTutorial.Step[]{
                new ClaudedroidTutorial.Step(0, R.string.claudedroid_tutorial_welcome, R.string.claudedroid_tutorial_welcome_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_input, R.string.claudedroid_tutorial_input, R.string.claudedroid_tutorial_input_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_attach, R.string.claudedroid_tutorial_attach, R.string.claudedroid_tutorial_attach_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_mode, R.string.claudedroid_tutorial_mode, R.string.claudedroid_tutorial_mode_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_model, R.string.claudedroid_tutorial_model, R.string.claudedroid_tutorial_model_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_effort, R.string.claudedroid_tutorial_effort, R.string.claudedroid_tutorial_effort_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_mic, R.string.claudedroid_tutorial_mic, R.string.claudedroid_tutorial_mic_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_menu, R.string.claudedroid_tutorial_menu, R.string.claudedroid_tutorial_menu_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_title, R.string.claudedroid_tutorial_project, R.string.claudedroid_tutorial_project_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_panel_button, R.string.claudedroid_tutorial_panel, R.string.claudedroid_tutorial_panel_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_new, R.string.claudedroid_tutorial_new, R.string.claudedroid_tutorial_new_text),
                new ClaudedroidTutorial.Step(0, R.string.claudedroid_tutorial_end, R.string.claudedroid_tutorial_end_text),
            }, () -> ClaudedroidNews.markSeen(this)); // the tour already tells what there is
            return;
        }
        if (!showCut() && !ClaudedroidInstaller.offerRenewal(this)) ClaudedroidNews.showIfUpdated(this);
    }

    /** The last answer was cut off: says why, once, and offers Diagnostics. Returns whether there was something to say. */
    private boolean showCut() {
        ClaudedroidDiagnostics.Cut cut = ClaudedroidDiagnostics.takeUnseenCut(this);
        if (cut == null) return false;
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_cut_title)
            .setMessage(getString(cut.text) + "\n\n" + getString(R.string.claudedroid_cut_message))
            .setPositiveButton(R.string.claudedroid_cut_open, (d, which) ->
                startActivity(new Intent(this, ClaudedroidDiagnosticsActivity.class)))
            .setNegativeButton(R.string.claudedroid_news_ok, null);
        if (mChat.wasCut()) dialog.setNeutralButton(R.string.claudedroid_go_on, (d, which) -> {
            if (mChat.wasCut()) mChat.goOn();
        });
        dialog.show();
        return true;
    }

    // ---------------------------------------------------------------- ideas to start with

    /** A few messages to send with one tap while the chat is empty. */
    private void fillIdeas() {
        mIdeas.removeAllViews();
        if (!mChat.getItems().isEmpty()) return;
        if (!ClaudedroidInstaller.isInstalled()) {
            TextView install = newText(14, R.attr.cdText);
            install.setTextColor(ClaudedroidTheme.accent(this));
            install.setText(R.string.claudedroid_not_installed_tap);
            install.setBackgroundResource(R.drawable.claudedroid_chip_outline);
            install.setPadding(dp(16), dp(11), dp(16), dp(11));
            install.setOnClickListener(v -> needsInstall());
            LinearLayout.LayoutParams installParams = ClaudedroidViews.matchWidth();
            installParams.bottomMargin = dp(8);
            mIdeas.addView(install, installParams);
        }
        int[] ideas;
        if (!mChat.getProject().isGeneral())
            ideas = new int[]{R.string.claudedroid_idea_project_explain, R.string.claudedroid_idea_project_review,
                R.string.claudedroid_idea_project_readme, R.string.claudedroid_idea_project_next};
        else if (ClaudedroidPhone.isEnabled(this))
            ideas = new int[]{R.string.claudedroid_idea_what, R.string.claudedroid_idea_web,
                R.string.claudedroid_idea_phone, R.string.claudedroid_idea_learn};
        else
            ideas = new int[]{R.string.claudedroid_idea_what, R.string.claudedroid_idea_web,
                R.string.claudedroid_idea_downloads, R.string.claudedroid_idea_learn};
        for (int idea : ideas) {
            String text = getString(idea);
            TextView chip = newText(14, R.attr.cdText);
            chip.setText(text);
            chip.setBackgroundResource(R.drawable.claudedroid_chip_outline);
            chip.setPadding(dp(16), dp(11), dp(16), dp(11));
            chip.setOnClickListener(v -> {
                if (mChat.isBusy() || needsInstall() || waitsForOthers(mChat)) return;
                mChat.send(text, new ArrayList<>(), new ArrayList<>());
                mMessages.scrollToBottom();
            });
            LinearLayout.LayoutParams params = ClaudedroidViews.matchWidth();
            params.bottomMargin = dp(8);
            mIdeas.addView(chip, params);
        }
    }

    // ---------------------------------------------------------------- the chat

    /** The provider of the files the app gives to others: photos to take, exported chats. */
    String fileAuthority() {
        return getPackageName() + ".claudedroid.camera";
    }

    /** Shares a chat as a Markdown file (WhatsApp, Drive, email…), with its text for apps that take only text. */
    void shareChat(String markdown, String title) {
        if (markdown.isEmpty()) {
            Toast.makeText(this, R.string.claudedroid_history_unreadable, Toast.LENGTH_LONG).show();
            return;
        }
        String name = title.trim().replaceAll("[^\\p{L}\\p{N} ._-]+", "").replaceAll("\\s+", " ").trim();
        if (name.length() > 60) name = name.substring(0, 60).trim();
        if (name.isEmpty()) name = "Claudedroid";
        File directory = new File(getCacheDir(), "exports");
        //noinspection ResultOfMethodCallIgnored
        directory.mkdirs();
        File file = new File(directory, name + ".md");
        ClaudedroidTheme.writeFile(file, markdown);
        // A copy stays in the phone's Claudedroid/exports folder, easy to find later.
        File exports = ClaudedroidStorage.folder("exports");
        if (exports != null) {
            ClaudedroidTheme.writeFile(new File(exports, name + ".md"), markdown);
            Toast.makeText(this, getString(R.string.claudedroid_export_saved, ClaudedroidStorage.FOLDER_NAME + "/exports"), Toast.LENGTH_SHORT).show();
        }
        Uri uri = FileProvider.getUriForFile(this, fileAuthority(), file);
        Intent send = new Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(name, uri));
        startActivity(Intent.createChooser(send, getString(R.string.claudedroid_export)));
    }

    void confirmNewChat() {
        if (mChat.getItems().isEmpty()) return;
        new AlertDialog.Builder(this)
            .setMessage(getString(R.string.claudedroid_chat_new_confirm)
                + (mChat.isWorking() ? "\n\n" + getString(R.string.claudedroid_apart_goes_on) : ""))
            .setPositiveButton(R.string.claudedroid_chat_new, (dialog, which) -> mChat.clear())
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    /** What comes next ends the commands Claude left running: asks first when there are any. */
    static void confirmTasksEnd(Activity activity, boolean running, Runnable leave) {
        if (!running) {
            leave.run();
            return;
        }
        new AlertDialog.Builder(activity)
            .setMessage(R.string.claudedroid_tasks_end)
            .setPositiveButton(R.string.claudedroid_tasks_end_continue, (dialog, which) -> leave.run())
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    void openTerminal() {
        startActivity(new Intent(this, TermuxActivity.class));
    }

    /** Runs a command of a message in the terminal, in the chat's project (the Run button, already confirmed). */
    /** Sends a text that is not in the box: what is being written there stays. */
    void sendText(String text) {
        if (needsInstall() || waitsForCopy(this) || waitsForOthers(mChat)) return;
        mChat.sendOrQueue(text, new ArrayList<>(), new ArrayList<>());
        mMessages.scrollToBottom();
    }

    void runInTerminal(String command) {
        TermuxActivity.run(this, command, mChat.getProject().getDirectory().getAbsolutePath());
    }

    void openSettings() {
        startActivity(new Intent(this, ClaudedroidSettingsActivity.class));
    }

    void chooseProject() {
        ClaudedroidProjects.showPicker(this, project -> {
            if (!waitsForCopy(this)) mChat.switchProject(project);
        });
    }

    /** Opens the chat with something for Claude in the box, to send it as it is or change it. */
    static void ask(Context context, String text) {
        ask(context, text, null, null);
    }

    static void ask(Context context, String text, @Nullable String picture, @Nullable java.io.File file) {
        context.startActivity(new Intent(context, ClaudedroidChatActivity.class).putExtra(EXTRA_DRAFT, text)
            .putExtra(EXTRA_DRAFT_PICTURE, picture).putExtra(EXTRA_DRAFT_FILE, file == null ? null : file.getAbsolutePath())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    /** Sends this in a new chat, and shows it. */
    static void start(Context context, String text, ArrayList<String> files) {
        context.startActivity(new Intent(context, ClaudedroidChatActivity.class).putExtra(EXTRA_NEW_CHAT, true)
            .putExtra(EXTRA_DRAFT, text).putStringArrayListExtra(EXTRA_DRAFT_SEND, files)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    /** Shortcut "New chat" (long press on the app icon), Share → Claudedroid and {@link #ask}. */
    private void handleIntent(@Nullable Intent intent) {
        if (intent == null) return;
        String draft = intent.getStringExtra(EXTRA_DRAFT);
        ArrayList<String> sent = intent.getStringArrayListExtra(EXTRA_DRAFT_SEND);
        intent.removeExtra(EXTRA_DRAFT);
        intent.removeExtra(EXTRA_DRAFT_SEND);
        if (draft != null && sent == null) {
            String file = intent.getStringExtra(EXTRA_DRAFT_FILE), picture = intent.getStringExtra(EXTRA_DRAFT_PICTURE);
            editMessage(draft, new ArrayList<>(), file == null ? new ArrayList<>() : java.util.Collections.singletonList(file));
            if (picture != null) mAttachments.addPicture(picture);
        }
        if (intent.getBooleanExtra(EXTRA_NEW_CHAT, false)) {
            intent.removeExtra(EXTRA_NEW_CHAT);
            mChat.clear();
        }
        String project = intent.getStringExtra(ClaudedroidShortcuts.EXTRA_PROJECT);
        if (project != null) {
            intent.removeExtra(ClaudedroidShortcuts.EXTRA_PROJECT);
            ClaudedroidShortcuts.onOpen(this, project, intent.getStringExtra(ClaudedroidShortcuts.EXTRA_CHAT));
        }
        useChat(ClaudedroidChat.get(this)); // nobody told it yet: this screen is not visible
        if (draft != null && sent != null) {
            if (needsInstall() || waitsForOthers(mChat) || !mChat.sendOrQueue(draft, new ArrayList<>(), sent)) editMessage(draft, new ArrayList<>(), sent);
        }
        String shared = intent.getStringExtra(EXTRA_SHARED_TEXT);
        ArrayList<Uri> files = intent.getParcelableArrayListExtra(EXTRA_SHARED_FILES);
        if (shared != null || files != null) {
            intent.removeExtra(EXTRA_SHARED_TEXT);
            intent.removeExtra(EXTRA_SHARED_FILES);
            mShare.receive(shared == null ? "" : shared, files == null ? new ArrayList<>() : files);
        }
        if (intent.getBooleanExtra(EXTRA_VOICE, false)) {
            intent.removeExtra(EXTRA_VOICE);
            mInput.post(() -> mVoice.listen());
        }
    }

    private void updateMode() {
        int name;
        switch (mChat.getMode()) {
            case "acceptEdits": name = R.string.claudedroid_chat_mode_acceptEdits; break;
            case "plan": name = R.string.claudedroid_chat_mode_plan; break;
            default: name = R.string.claudedroid_chat_mode_default; break;
        }
        // The user has to see that nothing will be asked, also a week later.
        mMode.setText(ClaudedroidOptions.isAllowAll(this) && !"plan".equals(mChat.getMode()) ? getString(R.string.claudedroid_allow_all_mode) : getString(name));
    }

    private void updateBusy() {
        boolean busy = mChat.isBusy();
        mMessages.updateTyping();
        mMenu.onDoingChanged();
        // Settings > Chat: the screen stays on while Claude works. And in a conversation by voice.
        if (busy && ClaudedroidOptions.isKeepScreenOn(this) || mHandsFree.isOn()) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateSend();
    }

    // ---------------------------------------------------------------- ClaudedroidChat.Listener

    @Override
    public void onItemAdded(ClaudedroidChat.Item item) {
        mMessages.added(item);
        if (item.type == ClaudedroidChat.Type.PERMISSION) {
            mHandsFree.onPermission(item.permission == ClaudedroidChat.PENDING);
            if (item.permission == ClaudedroidChat.PENDING) mInput.announceForAccessibility(getString(R.string.claudedroid_talkback_waits)); // with TalkBack on
        }
        mEmptyBox.setVisibility(View.GONE);
        mSearch.update();
    }

    @Override
    public void onItemChanged(ClaudedroidChat.Item item) {
        mMessages.changed(item);
        if (item.type == ClaudedroidChat.Type.PERMISSION) mHandsFree.onPermission(item.permission == ClaudedroidChat.PENDING);
    }

    @Override
    public void onActivityChanged() {
        mMessages.updateTyping();
    }

    @Override
    public void onBusyChanged(boolean busy) {
        updateBusy();
        if (busy) mHandsFree.onWork();
        if (!busy) {
            showCut();
            updateUsage(); // the turn's tokens and cost arrived with its end
            if (!mHandsFree.isOn() && !ClaudedroidOptions.isSpeak(this)) mInput.announceForAccessibility(getString(R.string.claudedroid_talkback_done));
            if (ClaudedroidOptions.isVibrate(this)) vibrate();
            if (mHandsFree.isOn()) mHandsFree.onAnswer();
            else if (ClaudedroidOptions.isSpeak(this)) speakLastAnswer();
            // Claude may have just changed the style file: show it now (not while reading aloud,
            // the new screen would cut the voice; then it shows on the next visit).
            else if (hasWindowFocus()) mInput.postDelayed(() -> {
                if (!isFinishing() && hasWindowFocus()) ClaudedroidTheme.recreateIfStyleChanged(this);
            }, 400);
        }
    }

    @Override
    public void onCleared(ClaudedroidChat chat) {
        useChat(chat);
        mSearch.close();
        mMessages.rebuild();
    }

    @Override
    public void onStatusChanged() {
        mStatus.update();
        mMenu.onDoingChanged();
    }

    /** Everything around the messages. */
    void refresh() {
        mEmptyBox.setVisibility(mChat.getItems().isEmpty() ? View.VISIBLE : View.GONE);
        mSearch.update();
        fillIdeas();
        ClaudedroidProjects.Project project = mChat.getProject();
        // General's name is taken again here: the language may have changed since the chat was loaded.
        mProject.setText(project.isGeneral() ? getString(R.string.claudedroid_project_general) : project.name);
        ClaudedroidViews.chevron(mProject, R.attr.cdTextSecondary);
        mEmpty.setText(project.isGeneral() ? getString(R.string.claudedroid_chat_empty)
            : getString(R.string.claudedroid_chat_empty_project, project.name));
        // The logo above the greeting.
        android.graphics.drawable.Drawable logo = getDrawable(R.drawable.claudedroid_logo);
        logo.setBounds(0, 0, dp(76), dp(76));
        mEmpty.setCompoundDrawablesRelative(null, logo, null, null);
        mEmpty.setCompoundDrawablePadding(dp(20));
        updateMode();
        updateModel();
        updateBusy();
        updateUsage();
        mStatus.update();
        mMenu.update();
    }

    /** "12.3k tokens · $0.04" under the project name, as chosen in Settings > Appearance. */
    private void updateUsage() {
        String usage = ClaudedroidOptions.getUsage(this);
        long tokens = mChat.getChatTokens();
        double cost = mChat.getChatCost();
        String tokensText = getString(R.string.claudedroid_usage_tokens, ClaudedroidUsage.formatTokens(tokens));
        String costText = ClaudedroidUsage.formatCost(cost);
        String text;
        switch (usage) {
            case ClaudedroidOptions.USAGE_TOKENS: text = tokens > 0 ? tokensText : ""; break;
            case ClaudedroidOptions.USAGE_COST: text = cost > 0 ? costText : ""; break;
            case ClaudedroidOptions.USAGE_BOTH: text = tokens > 0 || cost > 0 ? tokensText + " · " + costText : ""; break;
            default: text = "";
        }
        mUsage.setText(text);
        mUsage.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** The screen may go off again, and the style Claude changed meanwhile shows. */
    void onHandsFreeEnded() {
        updateBusy();
    }

    /** Settings > Chat > Read answers aloud: the last answer of the turn that just ended. */
    private void speakLastAnswer() {
        List<ClaudedroidChat.Item> items = mChat.getItems();
        for (int i = items.size() - 1; i >= 0; i--) {
            ClaudedroidChat.Item item = items.get(i);
            if (item.type == ClaudedroidChat.Type.USER) return; // the turn had no text answer (or was stopped)
            if (item.type == ClaudedroidChat.Type.ASSISTANT && item.text.toString().trim().length() > 0) {
                ClaudedroidSpeech.speak(this, item.text.toString());
                return;
            }
        }
    }

    /** A short tap when an answer ends (Settings > Chat). */
    private void vibrate() {
        android.os.Vibrator vibrator = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (vibrator == null || !vibrator.hasVibrator()) return;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
            vibrator.vibrate(android.os.VibrationEffect.createOneShot(40, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
        else
            //noinspection deprecation
            vibrator.vibrate(40);
    }

    private TextView newText(int sp, int color) {
        return ClaudedroidViews.newText(this, sp, color);
    }

    private int dp(int value) {
        return ClaudedroidViews.dp(this, value);
    }
}

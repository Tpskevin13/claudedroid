package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.graphics.Color;
import android.graphics.Outline;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.termux.R;
import com.termux.shared.termux.shell.ClaudedroidProot;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.noties.markwon.AbstractMarkwonPlugin;
import io.noties.markwon.Markwon;
import io.noties.markwon.core.MarkwonTheme;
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
    /** Widget and tile: start the microphone when the chat opens. */
    static final String EXTRA_VOICE = "voice";
    /** Text shared from another app (Share → Claudedroid): goes into the message box. */
    static final String EXTRA_SHARED_TEXT = "shared_text";
    // A picture shared from another app comes as the intent's data (with read permission).

    private static final int CAMERA_REQUEST_CODE = 1704;
    private static final int GALLERY_REQUEST_CODE = 1705;
    private static final int FILE_REQUEST_CODE = 1706;
    private static final String STATE_PENDING = "pending_images";
    private static final String STATE_PENDING_FILES = "pending_files";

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
    /** The greeting with the ideas to start with, while the chat is empty. */
    private View mEmptyBox;
    private LinearLayout mIdeas;
    /** Under the project name: tokens and/or cost of the chat (Settings > Appearance). */
    private TextView mUsage;
    /** Task list, background tasks, plan limits and context use, above the message box. */
    private LinearLayout mStatus;
    /** The task list unfolded. */
    private boolean mTodosOpen;
    /** Thinking blocks the user opened. */
    private final Set<ClaudedroidChat.Item> mOpenThinking = new HashSet<>();
    /** Messages' text size in sp (Settings > Appearance). */
    private int mTextSize = 16;
    /** Options that need the screen built again when they change. */
    private String mOptions = "";
    private TextView mMode;
    private EditText mInput;
    private ImageButton mSend;
    private TextView mProject;
    private TextView mModel;
    private View mAttachmentsScroll;
    private LinearLayout mAttachments;
    private ClaudedroidVoiceInput mVoice;

    /** Pictures for the next message (files in ~/.claudedroid/attachments). */
    private final ArrayList<String> mPendingImages = new ArrayList<>();
    /** Other files for the next message (PDFs, texts, code). */
    private final ArrayList<String> mPendingFiles = new ArrayList<>();
    /** Where the camera app saves the photo. */
    private File mCameraFile;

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
        ClaudedroidTheme.paintContent(this);
        ClaudedroidPc.resume(this); // "Use from computer" was on when Android closed the app

        mChat = ClaudedroidChat.get(this);
        int orange = ClaudedroidTheme.accent(this);
        int text = ClaudedroidTheme.color(this, R.attr.cdText);
        int surface = ClaudedroidTheme.color(this, R.attr.cdSurface);
        int track = ClaudedroidTheme.color(this, R.attr.cdTrack);
        mMarkwon = Markwon.builder(this)
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(LinkifyPlugin.create())
            .usePlugin(ClaudedroidFileLinks.plugin(this, () -> mChat.getProject().getDirectory()))
            // Code, quotes and links in the theme's colors, like the Claude app.
            .usePlugin(new AbstractMarkwonPlugin() {
                @Override
                public void configureTheme(@NonNull MarkwonTheme.Builder builder) {
                    builder.codeTypeface(Typeface.MONOSPACE)
                        .codeTextColor(orange)
                        .codeBackgroundColor(surface)
                        .codeBlockTypeface(Typeface.MONOSPACE)
                        .codeBlockTextColor(text)
                        .codeBlockBackgroundColor(surface)
                        .codeBlockMargin(dp(14))
                        .blockQuoteColor(orange)
                        .blockQuoteWidth(dp(3))
                        .blockMargin(dp(18))
                        .bulletWidth(dp(6))
                        .listItemColor(orange)
                        .headingBreakHeight(0)
                        .thematicBreakColor(track)
                        .linkColor(orange);
                }
            })
            .build();

        mScroll = findViewById(R.id.claudedroid_chat_scroll);
        mList = findViewById(R.id.claudedroid_chat_list);
        mEmpty = findViewById(R.id.claudedroid_chat_empty);
        mEmptyBox = findViewById(R.id.claudedroid_chat_empty_box);
        mIdeas = findViewById(R.id.claudedroid_chat_ideas);
        mMode = findViewById(R.id.claudedroid_chat_mode);
        mInput = findViewById(R.id.claudedroid_chat_input);
        mSend = findViewById(R.id.claudedroid_chat_send);
        mProject = findViewById(R.id.claudedroid_chat_project);
        mModel = findViewById(R.id.claudedroid_chat_model);
        mAttachmentsScroll = findViewById(R.id.claudedroid_chat_attachments_scroll);
        mAttachments = findViewById(R.id.claudedroid_chat_attachments);
        mCameraFile = new File(getCacheDir(), "camera/photo.jpg");
        mVoice = new ClaudedroidVoiceInput(this, mInput, findViewById(R.id.claudedroid_chat_mic),
            findViewById(R.id.claudedroid_chat_mic_pulse));

        mSend.setOnClickListener(v -> onSendClicked());
        mMode.setOnClickListener(v -> chooseMode());
        mModel.setOnClickListener(v -> chooseModel());
        // "/" typed alone in the box opens the quick commands.
        mInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable text) {
                if (text.toString().equals("/")) {
                    text.clear();
                    chooseCommand();
                }
                updateSend();
            }
        });
        findViewById(R.id.claudedroid_chat_attach).setOnClickListener(v -> chooseAttachment());
        findViewById(R.id.claudedroid_chat_new).setOnClickListener(v -> confirmNewChat());
        findViewById(R.id.claudedroid_chat_title).setOnClickListener(v -> chooseProject());
        mUsage = findViewById(R.id.claudedroid_chat_usage);
        mStatus = findViewById(R.id.claudedroid_chat_status);
        mTextSize = ClaudedroidOptions.getTextSize(this);
        mOptions = ClaudedroidOptions.layoutStamp(this);
        if (ClaudedroidOptions.isEnterSends(this)) {
            // The keyboard's Enter key sends (a new line is still possible by pasting).
            mInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
            mInput.setRawInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
            mInput.setOnEditorActionListener((view, action, event) -> {
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEND) return false;
                if (!mChat.isBusy()) onSendClicked(); // not "stop"
                return true;
            });
        }
        setUpDrawer();
        setUpPanel();
        // Settings opens with everything already found out (account, versions).
        mInput.postDelayed(() -> {
            ClaudedroidSettingsActivity.prefetch(this);
            ClaudedroidUpdater.schedule(this); // the automatic update, if on (after an app update or a restore)
            ClaudedroidSchedule.reschedule(this); // alarms of scheduled tasks (lost when the app is updated)
        }, 4000);

        if (savedInstanceState != null) {
            ArrayList<String> pending = savedInstanceState.getStringArrayList(STATE_PENDING);
            if (pending != null) mPendingImages.addAll(pending);
            ArrayList<String> files = savedInstanceState.getStringArrayList(STATE_PENDING_FILES);
            if (files != null) mPendingFiles.addAll(files);
        }
        showAttachments();

        ClaudedroidPermissions.requestOnStart(this);
        handleIntent(getIntent());
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putStringArrayList(STATE_PENDING, mPendingImages);
        outState.putStringArrayList(STATE_PENDING_FILES, mPendingFiles);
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
        mChat.setListener(this);
        Runnable linkChanged = () -> {
            updatePanelButton();
            if (isPanelOpen()) fillPanel();
        };
        ClaudedroidRemote.setListener(linkChanged);
        ClaudedroidRemote.setMessageListener(() -> {
            // A message from claude.ai or the Claude app: its chat is in the side menu.
            if (mDrawer.isDrawerOpen(androidx.core.view.GravityCompat.START)) fillDrawer();
            Toast.makeText(this, R.string.claudedroid_remote_message, Toast.LENGTH_LONG).show();
        });
        ClaudedroidWebLink.setListener(linkChanged);
        rebuild();
        // Back from a file or Settings with nothing new: where it was, not at the end.
        if (mLeftAt >= 0 && mLeftVersion == mChat.getVersion()) mScroll.post(() -> mScroll.scrollTo(0, mLeftAt));
        // Back from the Accessibility settings: the phone row shows whether it is on now.
        updatePanelButton();
        if (isPanelOpen()) fillPanel();
        ClaudedroidPhone.updateIndicator(this);
        mList.post(this::showTutorialOrNews);
    }

    /** Where the chat was when this screen was left (-1: at the end), and its version then. */
    private int mLeftAt = -1;
    private long mLeftVersion;

    @Override
    protected void onPause() {
        mLeftAt = isAtBottom() ? -1 : mScroll.getScrollY();
        mLeftVersion = mChat.getVersion();
        super.onPause();
        ClaudedroidSecurity.onPause(this);
        mChat.removeListener(this);
        ClaudedroidRemote.setListener(null);
        ClaudedroidRemote.setMessageListener(null);
        ClaudedroidWebLink.setListener(null);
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
        else if (requestCode == CAMERA_REQUEST_CODE && resultCode == RESULT_OK)
            importImage(FileProvider.getUriForFile(this, cameraAuthority(), mCameraFile));
        else if (requestCode == GALLERY_REQUEST_CODE && resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null)
                for (int i = 0; i < data.getClipData().getItemCount(); i++) importImage(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) importImage(data.getData());
        } else if (requestCode == FILE_REQUEST_CODE && resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null)
                for (int i = 0; i < data.getClipData().getItemCount(); i++) importFile(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) importFile(data.getData());
        }
    }

    // ---------------------------------------------------------------- actions

    /** Without Claude Code nothing can be asked: says so, offers to install it, and returns true. */
    private boolean needsInstall() {
        if (ClaudedroidInstaller.isInstalled()) return false;
        hideKeyboard();
        ClaudedroidInstaller.askInstall(this);
        return true;
    }

    /** The button stops Claude, unless there is something to send: then it is sent, or waits its turn. */
    private boolean stops() {
        return mChat.isBusy() && mInput.getText().toString().trim().isEmpty() && mPendingImages.isEmpty() && mPendingFiles.isEmpty();
    }

    private void updateSend() {
        boolean stop = stops();
        mSend.setImageResource(stop ? R.drawable.claudedroid_ic_stop : R.drawable.claudedroid_ic_send);
        mSend.setContentDescription(getString(stop ? R.string.claudedroid_chat_stop
            : mChat.isBusy() ? R.string.claudedroid_queue_add : R.string.claudedroid_chat_send));
    }

    /** A message waiting for Claude to end: send it now, change it or drop it. */
    private void showQueued(ClaudedroidChat.Queued queued) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, queued.label());
        if (!mChat.isBusy())
            sheet.option(getString(R.string.claudedroid_queue_send), null, false, () -> mChat.sendQueued(queued))
                .icon(R.drawable.claudedroid_ic_send);
        sheet.option(getString(R.string.claudedroid_message_edit), null, false, () -> {
                if (!mChat.getQueue().contains(queued)) return; // sent meanwhile
                mChat.removeQueued(queued);
                insertText(queued.text);
                mPendingImages.clear();
                mPendingImages.addAll(queued.images);
                mPendingFiles.clear();
                mPendingFiles.addAll(queued.files);
                showAttachments();
            }).icon(R.drawable.claudedroid_ic_edit)
            .option(getString(R.string.claudedroid_queue_remove), null, false, () -> mChat.removeQueued(queued))
            .icon(R.drawable.claudedroid_ic_delete, R.attr.cdError)
            .show();
    }

    private void onSendClicked() {
        if (stops()) {
            mChat.interrupt();
            return;
        }
        if (needsInstall()) return; // the text stays in the box
        mVoice.cancel(); // or the words still being recognized would come back into the box
        ClaudedroidSpeech.stop(); // a new question: the last answer no longer needs reading
        String text = mInput.getText().toString().trim();
        if (text.isEmpty() && mPendingImages.isEmpty() && mPendingFiles.isEmpty()) return;
        mInput.setText("");
        mChat.sendOrQueue(text, new ArrayList<>(mPendingImages), new ArrayList<>(mPendingFiles));
        mPendingImages.clear();
        mPendingFiles.clear();
        showAttachments();
        scrollToBottom();
    }

    // ---------------------------------------------------------------- pictures

    private String cameraAuthority() {
        return getPackageName() + ".claudedroid.camera";
    }

    /** The + of the message box: attach a picture or a file, or a quick command. */
    private void chooseAttachment() {
        new ClaudedroidSheet(this, null)
            .option(getString(R.string.claudedroid_attach_camera), null, false, this::openCamera)
            .icon(R.drawable.claudedroid_ic_camera)
            .option(getString(R.string.claudedroid_attach_gallery), null, false, this::openGallery)
            .icon(R.drawable.claudedroid_ic_image)
            .option(getString(R.string.claudedroid_attach_file), getString(R.string.claudedroid_attach_file_text), false, this::openFile)
            .icon(R.drawable.claudedroid_ic_file)
            .option(getString(R.string.claudedroid_commands_title), getString(R.string.claudedroid_commands_hint), false, this::chooseCommand)
            .icon(R.drawable.claudedroid_ic_command)
            .option(getString(R.string.claudedroid_snippets_title), getString(R.string.claudedroid_snippets_hint), false, this::chooseSnippet)
            .icon(R.drawable.claudedroid_ic_bookmark)
            .show();
    }

    /** Saved messages (the same saved texts as the quick commands): tap puts one in the box, hold deletes it. */
    private void chooseSnippet() {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_snippets_title));
        String typed = mInput.getText().toString().trim();
        if (!typed.isEmpty())
            sheet.option(getString(R.string.claudedroid_snippets_save), typed, false, () -> {
                mChat.addPhrase(typed);
                Toast.makeText(this, R.string.claudedroid_snippets_saved, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_plus);
        List<String> snippets = mChat.getPhrases();
        for (String snippet : snippets)
            sheet.option(snippet, null, false, () -> {
                mInput.setText("");
                insertText(snippet);
            }, () -> new AlertDialog.Builder(this)
                .setMessage(getString(R.string.claudedroid_snippets_delete, snippet))
                .setPositiveButton(R.string.claudedroid_mcp_delete, (d, w) -> mChat.removePhrase(snippet))
                .setNegativeButton(android.R.string.cancel, null)
                .show()).icon(R.drawable.claudedroid_ic_bookmark, R.attr.cdTextSecondary);
        sheet.note(getString(snippets.isEmpty() ? R.string.claudedroid_snippets_empty : R.string.claudedroid_snippets_note));
        sheet.show();
    }

    private void openFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, FILE_REQUEST_CODE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
        }
    }

    /** Copies the file in the background and adds it to the next message. */
    private void importFile(Uri uri) {
        new Thread(() -> {
            String path = ClaudedroidImages.importFile(this, uri);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (path == null) {
                    Toast.makeText(this, R.string.claudedroid_attach_file_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                mPendingFiles.add(path);
                showAttachments();
            });
        }, "claudedroid-file").start();
    }

    private void openCamera() {
        //noinspection ResultOfMethodCallIgnored
        mCameraFile.getParentFile().mkdirs();
        Uri uri = FileProvider.getUriForFile(this, cameraAuthority(), mCameraFile);
        Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        // Older Androids only give the permission through the clip data.
        intent.setClipData(ClipData.newRawUri("", uri));
        try {
            startActivityForResult(intent, CAMERA_REQUEST_CODE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
        }
    }

    private void openGallery() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT)
            .setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, GALLERY_REQUEST_CODE);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
        }
    }

    /** Copies the picture in the background and adds it to the next message. */
    private void importImage(Uri uri) {
        new Thread(() -> {
            String path = ClaudedroidImages.importImage(this, uri);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (path == null) {
                    Toast.makeText(this, R.string.claudedroid_attach_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                mPendingImages.add(path);
                showAttachments();
            });
        }, "claudedroid-image").start();
    }

    /** The pictures waiting to be sent; tapping one removes it. */
    private void showAttachments() {
        updateSend();
        mAttachments.removeAllViews();
        mAttachmentsScroll.setVisibility(mPendingImages.isEmpty() && mPendingFiles.isEmpty() ? View.GONE : View.VISIBLE);
        for (String path : mPendingFiles) {
            // A file: a chip with its name and a ✕.
            TextView chip = newText(13, R.attr.cdText);
            chip.setText(new File(path).getName());
            chip.setCompoundDrawablePadding(dp(8));
            chip.setCompoundDrawablesRelative(small(R.drawable.claudedroid_ic_file, 0), null, small(R.drawable.claudedroid_ic_close, R.attr.cdTextSecondary), null);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            chip.setMaxWidth(dp(220));
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setBackgroundResource(R.drawable.claudedroid_chip);
            chip.setPadding(dp(12), 0, dp(12), 0);
            chip.setContentDescription(getString(R.string.claudedroid_attach_remove));
            chip.setOnClickListener(v -> {
                mPendingFiles.remove(path);
                showAttachments();
            });
            LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            chipParams.topMargin = dp(8);
            chipParams.setMarginEnd(dp(8));
            mAttachments.addView(chip, chipParams);
        }
        for (String path : mPendingImages) {
            // The picture with rounded corners and a ✕ in its corner to remove it.
            FrameLayout frame = new FrameLayout(this);
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(ClaudedroidImages.thumbnail(path, dp(128)));
            image.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(12));
                }
            });
            image.setClipToOutline(true);
            FrameLayout.LayoutParams imageParams = new FrameLayout.LayoutParams(dp(64), dp(64));
            imageParams.topMargin = dp(8);
            imageParams.setMarginEnd(dp(8));
            frame.addView(image, imageParams);

            ImageView remove = new ImageView(this);
            remove.setImageDrawable(ClaudedroidTheme.icon(this, R.drawable.claudedroid_ic_close, Color.WHITE));
            remove.setPadding(dp(5), dp(5), dp(5), dp(5));
            remove.setBackgroundResource(R.drawable.claudedroid_remove_badge);
            remove.setContentDescription(getString(R.string.claudedroid_attach_remove));
            FrameLayout.LayoutParams removeParams = new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP | Gravity.END);
            frame.addView(remove, removeParams);

            View.OnClickListener onRemove = v -> {
                mPendingImages.remove(path);
                showAttachments();
            };
            remove.setOnClickListener(onRemove);
            image.setOnClickListener(onRemove);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd(dp(4));
            mAttachments.addView(frame, params);
        }
    }

    // ---------------------------------------------------------------- mode and model

    private void chooseMode() {
        String current = mChat.getMode();
        new ClaudedroidSheet(this, getString(R.string.claudedroid_mode_title))
            .option(getString(R.string.claudedroid_chat_mode_default), getString(R.string.claudedroid_mode_default_text),
                "default".equals(current), () -> setMode("default"))
            .option(getString(R.string.claudedroid_chat_mode_acceptEdits), getString(R.string.claudedroid_mode_acceptEdits_text),
                "acceptEdits".equals(current), () -> setMode("acceptEdits"))
            .option(getString(R.string.claudedroid_chat_mode_plan), getString(R.string.claudedroid_mode_plan_text),
                "plan".equals(current), () -> setMode("plan"))
            .show();
    }

    private void setMode(String mode) {
        mChat.setMode(mode);
        updateMode();
    }

    /** Open while the list of models is loading: refreshed when it arrives. */
    @Nullable private ClaudedroidSheet mModelSheet;

    /** The models Claude Code offers (as /model in the terminal); older ones under "More models". */
    private void chooseModel() {
        String current = mChat.getModel();
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_model_title));
        boolean more = false;
        for (ClaudedroidChat.Model model : mChat.getModels()) {
            if (model.more && !more) {
                more = true;
                sheet.note(getString(R.string.claudedroid_model_more));
            }
            String name = "default".equals(model.value) && model.description.isEmpty()
                ? getString(R.string.claudedroid_model_default) : model.name;
            sheet.option(name, model.description, model.value.equals(current), () -> {
                mChat.setModel(model.value);
                updateModel();
            });
        }
        List<String> levels = mChat.getEffortLevels();
        if (!levels.isEmpty()) {
            // How much Claude thinks before answering (as /effort in the terminal).
            String effort = mChat.getEffort();
            sheet.note(getString(R.string.claudedroid_effort_title));
            sheet.option(getString(R.string.claudedroid_effort_auto), getString(R.string.claudedroid_effort_auto_text), effort.isEmpty(), () -> {
                mChat.setEffort("");
                updateModel();
            });
            for (String level : levels)
                sheet.option(effortName(level), effortText(level), level.equals(effort), () -> {
                    mChat.setEffort(level);
                    updateModel();
                });
        }
        if (!mChat.hasModelList()) {
            sheet.note(getString(R.string.claudedroid_model_loading));
            mModelSheet = sheet;
            mChat.loadModels();
        } else {
            sheet.note(getString(R.string.claudedroid_model_note));
            mModelSheet = null;
        }
        sheet.show();
    }

    private void updateModel() {
        String effort = mChat.getEffort();
        mModel.setText(mChat.getModelName() + (effort.isEmpty() || !mChat.getEffortLevels().contains(effort)
            ? "" : " · " + effortName(effort)));
        chevron(mModel, R.attr.cdText);
    }

    /** An icon at text size, for chips and options (colorAttr 0: orange). */
    private android.graphics.drawable.Drawable small(int drawable, int colorAttr) {
        android.graphics.drawable.Drawable icon = colorAttr == 0 ? getDrawable(drawable).mutate()
            : ClaudedroidTheme.icon(this, drawable, ClaudedroidTheme.color(this, colorAttr));
        icon.setBounds(0, 0, dp(18), dp(18));
        return icon;
    }

    /** A small arrow at the end of a button that opens a list (colorAttr 0: orange). */
    private void chevron(TextView view, int colorAttr) {
        view.setCompoundDrawablePadding(dp(2));
        android.graphics.drawable.Drawable icon = small(R.drawable.claudedroid_ic_chevron_down, colorAttr);
        icon.setBounds(0, 0, dp(14), dp(14));
        view.setCompoundDrawablesRelative(null, null, icon, null);
    }

    private String effortName(String level) {
        switch (level) {
            case "low": return getString(R.string.claudedroid_effort_low);
            case "medium": return getString(R.string.claudedroid_effort_medium);
            case "high": return getString(R.string.claudedroid_effort_high);
            case "xhigh": return getString(R.string.claudedroid_effort_xhigh);
            case "max": return getString(R.string.claudedroid_effort_max);
            default: return level;
        }
    }

    @Nullable
    private String effortText(String level) {
        switch (level) {
            case "low": return getString(R.string.claudedroid_effort_low_text);
            case "high": return getString(R.string.claudedroid_effort_high_text);
            case "max": return getString(R.string.claudedroid_effort_max_text);
            default: return null;
        }
    }

    // ---------------------------------------------------------------- quick commands

    /** Saved texts and Claude Code's slash commands: a tap puts one in the message box. */
    private void chooseCommand() {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_commands_title))
            .search(getString(R.string.claudedroid_commands_search));
        String typed = mInput.getText().toString().trim();
        if (!typed.isEmpty())
            sheet.action(getString(R.string.claudedroid_commands_save), () -> {
                mChat.addPhrase(typed);
                Toast.makeText(this, R.string.claudedroid_commands_saved, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_plus);
        List<String> phrases = mChat.getPhrases();
        if (!phrases.isEmpty()) sheet.note(getString(R.string.claudedroid_commands_phrases));
        for (String phrase : phrases)
            sheet.option(phrase, null, false, () -> insertText(phrase), () -> new AlertDialog.Builder(this)
                    .setMessage(getString(R.string.claudedroid_commands_delete_confirm, phrase))
                    .setPositiveButton(R.string.claudedroid_history_delete, (d, w) -> mChat.removePhrase(phrase))
                    .setNegativeButton(R.string.claudedroid_chat_cancel, null)
                    .show())
                .searchText(phrase);
        if (phrases.isEmpty()) sheet.note(getString(R.string.claudedroid_commands_phrases_hint));
        List<ClaudedroidChat.Command> commands = mChat.getCommands();
        if (!commands.isEmpty()) sheet.note(getString(R.string.claudedroid_commands_slash));
        for (ClaudedroidChat.Command command : commands) {
            String description = command.description.length() > 140 ? command.description.substring(0, 140) + "…" : command.description;
            sheet.option("/" + command.name, description, false, () -> insertText("/" + command.name + " "))
                .searchText(command.name + " " + command.description);
        }
        if (commands.isEmpty()) {
            sheet.note(getString(R.string.claudedroid_model_loading));
            mChat.loadModels();
        }
        sheet.show();
    }

    /** Replaces the message box's text and opens the keyboard. */
    private void insertText(String text) {
        mInput.setText(text);
        mInput.setSelection(text.length());
        mInput.requestFocus();
        android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.showSoftInput(mInput, 0);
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

    // ---------------------------------------------------------------- history and export

    // ---------------------------------------------------------------- side menu

    private androidx.drawerlayout.widget.DrawerLayout mDrawer;
    private LinearLayout mDrawerTop, mDrawerChats, mDrawerBottom;
    private EditText mDrawerSearch;

    private void setUpDrawer() {
        mDrawer = findViewById(R.id.claudedroid_chat_drawer);
        mDrawerTop = findViewById(R.id.claudedroid_drawer_top);
        mDrawerChats = findViewById(R.id.claudedroid_drawer_chats);
        mDrawerBottom = findViewById(R.id.claudedroid_drawer_bottom);
        mDrawerSearch = findViewById(R.id.claudedroid_drawer_search);
        mDrawerSearch.setCompoundDrawablesRelative(small(R.drawable.claudedroid_ic_search, R.attr.cdTextSecondary), null, null, null);
        findViewById(R.id.claudedroid_chat_menu).setOnClickListener(v -> {
            hideKeyboard();
            fillDrawer();
            mDrawer.openDrawer(androidx.core.view.GravityCompat.START);
        });
        mDrawerSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable text) {
                // Each search reads the saved chats: wait until typing pauses.
                mDrawerChats.removeCallbacks(mFillChats);
                mDrawerChats.postDelayed(mFillChats, 200);
            }
        });
        mDrawer.addDrawerListener(new androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerStateChanged(int state) {
                // Opened with a swipe: up to date before it shows.
                if (state == androidx.drawerlayout.widget.DrawerLayout.STATE_DRAGGING && !mDrawer.isDrawerOpen(androidx.core.view.GravityCompat.START)) {
                    hideKeyboard();
                    fillDrawer();
                }
            }

            @Override
            public void onDrawerClosed(View drawer) {
                mDrawerSearch.setText("");
                mDrawerSearch.clearFocus();
                ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(mDrawerSearch.getWindowToken(), 0);
            }
        });
    }

    /** The keyboard would cover the menu's lower rows. */
    private void hideKeyboard() {
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
            .hideSoftInputFromWindow(mInput.getWindowToken(), 0);
        mInput.clearFocus();
    }

    private void closeDrawer() {
        mDrawer.closeDrawer(androidx.core.view.GravityCompat.START);
    }

    @Override
    public void onBackPressed() {
        if (mTutorial != null && mTutorial.isShowing()) mTutorial.end();
        else if (isPanelOpen()) closePanel();
        else if (mDrawer != null && mDrawer.isDrawerOpen(androidx.core.view.GravityCompat.START)) closeDrawer();
        else super.onBackPressed();
    }

    // ---------------------------------------------------------------- first time: tour; after an update: what is new

    @Nullable private ClaudedroidTutorial mTutorial;

    private void showTutorialOrNews() {
        if (isFinishing() || mTutorial != null && mTutorial.isShowing()) return;
        if (!ClaudedroidTutorial.isDone(this)) {
            hideKeyboard();
            closePanel();
            if (mDrawer != null) closeDrawer();
            mTutorial = ClaudedroidTutorial.show(this, new ClaudedroidTutorial.Step[]{
                new ClaudedroidTutorial.Step(0, R.string.claudedroid_tutorial_welcome, R.string.claudedroid_tutorial_welcome_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_input, R.string.claudedroid_tutorial_input, R.string.claudedroid_tutorial_input_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_attach, R.string.claudedroid_tutorial_attach, R.string.claudedroid_tutorial_attach_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_mode, R.string.claudedroid_tutorial_mode, R.string.claudedroid_tutorial_mode_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_model, R.string.claudedroid_tutorial_model, R.string.claudedroid_tutorial_model_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_mic, R.string.claudedroid_tutorial_mic, R.string.claudedroid_tutorial_mic_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_menu, R.string.claudedroid_tutorial_menu, R.string.claudedroid_tutorial_menu_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_title, R.string.claudedroid_tutorial_project, R.string.claudedroid_tutorial_project_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_panel_button, R.string.claudedroid_tutorial_panel, R.string.claudedroid_tutorial_panel_text),
                new ClaudedroidTutorial.Step(R.id.claudedroid_chat_new, R.string.claudedroid_tutorial_new, R.string.claudedroid_tutorial_new_text),
                new ClaudedroidTutorial.Step(0, R.string.claudedroid_tutorial_end, R.string.claudedroid_tutorial_end_text),
            }, () -> ClaudedroidNews.markSeen(this)); // the tour already tells what there is
            return;
        }
        if (!showCut()) ClaudedroidNews.showIfUpdated(this);
    }

    /** The last answer was cut off: says why, once, and offers Diagnostics. Returns whether there was something to say. */
    private boolean showCut() {
        ClaudedroidDiagnostics.Cut cut = ClaudedroidDiagnostics.takeUnseenCut(this);
        if (cut == null) return false;
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_cut_title)
            .setMessage(getString(cut.text) + "\n\n" + getString(R.string.claudedroid_cut_message))
            .setPositiveButton(R.string.claudedroid_cut_open, (dialog, which) ->
                startActivity(new Intent(this, ClaudedroidDiagnosticsActivity.class)))
            .setNegativeButton(R.string.claudedroid_news_ok, null)
            .show();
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
            LinearLayout.LayoutParams installParams = matchWidth();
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
                if (mChat.isBusy() || needsInstall()) return;
                mChat.send(text, new ArrayList<>(), new ArrayList<>());
                scrollToBottom();
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = dp(8);
            mIdeas.addView(chip, params);
        }
    }

    // ---------------------------------------------------------------- session panel

    /** Unfolds under the top bar: the working folder, its Git branch and phone control. */
    private LinearLayout mPanel;
    /** What unfolds: it scrolls when the rows do not fit. */
    private android.widget.ScrollView mPanelBox;
    private View mPanelScrim;
    private ImageButton mPanelButton;

    private void setUpPanel() {
        mPanel = findViewById(R.id.claudedroid_panel);
        mPanelBox = findViewById(R.id.claudedroid_panel_box);
        mPanelBox.setClipToOutline(true); // the rows stay inside the round corners
        mPanelScrim = findViewById(R.id.claudedroid_panel_scrim);
        mPanelButton = findViewById(R.id.claudedroid_chat_panel_button);
        mPanelButton.setOnClickListener(v -> {
            if (isPanelOpen()) closePanel();
            else openPanel();
        });
        mPanelScrim.setOnClickListener(v -> closePanel());
        updatePanelButton();
    }

    private boolean isPanelOpen() {
        return mPanelBox != null && mPanelBox.getVisibility() == View.VISIBLE;
    }

    /** The sliders get a dot while Claude can use the phone. */
    private void updatePanelButton() {
        if (mPanelButton == null) return;
        boolean active = ClaudedroidPhone.isEnabled(this) || ClaudedroidRemote.isRunning() || ClaudedroidWebLink.isRunning();
        mPanelButton.setImageResource(active ? R.drawable.claudedroid_ic_tune_active : R.drawable.claudedroid_ic_tune);
        mPanelButton.setContentDescription(getString(active ? R.string.claudedroid_panel_active : R.string.claudedroid_panel));
    }

    private void openPanel() {
        hideKeyboard();
        if (mDrawer != null && mDrawer.isDrawerOpen(androidx.core.view.GravityCompat.START)) closeDrawer();
        fillPanel();
        mPanelBox.scrollTo(0, 0);
        mPanelScrim.setVisibility(View.VISIBLE);
        mPanelScrim.setAlpha(0f);
        mPanelScrim.animate().alpha(1f).setDuration(180).start();
        mPanelBox.setVisibility(View.VISIBLE);
        // It unfolds from the button, at the top right.
        mPanelBox.post(() -> {
            mPanelBox.setPivotX(mPanelBox.getWidth() - dp(60));
            mPanelBox.setPivotY(0);
        });
        mPanelBox.setAlpha(0f);
        mPanelBox.setScaleY(0.6f);
        mPanelBox.setScaleX(0.92f);
        mPanelBox.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    private void closePanel() {
        if (!isPanelOpen()) return;
        mPanelScrim.animate().alpha(0f).setDuration(150).withEndAction(() -> mPanelScrim.setVisibility(View.GONE)).start();
        mPanelBox.animate().alpha(0f).scaleY(0.6f).scaleX(0.92f).setDuration(150)
            .withEndAction(() -> mPanelBox.setVisibility(View.GONE)).start();
    }

    private void fillPanel() {
        mPanel.removeAllViews();
        ClaudedroidProjects.Project project = mChat.getProject();
        File directory = project.getDirectory();
        String claudePath = ClaudedroidProot.toVirtualPath(directory.getAbsolutePath());

        TextView header = newText(12, R.attr.cdTextSecondary);
        header.setText(R.string.claudedroid_panel_title);
        header.setLetterSpacing(0.06f);
        header.setPadding(dp(20), dp(6), dp(20), dp(4));
        mPanel.addView(header);

        // The folder Claude works in: tap to see its files, the copy button copies the path.
        ImageButton copy = new ImageButton(this);
        copy.setImageDrawable(ClaudedroidTheme.icon(this, R.drawable.claudedroid_ic_copy, ClaudedroidTheme.color(this, R.attr.cdTextSecondary)));
        copy.setBackgroundResource(R.drawable.claudedroid_drawer_row);
        copy.setContentDescription(getString(R.string.claudedroid_panel_copy));
        copy.setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("path", claudePath));
            Toast.makeText(this, R.string.claudedroid_panel_copied, Toast.LENGTH_SHORT).show();
        });
        mPanel.addView(panelRow(R.drawable.claudedroid_ic_folder, getString(R.string.claudedroid_panel_folder),
            folderText(project), copy, () -> {
                closePanel();
                ClaudedroidFiles.show(this, directory);
            }));
        mPanel.addView(panelRow(R.drawable.claudedroid_ic_globe, getString(R.string.claudedroid_preview_title),
            getString(R.string.claudedroid_preview_text), null, () -> {
                closePanel();
                ClaudedroidWebActivity.choose(this, directory);
            }));

        String branch = gitBranch(directory);
        if (branch != null)
            mPanel.addView(panelRow(R.drawable.claudedroid_ic_branch, getString(R.string.claudedroid_panel_branch), branch, null, null));

        // CLAUDE.md: what Claude reads at the start of every chat.
        mPanel.addView(panelRow(R.drawable.claudedroid_ic_instructions, getString(project.isGeneral()
                ? R.string.claudedroid_instructions_general : R.string.claudedroid_instructions_title),
            ClaudedroidInstructions.summary(this, project), null, () -> {
                closePanel();
                ClaudedroidInstructions.edit(this, project, () -> {});
            }));

        if (!mChat.getItems().isEmpty())
            mPanel.addView(panelRow(R.drawable.claudedroid_ic_share, getString(R.string.claudedroid_export_current),
                getString(R.string.claudedroid_export_text), null, () -> {
                    closePanel();
                    shareChat(mChat.exportCurrent(), mChat.getTitle());
                }));

        View divider = new View(this);
        divider.setBackgroundColor(ClaudedroidTheme.color(this, R.attr.cdTrack));
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2));
        line.setMargins(dp(20), dp(6), dp(20), dp(6));
        mPanel.addView(divider, line);

        // The user's MCP servers.
        int servers = ClaudedroidMcp.list(this).size(), enabledServers = ClaudedroidMcp.countEnabled(this);
        mPanel.addView(panelRow(R.drawable.claudedroid_ic_plug, getString(R.string.claudedroid_mcp_title),
            servers == 0 ? getString(R.string.claudedroid_mcp_none)
                : getResources().getQuantityString(R.plurals.claudedroid_mcp_count, enabledServers, enabledServers, servers),
            null, () -> {
                closePanel();
                ClaudedroidMcp.show(this, () -> {});
            }));

        // Remote Control: this session from claude.ai/code or the Claude app.
        ClaudedroidRemote.State remote = ClaudedroidRemote.getState();
        boolean remoteOn = ClaudedroidRemote.isRunning();
        String remoteText;
        if (remote == ClaudedroidRemote.State.ON) remoteText = getString(R.string.claudedroid_remote_on, ClaudedroidRemote.getFolder());
        else if (remote == ClaudedroidRemote.State.STARTING) remoteText = getString(R.string.claudedroid_remote_starting);
        else if (remote == ClaudedroidRemote.State.FAILED) remoteText = getString(R.string.claudedroid_remote_failed);
        else remoteText = getString(R.string.claudedroid_remote_off);
        View remoteRow = panelRow(R.drawable.claudedroid_ic_remote, getString(R.string.claudedroid_remote_title), remoteText,
            panelSwitch(remoteOn), () -> {
                if (remote == ClaudedroidRemote.State.ON) remoteOptions();
                else if (remoteOn) ClaudedroidRemote.stop(this);
                else if (remote == ClaudedroidRemote.State.FAILED) remoteFailed();
                else confirmRemote();
            });
        if (remote == ClaudedroidRemote.State.FAILED)
            ((TextView) remoteRow.findViewWithTag("text")).setTextColor(ClaudedroidTheme.accent(this));
        mPanel.addView(remoteRow);

        // Web link: this same chat from any browser.
        ClaudedroidWebLink.State web = ClaudedroidWebLink.getState();
        boolean webOn = ClaudedroidWebLink.isRunning();
        int webText = web == ClaudedroidWebLink.State.ON ? R.string.claudedroid_web_on
            : web == ClaudedroidWebLink.State.STARTING ? R.string.claudedroid_web_starting
            : web == ClaudedroidWebLink.State.FAILED ? R.string.claudedroid_web_failed : R.string.claudedroid_web_off;
        View webRow = panelRow(R.drawable.claudedroid_ic_link, getString(R.string.claudedroid_web_title), getString(webText),
            panelSwitch(webOn), () -> {
                if (web == ClaudedroidWebLink.State.ON) webLinkOptions();
                else if (webOn) ClaudedroidWebLink.stop(this);
                else if (web == ClaudedroidWebLink.State.FAILED) webLinkFailed();
                else confirmWebLink();
            });
        if (web == ClaudedroidWebLink.State.FAILED || web == ClaudedroidWebLink.State.ON)
            ((TextView) webRow.findViewWithTag("text")).setTextColor(ClaudedroidTheme.accent(this));
        mPanel.addView(webRow);

        // Phone control.
        boolean enabled = ClaudedroidPhone.isEnabled(this);
        boolean service = ClaudedroidPhone.isServiceOn(this);
        android.widget.Switch control = panelSwitch(enabled);
        View phone = panelRow(R.drawable.claudedroid_ic_phone_control, getString(R.string.claudedroid_phone_title),
            getString(!enabled ? R.string.claudedroid_phone_off : service ? R.string.claudedroid_phone_on : R.string.claudedroid_phone_needs_service),
            control, () -> {
                if (!enabled) confirmPhoneControl();
                else if (!service) explainAccessibility();
                else {
                    ClaudedroidPhone.setEnabled(this, false);
                    updatePanelButton();
                    fillPanel();
                }
            });
        if (enabled && !service)
            ((TextView) phone.findViewWithTag("text")).setTextColor(ClaudedroidTheme.accent(this));
        mPanel.addView(phone);
        if (enabled) {
            boolean ask = ClaudedroidPhone.isAsk(this);
            mPanel.addView(panelRow(R.drawable.claudedroid_ic_lock, getString(R.string.claudedroid_phone_ask),
                getString(ask ? R.string.claudedroid_phone_ask_on : R.string.claudedroid_phone_ask_off), panelSwitch(ask), () -> {
                    ClaudedroidPhone.setAsk(this, !ask);
                    fillPanel();
                }));
        }
    }

    private void confirmRemote() {
        if (needsInstall()) return;
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_remote_title)
            .setMessage(getString(R.string.claudedroid_remote_explain, folderText(mChat.getProject())))
            .setPositiveButton(R.string.claudedroid_remote_start, (d, w) -> {
                ClaudedroidProjects.Project project = mChat.getProject();
                String name = "Claudedroid · " + (project.isGeneral() ? getString(R.string.claudedroid_project_general) : project.name);
                ClaudedroidRemote.start(this, project, name);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** While it is on: open the session, copy its link, or stop. */
    private void remoteOptions() {
        String url = ClaudedroidRemote.getUrl();
        new ClaudedroidSheet(this, getString(R.string.claudedroid_remote_title))
            .option(getString(R.string.claudedroid_remote_open), url, false, () -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(this, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
                }
            }).icon(R.drawable.claudedroid_ic_remote)
            .option(getString(R.string.claudedroid_remote_copy), null, false, () -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Remote Control", url));
                Toast.makeText(this, R.string.claudedroid_panel_copied, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_copy)
            .option(getString(R.string.claudedroid_remote_stop), null, false, () -> ClaudedroidRemote.stop(this))
            .icon(R.drawable.claudedroid_ic_stop)
            .note(getString(R.string.claudedroid_remote_note))
            .show();
    }

    private void confirmWebLink() {
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_web_title)
            .setMessage(R.string.claudedroid_web_explain)
            .setPositiveButton(R.string.claudedroid_web_start, (d, w) -> ClaudedroidWebLink.start(this))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** While it is on: open, copy or share the link, or stop it. */
    private void webLinkOptions() {
        String link = ClaudedroidWebLink.getLink();
        if (link == null) return;
        new ClaudedroidSheet(this, getString(R.string.claudedroid_web_title))
            .option(getString(R.string.claudedroid_web_copy), null, false, () -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    ClipData clip = ClipData.newPlainText(getString(R.string.claudedroid_web_title), link);
                    // Android 13+ shows copied text in a preview: marked sensitive, it hides the key.
                    if (android.os.Build.VERSION.SDK_INT >= 24) {
                        android.os.PersistableBundle extras = new android.os.PersistableBundle();
                        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                        clip.getDescription().setExtras(extras);
                    }
                    clipboard.setPrimaryClip(clip);
                }
                Toast.makeText(this, R.string.claudedroid_panel_copied, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_copy)
            .option(getString(R.string.claudedroid_web_share), null, false, () -> {
                Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link);
                startActivity(Intent.createChooser(share, getString(R.string.claudedroid_web_share)));
            }).icon(R.drawable.claudedroid_ic_share)
            .option(getString(R.string.claudedroid_web_open), null, false, () -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(this, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
                }
            }).icon(R.drawable.claudedroid_ic_link)
            .option(getString(R.string.claudedroid_web_stop), null, false, () -> ClaudedroidWebLink.stop(this))
            .icon(R.drawable.claudedroid_ic_stop)
            .note(getString(R.string.claudedroid_web_note))
            .show();
    }

    private void webLinkFailed() {
        String error = ClaudedroidWebLink.getError();
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_web_failed)
            .setMessage(getString(R.string.claudedroid_web_failed_text) + (error == null ? "" : "\n\n" + error))
            .setPositiveButton(R.string.claudedroid_remote_retry, (d, w) -> confirmWebLink())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void remoteFailed() {
        String error = ClaudedroidRemote.getError();
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_remote_failed)
            .setMessage(getString(R.string.claudedroid_remote_failed_text) + (error == null ? "" : "\n\n" + error))
            .setPositiveButton(R.string.claudedroid_remote_retry, (d, w) -> confirmRemote())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** "~/projects/app", or "~ · personal folder" for General. */
    private String folderText(ClaudedroidProjects.Project project) {
        String path = ClaudedroidChat.shortenPath(project.path);
        return "~".equals(path) ? "~ · " + getString(R.string.claudedroid_panel_home) : path;
    }

    /** Shares a chat as a Markdown file (WhatsApp, Drive, email…), with its text for apps that take only text. */
    private void shareChat(String markdown, String title) {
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
        Uri uri = FileProvider.getUriForFile(this, cameraAuthority(), file);
        Intent send = new Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(name, uri));
        startActivity(Intent.createChooser(send, getString(R.string.claudedroid_export)));
    }

    /** A row of the panel: icon, title, text and something at the end (a switch, a button). */
    private View panelRow(int icon, String title, String text, @Nullable View end, @Nullable Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        if (action != null) {
            row.setBackgroundResource(R.drawable.claudedroid_drawer_row); // before the padding: its inset would replace it
            row.setOnClickListener(v -> action.run());
        }
        row.setPadding(dp(20), dp(8), dp(12), dp(8));
        ImageView image = new ImageView(this);
        image.setImageResource(icon);
        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(dp(22), dp(22));
        imageParams.setMarginEnd(dp(16));
        row.addView(image, imageParams);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = newText(15, R.attr.cdText);
        titleView.setText(title);
        texts.addView(titleView);
        TextView textView = newText(12, R.attr.cdTextSecondary);
        textView.setText(text);
        textView.setTag("text");
        texts.addView(textView);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (end != null) {
            LinearLayout.LayoutParams endParams = end instanceof ImageButton
                ? new LinearLayout.LayoutParams(dp(40), dp(40)) : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            endParams.setMarginStart(dp(8));
            row.addView(end, endParams);
        }
        return row;
    }

    private android.widget.Switch panelSwitch(boolean checked) {
        android.widget.Switch swtch = new android.widget.Switch(this);
        swtch.setChecked(checked);
        swtch.setClickable(false); // the whole row toggles it
        swtch.setFocusable(false);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            int orange = ClaudedroidTheme.accent(this);
            int[][] states = {{android.R.attr.state_checked}, {}};
            swtch.setThumbTintList(new android.content.res.ColorStateList(states, new int[]{orange, ClaudedroidTheme.color(this, R.attr.cdTextSecondary)}));
            swtch.setTrackTintList(new android.content.res.ColorStateList(states, new int[]{orange, ClaudedroidTheme.color(this, R.attr.cdTrack)}));
        }
        return swtch;
    }

    /** The branch of the folder's Git repository ("main"), or null when it is not one. */
    @Nullable
    private static String gitBranch(File directory) {
        File head = new File(directory, ".git/HEAD");
        if (!head.isFile()) return null;
        String text = ClaudedroidTheme.readFile(head);
        if (text == null) return null;
        text = text.trim();
        if (text.startsWith("ref: refs/heads/")) return text.substring("ref: refs/heads/".length());
        return text.length() >= 7 ? text.substring(0, 7) : null; // a commit, not a branch
    }

    /** What phone control means, before turning it on. */
    private void confirmPhoneControl() {
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_phone_confirm_title)
            .setMessage(R.string.claudedroid_phone_confirm)
            .setPositiveButton(R.string.claudedroid_phone_turn_on, (d, w) -> {
                ClaudedroidPhone.setEnabled(this, true);
                updatePanelButton();
                fillPanel();
                if (!ClaudedroidPhone.isServiceOn(this)) explainAccessibility();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    /** Android only lets the user turn on an accessibility service, in its settings. */
    private void explainAccessibility() {
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_phone_service_title)
            .setMessage(R.string.claudedroid_phone_service_steps)
            .setPositiveButton(R.string.claudedroid_phone_open_accessibility, (d, w) -> ClaudedroidPhone.openAccessibilitySettings(this))
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    /** The menu's rows: actions on top, the chats, then terminal and settings with the account. */
    private void fillDrawer() {
        mDrawerTop.removeAllViews();
        mDrawerTop.addView(drawerRow(R.drawable.claudedroid_ic_new_chat, getString(R.string.claudedroid_chat_new), null, () -> {
            closeDrawer();
            confirmNewChat();
        }));
        mDrawerTop.addView(drawerRow(R.drawable.claudedroid_ic_folder, getString(R.string.claudedroid_drawer_projects), null, () -> {
            closeDrawer();
            chooseProject();
        }));
        mDrawerTop.addView(drawerRow(R.drawable.claudedroid_ic_file, getString(R.string.claudedroid_files_title), null, () -> {
            closeDrawer();
            ClaudedroidFiles.show(this, mChat.getProject().getDirectory());
        }));
        mDrawerTop.addView(drawerRow(R.drawable.claudedroid_ic_globe, getString(R.string.claudedroid_preview_title), null, () -> {
            closeDrawer();
            ClaudedroidWebActivity.choose(this, mChat.getProject().getDirectory());
        }));
        if (!mChat.getItems().isEmpty())
            mDrawerTop.addView(drawerRow(R.drawable.claudedroid_ic_share, getString(R.string.claudedroid_history_export), null, () -> {
                closeDrawer();
                shareChat(mChat.exportCurrent(), mChat.getTitle());
            }));

        mDrawerBottom.removeAllViews();
        mDrawerBottom.addView(drawerRow(R.drawable.claudedroid_ic_terminal, getString(R.string.claudedroid_chat_terminal), null, () -> {
            closeDrawer();
            openTerminal();
        }));
        org.json.JSONObject account = ClaudedroidSettingsActivity.cachedAccount(this);
        String email = account != null && account.optBoolean("loggedIn") ? account.optString("email") : "";
        View settings = drawerRow(R.drawable.claudedroid_ic_settings, getString(R.string.claudedroid_settings_title),
            email.isEmpty() ? null : email, () -> {
                closeDrawer();
                openSettings();
            });
        if (!email.isEmpty()) {
            // The account's initial in an orange circle instead of the gear.
            TextView avatar = new TextView(this);
            avatar.setText(email.substring(0, 1).toUpperCase());
            avatar.setTextColor(Color.WHITE);
            avatar.setTypeface(Typeface.DEFAULT_BOLD);
            avatar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackgroundResource(R.drawable.claudedroid_icon_circle);
            avatar.getBackground().mutate().setTint(ClaudedroidTheme.accent(this));
            LinearLayout row = (LinearLayout) settings;
            View icon = row.getChildAt(0);
            row.removeViewAt(0);
            row.addView(avatar, 0, icon.getLayoutParams());
        }
        mDrawerBottom.addView(settings);
        fillChats();
    }

    /** Projects whose whole list of chats the menu shows (the others show the newest few). */
    private final java.util.Set<String> mExpandedProjects = new java.util.HashSet<>();
    private static final int DRAWER_CHATS = 5;
    private final Runnable mFillChats = this::fillChats;

    /** A project in the side menu, with its chats and when a message was last sent in one. */
    private static final class ChatGroup {
        final ClaudedroidProjects.Project project;
        final List<View> rows;
        final long date;

        ChatGroup(ClaudedroidProjects.Project project, List<View> rows, long date) {
            this.project = project;
            this.rows = rows;
            this.date = date;
        }
    }

    /**
     * The chats of every project, grouped, filtered by the search box. Chats and groups go by the
     * last message sent: opening a chat does not move it.
     */
    private void fillChats() {
        mDrawerChats.removeAllViews();
        String query = mDrawerSearch.getText().toString().trim().toLowerCase();
        ClaudedroidProjects.Project currentProject = mChat.getProject();
        List<ClaudedroidProjects.Project> projects = ClaudedroidProjects.list(this);
        List<ChatGroup> groups = new ArrayList<>();
        for (ClaudedroidProjects.Project project : projects) {
            boolean current = project.id.equals(currentProject.id);
            List<View> rows = new ArrayList<>();
            View openRow = null;
            long openDate = 0, newest = 0;
            if (current) {
                String written = query.isEmpty() ? "" : mChat.openChatOriginal();
                if (!mChat.getItems().isEmpty() && (query.isEmpty() || written.toLowerCase().contains(query))) {
                    String title = mChat.getTitle();
                    View row = drawerRow(0, title.isEmpty() ? getString(R.string.claudedroid_history_untitled) : title,
                        excerpt(written, query), () -> {
                            closeDrawer();
                            showMatch(query);
                        });
                    row.setSelected(true);
                    openRow = row;
                    openDate = mChat.getDate();
                }
            } else {
                ClaudedroidChat.Saved open = ClaudedroidChat.openChatOf(project.id);
                if (open != null && (query.isEmpty() || open.text.contains(query))) {
                    openRow = drawerRow(0, open.title.isEmpty() ? getString(R.string.claudedroid_history_untitled) : open.title,
                        excerpt(open.original, query), () -> openChatIn(project, "open", query));
                    openDate = open.date;
                }
            }
            for (ClaudedroidChat.Saved saved : ClaudedroidChat.getHistory(project.id)) {
                if (!query.isEmpty() && !saved.text.contains(query)) continue;
                newest = Math.max(newest, saved.date);
                if (openRow != null && saved.date <= openDate) {
                    rows.add(openRow);
                    openRow = null;
                }
                View row = drawerRow(0, saved.title.isEmpty() ? getString(R.string.claudedroid_history_untitled) : saved.title,
                    excerpt(saved.original, query), () -> openChatIn(project, saved.file.getName(), query));
                row.setOnLongClickListener(v -> {
                    savedChatOptions(saved);
                    return true;
                });
                rows.add(row);
            }
            if (openRow != null) rows.add(openRow);
            if (rows.isEmpty() && !(current && query.isEmpty())) continue;
            // The open project without chats goes first: it is new.
            groups.add(new ChatGroup(project, rows, rows.isEmpty() ? Long.MAX_VALUE : Math.max(newest, openDate)));
        }
        java.util.Collections.sort(groups, (a, b) -> Long.compare(b.date, a.date));

        for (ChatGroup group : groups) {
            ClaudedroidProjects.Project project = group.project;
            List<View> rows = group.rows;

            TextView header = newText(12, R.attr.cdTextSecondary);
            header.setText(project.isGeneral() ? getString(R.string.claudedroid_project_general) : project.name);
            header.setTypeface(Typeface.DEFAULT_BOLD);
            header.setAllCaps(true);
            header.setPadding(dp(20), dp(mDrawerChats.getChildCount() == 0 ? 6 : 16), dp(20), dp(4));
            mDrawerChats.addView(header);
            if (rows.isEmpty()) {
                TextView empty = newText(14, R.attr.cdTextSecondary);
                empty.setText(R.string.claudedroid_history_empty);
                empty.setPadding(dp(20), dp(4), dp(20), dp(8));
                mDrawerChats.addView(empty);
                continue;
            }
            boolean all = !query.isEmpty() || mExpandedProjects.contains(project.id) || rows.size() <= DRAWER_CHATS + 1;
            for (int i = 0; i < rows.size(); i++)
                if (all || i < DRAWER_CHATS || rows.get(i).isSelected()) mDrawerChats.addView(rows.get(i)); // the open chat is always there
            if (query.isEmpty() && rows.size() > DRAWER_CHATS + 1) {
                boolean expanded = mExpandedProjects.contains(project.id);
                View more = drawerRow(0, expanded ? getString(R.string.claudedroid_drawer_less)
                    : getString(R.string.claudedroid_drawer_more, rows.size() - DRAWER_CHATS), null, () -> {
                    if (!mExpandedProjects.remove(project.id)) mExpandedProjects.add(project.id);
                    fillChats();
                });
                ((TextView) more.findViewWithTag("title")).setTextColor(ClaudedroidTheme.accent(this));
                mDrawerChats.addView(more);
            }
        }
        if (mDrawerChats.getChildCount() == 0) {
            TextView empty = newText(14, R.attr.cdTextSecondary);
            empty.setText(query.isEmpty() ? R.string.claudedroid_history_empty : R.string.claudedroid_drawer_no_results);
            empty.setPadding(dp(20), dp(8), dp(20), dp(8));
            mDrawerChats.addView(empty);
        }
    }

    /**
     * Opens a chat of any project (its open one, or an earlier one by file name). From a search,
     * it goes to the first message with the searched words.
     */
    private void openChatIn(ClaudedroidProjects.Project project, String key, String query) {
        closeDrawer();
        if ("open".equals(key) && project.id.equals(mChat.getProject().id)) showMatch(query); // already here
        else confirmTasksEnd(() -> openChatNow(project, key, query));
    }

    private void openChatNow(ClaudedroidProjects.Project project, String key, String query) {
        String error = mChat.openChat(project.id, key);
        if ("busy".equals(error)) Toast.makeText(this, R.string.claudedroid_history_busy, Toast.LENGTH_LONG).show();
        else if (error != null) Toast.makeText(this, R.string.claudedroid_history_unreadable, Toast.LENGTH_LONG).show();
        else showMatch(query);
    }

    /**
     * Search results: the words around the first match, the match in bold orange, or null
     * without a search.
     */
    @Nullable
    private CharSequence excerpt(String written, String query) {
        if (query.isEmpty()) return null;
        String text = written.replaceAll("\\s+", " ");
        int at = indexOfIgnoreCase(text, query);
        if (at < 0) return null; // only in the title
        int start = Math.max(0, at - 24);
        int space = text.indexOf(' ', start);
        if (start > 0 && space >= 0 && space < at) start = space + 1; // from a whole word
        int end = Math.min(text.length(), at + query.length() + 80);
        android.text.SpannableStringBuilder excerpt = new android.text.SpannableStringBuilder();
        if (start > 0) excerpt.append("…");
        int matchStart = excerpt.length() + at - start;
        excerpt.append(text, start, end);
        int matchEnd = matchStart + query.length();
        excerpt.setSpan(new android.text.style.ForegroundColorSpan(ClaudedroidTheme.accent(this)),
            matchStart, matchEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        excerpt.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), matchStart, matchEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return excerpt;
    }

    /**
     * Where query is in text, ignoring case, as an index of text itself. (Searching a lowercased
     * copy can give another index: lowercasing changes the length of a few letters.)
     */
    static int indexOfIgnoreCase(String text, String query) {
        for (int i = 0; i + query.length() <= text.length(); i++)
            if (text.regionMatches(true, i, query, 0, query.length())) return i;
        return -1;
    }

    /** Scrolls to the first message with the searched words and makes it glow for a moment. */
    private void showMatch(String query) {
        if (query.isEmpty()) return;
        View found = null;
        for (ClaudedroidChat.Item item : mChat.getItems())
            if ((item.type == ClaudedroidChat.Type.USER || item.type == ClaudedroidChat.Type.ASSISTANT)
                && item.text.toString().replaceAll("\\s+", " ").toLowerCase().contains(query)) {
                found = mViews.get(item);
                break;
            }
        if (found == null) return;
        View view = found;
        // After the list is laid out (it was just rebuilt).
        mScroll.postDelayed(() -> {
            int top = 0; // inside the scrolled content
            for (View v = view; v != null && v != mScroll; v = v.getParent() instanceof View ? (View) v.getParent() : null)
                top += v.getTop();
            mScroll.smoothScrollTo(0, Math.max(0, top - dp(72)));
            android.graphics.drawable.GradientDrawable glow = new android.graphics.drawable.GradientDrawable();
            glow.setColor(ClaudedroidTheme.accent(this));
            glow.setCornerRadius(dp(16));
            glow.setBounds(0, 0, view.getWidth(), view.getHeight());
            glow.setAlpha(0);
            view.getOverlay().add(glow);
            android.animation.ValueAnimator fade = android.animation.ValueAnimator.ofInt(0, 70, 70, 0);
            fade.setDuration(1600);
            fade.addUpdateListener(animation -> glow.setAlpha((int) animation.getAnimatedValue()));
            fade.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    view.getOverlay().remove(glow);
                }
            });
            fade.setStartDelay(250);
            fade.start();
        }, 150);
    }

    private void savedChatOptions(ClaudedroidChat.Saved saved) {
        new ClaudedroidSheet(this, saved.title)
            .option(getString(R.string.claudedroid_history_rename), null, false, () -> renameSaved(saved))
            .icon(R.drawable.claudedroid_ic_edit)
            .option(getString(R.string.claudedroid_export), getString(R.string.claudedroid_export_text), false,
                () -> shareChat(mChat.export(saved), saved.title))
            .icon(R.drawable.claudedroid_ic_share)
            .option(getString(R.string.claudedroid_history_delete), null, false, () -> new AlertDialog.Builder(this)
                .setMessage(R.string.claudedroid_history_delete_confirm)
                .setPositiveButton(R.string.claudedroid_history_delete, (d, w) -> {
                    mChat.deleteSaved(saved);
                    fillChats();
                })
                .setNegativeButton(R.string.claudedroid_chat_cancel, null)
                .show())
            .icon(R.drawable.claudedroid_ic_delete)
            .show();
    }

    /** A menu row: an icon (0: none, for chats), a title and an optional second line. */
    private View drawerRow(int icon, String title, @Nullable CharSequence text, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));
        row.setBackgroundResource(R.drawable.claudedroid_drawer_row); // before the padding: its inset would replace it
        row.setPadding(dp(20), dp(6), dp(20), dp(6));
        row.setOnClickListener(v -> action.run());
        if (icon != 0) {
            ImageView image = new ImageView(this);
            image.setImageDrawable(ClaudedroidTheme.icon(this, icon, ClaudedroidTheme.color(this, R.attr.cdText)));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(22), dp(22));
            params.setMarginEnd(dp(16));
            row.addView(image, params);
        }
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = newText(15, R.attr.cdText);
        titleView.setTag("title");
        titleView.setText(title);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(titleView);
        if (text != null) {
            TextView textView = newText(12, R.attr.cdTextSecondary);
            textView.setText(text);
            textView.setSingleLine(true);
            // A search excerpt starts near the match; paths keep both ends.
            textView.setEllipsize(text instanceof android.text.Spanned ? android.text.TextUtils.TruncateAt.END
                : android.text.TextUtils.TruncateAt.MIDDLE);
            texts.addView(textView);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    private void renameSaved(ClaudedroidChat.Saved saved) {
        android.widget.EditText name = new android.widget.EditText(this);
        name.setText(saved.title);
        name.setSelectAllOnFocus(true);
        name.setSingleLine(true);
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.setPadding(dp(20), dp(8), dp(20), 0);
        frame.addView(name);
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_history_rename)
            .setView(frame)
            .setPositiveButton(R.string.claudedroid_history_rename_button, (d, w) -> {
                if (name.getText().toString().trim().isEmpty()) return;
                mChat.renameSaved(saved, name.getText().toString());
                fillChats();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    // ---------------------------------------------------------------- copy and share

    /** Long press on a message: copy, share or select part of it. */
    private void showMessageMenu(ClaudedroidChat.Item item) {
        String text = item.text.toString();
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, null);
        if (item.type == ClaudedroidChat.Type.USER)
            // Your message back in the box, with its pictures and files, to change it and send it again.
            sheet.option(getString(R.string.claudedroid_message_edit), getString(R.string.claudedroid_message_edit_text), false, () -> {
                insertText(text);
                mPendingImages.clear();
                mPendingImages.addAll(item.images);
                mPendingFiles.clear();
                mPendingFiles.addAll(item.files);
                showAttachments();
            }).icon(R.drawable.claudedroid_ic_edit);
        if (item.type == ClaudedroidChat.Type.USER && item.uuid != null)
            sheet.option(getString(R.string.claudedroid_rewind_title), getString(R.string.claudedroid_rewind_text), false, () -> confirmRewind(item))
                .icon(R.drawable.claudedroid_ic_undo);
        if (item.type == ClaudedroidChat.Type.USER && !text.trim().isEmpty())
            sheet.option(getString(R.string.claudedroid_snippets_save_message), getString(R.string.claudedroid_snippets_save_message_text), false, () -> {
                mChat.addPhrase(text);
                Toast.makeText(this, R.string.claudedroid_snippets_saved, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_bookmark);
        if (item.type == ClaudedroidChat.Type.ASSISTANT) {
            boolean speaking = ClaudedroidSpeech.isSpeaking();
            sheet.option(getString(speaking ? R.string.claudedroid_message_stop_reading : R.string.claudedroid_message_read), null, false, () -> {
                if (speaking) ClaudedroidSpeech.stop();
                else ClaudedroidSpeech.speak(this, text);
            }).icon(R.drawable.claudedroid_ic_speak);
        }
        sheet
            .option(getString(R.string.claudedroid_message_copy), null, false, () -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Claudedroid", text));
                Toast.makeText(this, R.string.claudedroid_message_copied, Toast.LENGTH_SHORT).show();
            })
            .icon(R.drawable.claudedroid_ic_copy)
            .option(getString(R.string.claudedroid_message_share), null, false, () ->
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text), getString(R.string.claudedroid_message_share))))
            .icon(R.drawable.claudedroid_ic_share)
            .option(getString(R.string.claudedroid_message_select), null, false, () -> {
                TextView view = newText(15, R.attr.cdText);
                view.setText(text);
                view.setTextIsSelectable(true);
                view.setPadding(dp(24), dp(16), dp(24), dp(8));
                ScrollView scroll = new ScrollView(this);
                scroll.addView(view);
                new AlertDialog.Builder(this).setView(scroll).setPositiveButton(R.string.claudedroid_close, null).show();
            })
            .icon(R.drawable.claudedroid_ic_text)
            .show();
    }

    private void confirmNewChat() {
        if (mChat.getItems().isEmpty()) return;
        new AlertDialog.Builder(this)
            .setMessage(getString(R.string.claudedroid_chat_new_confirm)
                + (mChat.hasTasks() ? "\n\n" + getString(R.string.claudedroid_tasks_end) : ""))
            .setPositiveButton(R.string.claudedroid_chat_new, (dialog, which) -> mChat.clear())
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    /** Leaving the chat ends the commands Claude left running in it: asks first when there are any. */
    private void confirmTasksEnd(Runnable leave) {
        if (!mChat.hasTasks() || mChat.isBusy()) { // busy: it cannot be left anyway
            leave.run();
            return;
        }
        new AlertDialog.Builder(this)
            .setMessage(R.string.claudedroid_tasks_end)
            .setPositiveButton(R.string.claudedroid_tasks_end_continue, (dialog, which) -> leave.run())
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
            if (project.id.equals(mChat.getProject().id)) return;
            confirmTasksEnd(() -> {
                if (!mChat.switchProject(project))
                    Toast.makeText(this, R.string.claudedroid_project_busy, Toast.LENGTH_LONG).show();
            });
        });
    }

    /** Shortcut "New chat" (long press on the app icon) and Share → Claudedroid. */
    private void handleIntent(@Nullable Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra(EXTRA_NEW_CHAT, false)) {
            intent.removeExtra(EXTRA_NEW_CHAT);
            if (!mChat.isBusy()) confirmTasksEnd(mChat::clear);
        }
        String shared = intent.getStringExtra(EXTRA_SHARED_TEXT);
        if (shared != null) {
            intent.removeExtra(EXTRA_SHARED_TEXT);
            String current = mInput.getText().toString();
            String text = current.isEmpty() ? shared : current + "\n" + shared;
            mInput.setText(text);
            mInput.setSelection(text.length());
            mInput.requestFocus();
        }
        if (intent.getData() != null) {
            Uri uri = intent.getData();
            intent.setData(null);
            String type = intent.getType() != null ? intent.getType() : getContentResolver().getType(uri);
            if (type != null && type.startsWith("image/")) importImage(uri);
            else importFile(uri);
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
        mMode.setText(getString(name));
        chevron(mMode, 0);
    }

    private void updateBusy() {
        boolean busy = mChat.isBusy();
        updateTyping();
        // Settings > Chat: the screen stays on while Claude works.
        if (busy && ClaudedroidOptions.isKeepScreenOn(this)) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateSend();
    }

    // ---------------------------------------------------------------- ClaudedroidChat.Listener

    @Override
    public void onItemAdded(ClaudedroidChat.Item item) {
        boolean atBottom = isAtBottom();
        // The answer starts where the "typing" bubble was, and grows from its size.
        boolean fromTyping = item.type == ClaudedroidChat.Type.ASSISTANT && mTyping != null && mTyping.getParent() == mList;
        int typingWidth = fromTyping ? mTyping.getWidth() : 0;
        int typingHeight = fromTyping ? mTyping.getHeight() : 0;
        if (fromTyping) mList.removeView(mTyping);
        addView(item);
        if (fromTyping && typingWidth > 0) expand(mViews.get(item), typingWidth, typingHeight);
        updateTyping();
        mEmptyBox.setVisibility(View.GONE);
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
        } else if (item.type == ClaudedroidChat.Type.THINKING) {
            View view = mViews.get(item);
            TextView body = view == null ? null : view.findViewWithTag("body");
            if (body != null && mOpenThinking.contains(item)) body.setText(item.text);
        } else if (item.type == ClaudedroidChat.Type.PERMISSION || item.type == ClaudedroidChat.Type.TOOL) {
            View old = mViews.get(item);
            if (old == null) return;
            int index = mList.indexOfChild(old);
            mList.removeView(old);
            View view = createView(item);
            mViews.put(item, view);
            mList.addView(view, index);
            updateMode(); // an approved plan leaves plan mode
        }
    }

    @Override
    public void onBusyChanged(boolean busy) {
        updateBusy();
        if (!busy) {
            showCut();
            updateUsage(); // the turn's tokens and cost arrived with its end
            if (ClaudedroidOptions.isVibrate(this)) vibrate();
            if (ClaudedroidOptions.isSpeak(this)) speakLastAnswer();
            // Claude may have just changed the style file: show it now (not while reading aloud,
            // the new screen would cut the voice; then it shows on the next visit).
            else if (hasWindowFocus()) mInput.postDelayed(() -> {
                if (!isFinishing() && hasWindowFocus()) ClaudedroidTheme.recreateIfStyleChanged(this);
            }, 400);
        }
        // Tools without a result stop showing "working" when the answer ends.
        if (!busy)
            for (ClaudedroidChat.Item item : mChat.getItems())
                if (item.type == ClaudedroidChat.Type.TOOL && item.output == null) refreshView(item);
    }

    @Override
    public void onCleared() {
        rebuild();
    }

    @Override
    public void onStatusChanged() {
        updateStatus();
    }

    // ---------------------------------------------------------------- status above the message box

    /**
     * Claude's task list (folded to the step it is on; tap to see all), and chips for the context
     * window, the plan's limits and what runs in the background.
     */
    private void updateStatus() {
        if (mStatus == null) return;
        mStatus.removeAllViews();
        List<ClaudedroidChat.Todo> todos = mChat.getTodos();
        if (!todos.isEmpty()) mStatus.addView(createTodos(todos));

        LinearLayout chips = new LinearLayout(this);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        for (ClaudedroidChat.Queued queued : mChat.getQueue()) {
            String label = queued.label();
            TextView chip = statusChip(getString(R.string.claudedroid_queue_chip,
                label.length() > 28 ? label.substring(0, 28) + "…" : label), R.attr.cdText);
            chip.setCompoundDrawablesRelative(small(R.drawable.claudedroid_ic_send, 0), null, null, null);
            chip.setOnClickListener(v -> showQueued(queued));
            chips.addView(chip);
        }
        int percent = mChat.getContextPercent();
        if (percent >= 0) {
            TextView context = statusChip(getString(R.string.claudedroid_context_chip, percent),
                percent >= 80 ? R.attr.cdError : R.attr.cdTextSecondary);
            Ring ring = new Ring(this, percent, percent >= 80 ? ClaudedroidTheme.color(this, R.attr.cdError) : ClaudedroidTheme.accent(this));
            ring.setBounds(0, 0, dp(14), dp(14));
            context.setCompoundDrawablesRelative(ring, null, null, null);
            context.setOnClickListener(v -> showUsage());
            chips.addView(context);
        }
        String limit = limitText(mChat.getRateLimit());
        if (limit != null) {
            TextView chip = statusChip(limit, R.attr.cdError);
            chip.setOnClickListener(v -> showUsage());
            chips.addView(chip);
        }
        List<ClaudedroidChat.Task> tasks = mChat.getTasks();
        if (!tasks.isEmpty()) {
            TextView chip = statusChip(getResources().getQuantityString(R.plurals.claudedroid_tasks_chip, tasks.size(), tasks.size()), R.attr.cdText);
            chip.setCompoundDrawablesRelative(small(R.drawable.claudedroid_ic_timer, 0), null, null, null);
            chip.setOnClickListener(v -> showTasks());
            chips.addView(chip);
        }
        if (chips.getChildCount() > 0) {
            android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(this);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.addView(chips);
            LinearLayout.LayoutParams params = matchWidth();
            params.topMargin = dp(4);
            mStatus.addView(scroll, params);
        }
        mStatus.setVisibility(mStatus.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private TextView statusChip(String text, int color) {
        TextView chip = newText(12, color);
        chip.setText(text);
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setCompoundDrawablePadding(dp(6));
        chip.setBackgroundResource(R.drawable.claudedroid_chip);
        chip.setPadding(dp(10), dp(5), dp(12), dp(5));
        LinearLayout.LayoutParams params = wrap();
        params.setMarginEnd(dp(6));
        chip.setLayoutParams(params);
        return chip;
    }

    /** "5-hour limit: 85% · resets 14:30" when the plan is near or at a limit, else null. */
    @Nullable
    private String limitText(@Nullable JSONObject info) {
        if (info == null) return null;
        String status = info.optString("status");
        double used = info.optDouble("utilization", -1);
        if (used >= 0 && used <= 1) used *= 100; // a fraction in some versions
        if ("allowed".equals(status) && used < 80) return null;
        String window = "seven_day".equals(info.optString("rateLimitType")) || info.optString("rateLimitType").startsWith("seven_day")
            ? getString(R.string.claudedroid_limit_week) : getString(R.string.claudedroid_limit_5h);
        String text = "rejected".equals(status) ? getString(R.string.claudedroid_limit_reached, window)
            : getString(R.string.claudedroid_limit_near, window, (int) Math.round(Math.max(used, 0)));
        long resets = info.optLong("resetsAt");
        if (resets > 0) text += " · " + getString(R.string.claudedroid_limit_resets, resetTime(resets * 1000));
        return text;
    }

    /** A reset time: the hour today, or the day and hour. */
    private String resetTime(long millis) {
        boolean today = android.text.format.DateUtils.isToday(millis);
        return today ? DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(millis))
            : DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(millis));
    }

    private View createTodos(List<ClaudedroidChat.Todo> todos) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.claudedroid_card);
        card.setPadding(dp(12), dp(8), dp(8), dp(8));
        int done = 0;
        ClaudedroidChat.Todo current = null;
        for (ClaudedroidChat.Todo todo : todos) {
            if (todo.done()) done++;
            else if (current == null || todo.running() && !current.running()) current = todo;
        }
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = newText(13, R.attr.cdText);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText(getString(R.string.claudedroid_todos_title, done, todos.size()));
        header.addView(title);
        TextView now = newText(13, R.attr.cdTextSecondary);
        now.setSingleLine(true);
        now.setEllipsize(TextUtils.TruncateAt.END);
        now.setPadding(dp(8), 0, dp(4), 0);
        if (current != null && !mTodosOpen)
            now.setText(current.running() && current.active != null && !current.active.isEmpty() ? current.active : current.text);
        header.addView(now, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean finished = done == todos.size() && !mChat.isBusy();
        ImageView end = new ImageView(this);
        end.setImageDrawable(ClaudedroidTheme.icon(this, finished ? R.drawable.claudedroid_ic_close
            : mTodosOpen ? R.drawable.claudedroid_ic_chevron_up : R.drawable.claudedroid_ic_chevron_down,
            ClaudedroidTheme.color(this, R.attr.cdTextSecondary)));
        end.setPadding(dp(4), dp(4), dp(4), dp(4));
        if (finished) {
            end.setContentDescription(getString(R.string.claudedroid_close));
            end.setOnClickListener(v -> mChat.clearTodos());
        }
        header.addView(end, new LinearLayout.LayoutParams(dp(26), dp(26)));
        header.setOnClickListener(v -> {
            mTodosOpen = !mTodosOpen;
            updateStatus();
        });
        card.addView(header, matchWidth());
        if (mTodosOpen) {
            for (ClaudedroidChat.Todo todo : todos) {
                TextView line = newText(13, todo.done() ? R.attr.cdTextSecondary : R.attr.cdText);
                line.setText(todo.running() && todo.active != null && !todo.active.isEmpty() ? todo.active : todo.text);
                if (todo.done()) line.setPaintFlags(line.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
                if (todo.running()) line.setTypeface(Typeface.DEFAULT_BOLD);
                line.setCompoundDrawablePadding(dp(8));
                line.setCompoundDrawablesRelative(small(todo.done() ? R.drawable.claudedroid_ic_checkbox_on
                    : R.drawable.claudedroid_ic_checkbox_off, todo.running() ? 0 : R.attr.cdTextSecondary), null, null, null);
                line.setPadding(0, dp(5), 0, 0);
                card.addView(line, matchWidth());
            }
        }
        LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = dp(4);
        card.setLayoutParams(params);
        return card;
    }

    /** The context window and the plan's limits, with "Compact". */
    private void showUsage() {
        if (needsInstall()) return;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(16), dp(24), dp(4));
        TextView context = newText(15, R.attr.cdText);
        TextView plan = newText(15, R.attr.cdText);
        context.setText(R.string.claudedroid_usage_loading);
        plan.setLineSpacing(0, 1.2f);
        context.setLineSpacing(0, 1.2f);
        content.addView(context, matchWidth());
        LinearLayout.LayoutParams planParams = matchWidth();
        planParams.topMargin = dp(14);
        content.addView(plan, planParams);
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_usage_title)
            .setView(content)
            .setPositiveButton(R.string.claudedroid_close, null)
            .setNeutralButton(R.string.claudedroid_usage_compact, (d, w) -> {
                if (mChat.isBusy()) Toast.makeText(this, R.string.claudedroid_chat_busy, Toast.LENGTH_SHORT).show();
                else mChat.send("/compact", new ArrayList<>(), new ArrayList<>());
            })
            .show();
        mChat.requestUsage((response, error) -> {
            if (!dialog.isShowing()) return;
            if (response == null) {
                context.setText(R.string.claudedroid_usage_unknown);
                return;
            }
            context.setText(getString(R.string.claudedroid_usage_context, (int) Math.round(response.optDouble("percentage")),
                ClaudedroidChat.formatTokens(response.optLong("totalTokens")), ClaudedroidChat.formatTokens(response.optLong("maxTokens"))));
        }, (response, error) -> {
            if (!dialog.isShowing()) return;
            JSONObject limits = response == null ? null : response.optJSONObject("rate_limits");
            if (limits == null) {
                plan.setText(response != null ? getString(R.string.claudedroid_usage_no_plan) : "");
                return;
            }
            StringBuilder text = new StringBuilder();
            appendLimit(text, limits.optJSONObject("five_hour"), getString(R.string.claudedroid_limit_5h));
            appendLimit(text, limits.optJSONObject("seven_day"), getString(R.string.claudedroid_limit_week));
            plan.setText(text.length() > 0 ? text.toString().trim() : getString(R.string.claudedroid_usage_no_plan));
        });
    }

    private void appendLimit(StringBuilder text, @Nullable JSONObject window, String name) {
        if (window == null || window.isNull("utilization")) return;
        text.append(getString(R.string.claudedroid_usage_limit, name, (int) Math.round(window.optDouble("utilization"))));
        String resets = window.optString("resets_at");
        if (!resets.isEmpty() && !"null".equals(resets)) {
            try {
                java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.ROOT);
                iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                Date date = iso.parse(resets.length() > 19 ? resets.substring(0, 19) : resets);
                if (date != null) text.append(" · ").append(getString(R.string.claudedroid_limit_resets, resetTime(date.getTime())));
            } catch (Exception ignored) {}
        }
        text.append('\n');
    }

    /** Background commands and agents: see a command's output, or stop it. */
    private void showTasks() {
        List<ClaudedroidChat.Task> tasks = mChat.getTasks();
        if (tasks.isEmpty()) return;
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_tasks_title));
        for (ClaudedroidChat.Task task : tasks) {
            String name = task.description.isEmpty() ? task.type : task.description;
            sheet.option(name, getString(task.isShell() ? R.string.claudedroid_tasks_shell : R.string.claudedroid_tasks_agent), false,
                () -> taskActions(task)).icon(task.isShell() ? R.drawable.claudedroid_ic_code : R.drawable.claudedroid_ic_timer);
        }
        sheet.show();
    }

    private void taskActions(ClaudedroidChat.Task task) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, task.description);
        if (task.isShell())
            sheet.option(getString(R.string.claudedroid_tasks_output), null, false,
                () -> ClaudedroidTaskOutput.show(this, task.id, task.description)).icon(R.drawable.claudedroid_ic_text);
        sheet.option(getString(R.string.claudedroid_tasks_stop), null, false, () -> mChat.stopTask(task.id))
            .icon(R.drawable.claudedroid_ic_stop, R.attr.cdError);
        sheet.show();
    }

    /** "Undo changes from here": what would change, then the files go back to before this message. */
    private void confirmRewind(ClaudedroidChat.Item item) {
        if (needsInstall()) return;
        boolean started = mChat.rewind(item, true, (response, error) -> {
            if (isFinishing()) return;
            if (response == null || !response.optBoolean("canRewind")) {
                String reason = response != null ? response.optString("error") : error;
                new AlertDialog.Builder(this).setTitle(R.string.claudedroid_rewind_title)
                    .setMessage(getString(R.string.claudedroid_rewind_cannot) + (reason == null || reason.isEmpty() || "closed".equals(reason) ? "" : "\n\n" + reason))
                    .setPositiveButton(R.string.claudedroid_close, null).show();
                return;
            }
            JSONArray files = response.optJSONArray("filesChanged");
            int count = files == null ? 0 : files.length();
            if (count == 0) {
                Toast.makeText(this, R.string.claudedroid_rewind_nothing, Toast.LENGTH_SHORT).show();
                return;
            }
            StringBuilder list = new StringBuilder(getResources().getQuantityString(R.plurals.claudedroid_rewind_files, count, count,
                response.optInt("insertions"), response.optInt("deletions")));
            for (int i = 0; i < Math.min(count, 12); i++)
                list.append("\n• ").append(ClaudedroidChat.shortenPath(files.optString(i)));
            if (count > 12) list.append("\n…");
            new AlertDialog.Builder(this).setTitle(R.string.claudedroid_rewind_title)
                .setMessage(list)
                .setPositiveButton(R.string.claudedroid_rewind_do, (d, w) -> mChat.rewind(item, false, (done, failed) -> {
                    if (isFinishing()) return;
                    Toast.makeText(this, done != null ? R.string.claudedroid_rewind_done : R.string.claudedroid_rewind_failed, Toast.LENGTH_LONG).show();
                }))
                .setNegativeButton(R.string.claudedroid_chat_cancel, null).show();
        });
        if (!started) Toast.makeText(this, mChat.isBusy() ? R.string.claudedroid_chat_busy : R.string.claudedroid_rewind_cannot, Toast.LENGTH_SHORT).show();
    }

    /** A small ring that fills with the share of the context window in use. */
    private static final class Ring extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint mPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int mPercent;
        private final int mColor;

        Ring(Context context, int percent, int color) {
            mPercent = Math.max(0, Math.min(100, percent));
            mColor = color;
            mPaint.setStyle(android.graphics.Paint.Style.STROKE);
            mPaint.setStrokeWidth(2.5f * context.getResources().getDisplayMetrics().density);
            mPaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        }

        @Override
        public void draw(@NonNull android.graphics.Canvas canvas) {
            android.graphics.RectF box = new android.graphics.RectF(getBounds());
            float inset = mPaint.getStrokeWidth() / 2;
            box.inset(inset, inset);
            mPaint.setColor((mColor & 0x00FFFFFF) | 0x40000000);
            canvas.drawOval(box, mPaint);
            mPaint.setColor(mColor);
            canvas.drawArc(box, -90, 360f * mPercent / 100, false, mPaint);
        }

        @Override public void setAlpha(int alpha) { mPaint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable android.graphics.ColorFilter filter) { mPaint.setColorFilter(filter); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    // ---------------------------------------------------------------- views

    private void rebuild() {
        mList.removeAllViews();
        mViews.clear();
        for (ClaudedroidChat.Item item : mChat.getItems()) addView(item);
        mTyping = null;
        mEmptyBox.setVisibility(mChat.getItems().isEmpty() ? View.VISIBLE : View.GONE);
        fillIdeas();
        ClaudedroidProjects.Project project = mChat.getProject();
        // General's name is taken again here: the language may have changed since the chat was loaded.
        mProject.setText(project.isGeneral() ? getString(R.string.claudedroid_project_general) : project.name);
        chevron(mProject, R.attr.cdTextSecondary);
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
        updateStatus();
        scrollToBottom();
    }

    // ---------------------------------------------------------------- "typing" bubble

    /** Three dots in a bubble at the left while Claude works and has not started writing. */
    @Nullable private View mTyping;

    private void updateTyping() {
        List<ClaudedroidChat.Item> items = mChat.getItems();
        ClaudedroidChat.Type last = items.isEmpty() ? null : items.get(items.size() - 1).type;
        boolean show = mChat.isBusy() && last != ClaudedroidChat.Type.ASSISTANT && last != ClaudedroidChat.Type.PERMISSION;
        if (show) {
            if (mTyping == null) mTyping = createTyping();
            if (mTyping.getParent() == mList && mList.indexOfChild(mTyping) == mList.getChildCount() - 1) return;
            boolean atBottom = isAtBottom();
            if (mTyping.getParent() != null) mList.removeView(mTyping);
            mList.addView(mTyping);
            if (atBottom) scrollToBottom();
        } else if (mTyping != null && mTyping.getParent() != null) {
            mList.removeView(mTyping);
        }
    }

    private View createTyping() {
        LinearLayout bubble = new LinearLayout(this);
        bubble.setGravity(Gravity.CENTER_VERTICAL);
        bubble.setBackgroundResource(R.drawable.claudedroid_bubble_assistant);
        ClaudedroidStyle.bubble(bubble, false);
        bubble.setPadding(dp(16), dp(15), dp(16), dp(15));
        for (int i = 0; i < 3; i++) {
            View dot = new View(this);
            dot.setBackgroundResource(R.drawable.claudedroid_typing_dot);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(8), dp(8));
            if (i > 0) params.setMarginStart(dp(5));
            bubble.addView(dot, params);
            // Each dot rises and brightens a little after the one before it.
            android.animation.ObjectAnimator rise = android.animation.ObjectAnimator.ofPropertyValuesHolder(dot,
                android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, 0, -dp(4), 0),
                android.animation.PropertyValuesHolder.ofFloat(View.ALPHA, 0.4f, 1f, 0.4f));
            rise.setDuration(900);
            rise.setStartDelay(i * 150L);
            rise.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            rise.start();
        }
        LinearLayout.LayoutParams params = wrap();
        params.topMargin = dp(8);
        params.bottomMargin = dp(4);
        bubble.setLayoutParams(params);
        return bubble;
    }

    /** The answer's bubble grows from the "typing" bubble's size to its own. */
    private void expand(@Nullable View view, int fromWidth, int fromHeight) {
        if (view == null) return;
        view.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                view.getViewTreeObserver().removeOnPreDrawListener(this);
                int toWidth = view.getWidth();
                int toHeight = view.getHeight();
                boolean follow = isAtBottom(); // keep the end of the chat in sight while it grows
                ViewGroup.LayoutParams params = view.getLayoutParams();
                android.animation.ValueAnimator animator = android.animation.ValueAnimator.ofFloat(0, 1);
                animator.setDuration(280);
                animator.setInterpolator(new android.view.animation.DecelerateInterpolator());
                animator.addUpdateListener(animation -> {
                    float f = (float) animation.getAnimatedValue();
                    params.width = Math.round(fromWidth + (toWidth - fromWidth) * f);
                    params.height = Math.round(fromHeight + (toHeight - fromHeight) * f);
                    view.setLayoutParams(params);
                    if (follow) scrollToBottom();
                });
                animator.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(android.animation.Animator animation) {
                        // Back to its own size: it keeps growing while the answer streams in.
                        params.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                        params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        view.setLayoutParams(params);
                        if (follow) scrollToBottom();
                    }
                });
                params.width = fromWidth;
                params.height = fromHeight;
                view.setLayoutParams(params);
                animator.start();
                return false;
            }
        });
    }

    /** "12.3k tokens · $0.04" under the project name, as chosen in Settings > Appearance. */
    private void updateUsage() {
        String usage = ClaudedroidOptions.getUsage(this);
        long tokens = mChat.getChatTokens();
        double cost = mChat.getChatCost();
        String tokensText = getString(R.string.claudedroid_usage_tokens, ClaudedroidChat.formatTokens(tokens));
        String costText = ClaudedroidChat.formatCost(cost);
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

    private void addView(ClaudedroidChat.Item item) {
        View view = createView(item);
        mViews.put(item, view);
        mList.addView(view);
    }

    private View createView(ClaudedroidChat.Item item) {
        switch (item.type) {
            case USER: {
                LinearLayout message = new LinearLayout(this);
                message.setOrientation(LinearLayout.VERTICAL);
                message.setGravity(Gravity.END);
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = dp(16);
                params.bottomMargin = dp(4);
                message.setLayoutParams(params);
                for (String path : item.images) {
                    ImageView image = new ImageView(this);
                    image.setAdjustViewBounds(true);
                    image.setMaxWidth(dp(220));
                    image.setMaxHeight(dp(220));
                    image.setImageBitmap(ClaudedroidImages.thumbnail(path, dp(220)));
                    LinearLayout.LayoutParams imageParams = wrap();
                    imageParams.bottomMargin = dp(6);
                    image.setOnClickListener(v -> ClaudedroidFiles.openAny(this, new File(path)));
                    message.addView(image, imageParams);
                }
                for (String path : item.files) {
                    TextView file = newText(14, R.attr.cdText);
                    file.setText(new File(path).getName());
                    file.setCompoundDrawablePadding(dp(8));
                    file.setCompoundDrawablesRelative(small(R.drawable.claudedroid_ic_file, 0), null, null, null);
                    file.setSingleLine(true);
                    file.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                    file.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 4 / 5);
                    file.setBackgroundResource(R.drawable.claudedroid_chip);
                    file.setPadding(dp(12), dp(8), dp(12), dp(8));
                    file.setOnClickListener(v -> ClaudedroidFiles.openAny(this, new File(path)));
                    LinearLayout.LayoutParams fileParams = wrap();
                    fileParams.bottomMargin = dp(6);
                    message.addView(file, fileParams);
                }
                if (item.text.length() > 0) {
                    TextView text = newText(mTextSize, R.attr.cdText);
                    text.setText(item.text);
                    text.setBackgroundResource(R.drawable.claudedroid_bubble_user);
                    ClaudedroidStyle.bubble(text, true);
                    text.setPadding(dp(14), dp(10), dp(14), dp(10));
                    text.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 4 / 5);
                    text.setOnLongClickListener(v -> {
                        showMessageMenu(item);
                        return true;
                    });
                    message.addView(text, wrap());
                }
                return message;
            }
            case ASSISTANT: {
                // In a bubble at the left, the size of its text (the "typing" bubble grows into it).
                TextView text = newText(mTextSize, R.attr.cdText);
                text.setBackgroundResource(R.drawable.claudedroid_bubble_assistant);
                ClaudedroidStyle.bubble(text, false);
                text.setPadding(dp(14), dp(10), dp(14), dp(10));
                text.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 9 / 10);
                text.setLineSpacing(0, 1.15f);
                text.setMovementMethod(ClaudedroidFileLinks.TapMovement.get());
                text.setOnLongClickListener(v -> {
                    showMessageMenu(item);
                    return true;
                });
                text.setLinkTextColor(ClaudedroidTheme.accent(this));
                LinearLayout.LayoutParams params = wrap();
                params.topMargin = dp(8);
                params.bottomMargin = dp(4);
                text.setLayoutParams(params);
                bindAssistant(text, item);
                return text;
            }
            case TOOL:
                return createToolRow(item);
            case THINKING:
                return createThinking(item);
            case PERMISSION:
                return createPermissionCard(item);
            case USAGE: {
                // Tokens and cost of chats saved before v1.4: no longer shown.
                View hidden = new View(this);
                hidden.setVisibility(View.GONE);
                return hidden;
            }
            case ERROR:
            default: {
                TextView text = newText(mTextSize - 2, R.attr.cdError);
                text.setText(item.text);
                text.setOnLongClickListener(v -> {
                    showMessageMenu(item);
                    return true;
                });
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = dp(8);
                params.bottomMargin = dp(8);
                text.setLayoutParams(params);
                return text;
            }
        }
    }

    /**
     * A tool call: a rounded row with its state (◌ working, ✓ done, ✕ failed), the tool and
     * what it works on. Tap: what it changed (diff) or returned.
     */
    private View createToolRow(ClaudedroidChat.Item item) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.claudedroid_chip);
        row.setPadding(dp(12), dp(8), dp(14), dp(8));
        row.setOnClickListener(v -> ClaudedroidToolDetail.show(this, item));

        boolean running = item.output == null && mChat.isBusy();
        // State: a small spinner while it works, then ✓ or ✗.
        View state;
        if (running) {
            android.widget.ProgressBar spinner = new android.widget.ProgressBar(this);
            spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ClaudedroidTheme.accent(this)));
            state = spinner;
        } else {
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(ClaudedroidTheme.icon(this, item.toolError ? R.drawable.claudedroid_ic_close : R.drawable.claudedroid_ic_check,
                ClaudedroidTheme.color(this, item.toolError ? R.attr.cdError : R.attr.cdTextSecondary)));
            state = icon;
        }
        row.addView(state, new LinearLayout.LayoutParams(dp(16), dp(16)));

        TextView name = newText(13, R.attr.cdText);
        name.setText(item.tool);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setPadding(dp(8), 0, dp(8), 0);
        row.addView(name);

        TextView detail = newText(13, R.attr.cdTextSecondary);
        // A subagent at work: what it is doing now.
        detail.setText((running && item.progress != null && !item.progress.isEmpty() ? item.progress : item.text.toString()).replace('\n', ' '));
        detail.setTypeface(Typeface.MONOSPACE);
        detail.setSingleLine(true);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(detail, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        File file = ClaudedroidToolDetail.changedFile(item, mChat.getProject().getDirectory());
        if (file != null) {
            TextView open = newText(13, R.color.claudedroid_orange);
            open.setText(R.string.claudedroid_files_open);
            open.setTypeface(Typeface.DEFAULT_BOLD);
            open.setPadding(dp(14), dp(8), dp(14), dp(8));
            open.setOnClickListener(v -> ClaudedroidFiles.openAny(this, file));
            row.setPadding(dp(12), 0, 0, 0);
            row.addView(open);
        }

        LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = dp(3);
        params.bottomMargin = dp(3);
        row.setLayoutParams(params);
        return row;
    }

    /** Claude's reasoning: a folded "Thinking" line; a tap shows it. */
    private View createThinking(ClaudedroidChat.Item item) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        boolean open = mOpenThinking.contains(item);
        TextView header = newText(13, R.attr.cdTextSecondary);
        header.setText(R.string.claudedroid_thinking);
        header.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
        header.setCompoundDrawablePadding(dp(4));
        android.graphics.drawable.Drawable chevron = small(open ? R.drawable.claudedroid_ic_chevron_up : R.drawable.claudedroid_ic_chevron_down, R.attr.cdTextSecondary);
        chevron.setBounds(0, 0, dp(14), dp(14));
        header.setCompoundDrawablesRelative(null, null, chevron, null);
        header.setPadding(dp(4), dp(4), dp(4), dp(4));
        box.addView(header, wrap());
        if (open) {
            TextView body = newText(13, R.attr.cdTextSecondary);
            body.setTag("body");
            body.setText(item.text);
            body.setTextIsSelectable(true);
            body.setLineSpacing(0, 1.15f);
            body.setPadding(dp(10), dp(2), dp(4), dp(6));
            box.addView(body, matchWidth());
        }
        header.setOnClickListener(v -> {
            if (!mOpenThinking.remove(item)) mOpenThinking.add(item);
            refreshView(item);
        });
        LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = dp(6);
        box.setLayoutParams(params);
        return box;
    }

    /** Draws an item again (a tool that finished, an answered permission). */
    private void refreshView(ClaudedroidChat.Item item) {
        View old = mViews.get(item);
        if (old == null) return;
        int index = mList.indexOfChild(old);
        mList.removeView(old);
        View view = createView(item);
        mViews.put(item, view);
        mList.addView(view, index);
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
        title.setText(item.isQuestion() ? getString(R.string.claudedroid_chat_question)
            : item.isPlan() ? getString(R.string.claudedroid_chat_plan_title)
            : getString(R.string.claudedroid_chat_permission, item.tool));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title, matchWidth());

        if (item.isQuestion()) {
            addQuestions(card, item);
            return card;
        }

        if (item.text.length() > 0) {
            TextView detail = newText(13, R.attr.cdTextSecondary);
            detail.setText(item.text);
            detail.setTypeface(Typeface.MONOSPACE);
            detail.setTextIsSelectable(true);
            if (!item.isPower()) { // a root command is never approved half read
                detail.setMaxLines(8);
                detail.setEllipsize(TextUtils.TruncateAt.END);
            }
            LinearLayout.LayoutParams detailParams = matchWidth();
            detailParams.topMargin = dp(6);
            card.addView(detail, detailParams);
        }

        if (item.permission == ClaudedroidChat.PENDING) {
            LinearLayout buttons = new LinearLayout(this);
            buttons.setGravity(Gravity.END);
            Button deny = newButton(item.isPlan() ? R.string.claudedroid_chat_plan_keep : R.string.claudedroid_chat_deny, R.attr.cdTextSecondary);
            deny.setOnClickListener(v -> mChat.answerPermission(item, false));
            Button allow = newButton(item.isPlan() ? R.string.claudedroid_chat_plan_approve : R.string.claudedroid_chat_allow, R.color.claudedroid_orange);
            allow.setOnClickListener(v -> mChat.answerPermission(item, true));
            if (item.suggestions != null) {
                Button always = newButton(R.string.claudedroid_chat_allow_always, R.attr.cdText);
                always.setOnClickListener(v -> mChat.allowAlways(item));
                buttons.addView(always);
            }
            buttons.addView(deny);
            buttons.addView(allow);
            card.addView(buttons, matchWidth());
        } else {
            boolean allowed = item.permission == ClaudedroidChat.ALLOWED;
            TextView status = newText(13, allowed ? R.color.claudedroid_orange : R.attr.cdTextSecondary);
            status.setText(item.isPlan() ? (allowed ? R.string.claudedroid_chat_plan_approved : R.string.claudedroid_chat_plan_rejected)
                : allowed ? R.string.claudedroid_chat_allowed : R.string.claudedroid_chat_denied);
            status.setGravity(Gravity.END);
            status.setPadding(0, dp(6), 0, dp(4));
            card.addView(status, matchWidth());
        }
        return card;
    }

    /** AskUserQuestion: each question with its options as buttons; the chosen ones in orange. */
    private void addQuestions(LinearLayout card, ClaudedroidChat.Item item) {
        JSONArray questions = item.input == null ? null : item.input.optJSONArray("questions");
        if (questions == null) return;
        boolean pending = item.permission == ClaudedroidChat.PENDING;
        boolean anyMultiple = false;
        List<String> summary = new ArrayList<>();
        for (int i = 0; i < questions.length(); i++) {
            JSONObject question = questions.optJSONObject(i);
            if (question == null) continue;
            final int index = i;
            boolean multiple = question.optBoolean("multiSelect");
            anyMultiple |= multiple;
            Set<String> chosen = item.choices.get(i);
            if (chosen != null && !chosen.isEmpty()) summary.add(TextUtils.join(", ", chosen));

            TextView text = newText(15, R.attr.cdText);
            text.setText(question.optString("question"));
            LinearLayout.LayoutParams textParams = matchWidth();
            textParams.topMargin = dp(10);
            card.addView(text, textParams);
            if (!pending) continue;

            JSONArray options = question.optJSONArray("options");
            for (int j = 0; options != null && j < options.length(); j++) {
                JSONObject option = options.optJSONObject(j);
                if (option == null) continue;
                String label = option.optString("label");
                boolean selected = chosen != null && chosen.contains(label);
                String description = option.optString("description");
                Button button = newButton(0, selected ? R.color.claudedroid_orange : R.attr.cdText);
                button.setText(label + (description.isEmpty() ? "" : "\n" + description));
                button.setCompoundDrawablePadding(dp(12));
                button.setCompoundDrawablesRelative(small(multiple
                    ? (selected ? R.drawable.claudedroid_ic_checkbox_on : R.drawable.claudedroid_ic_checkbox_off)
                    : (selected ? R.drawable.claudedroid_ic_radio_on : R.drawable.claudedroid_ic_radio_off),
                    selected ? 0 : R.attr.cdTextSecondary), null, null, null);
                button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                button.setOnClickListener(v -> mChat.chooseOption(item, index, label));
                card.addView(button, matchWidth());
            }
        }

        if (pending) {
            LinearLayout buttons = new LinearLayout(this);
            buttons.setGravity(Gravity.END);
            Button skip = newButton(R.string.claudedroid_chat_question_skip, R.attr.cdTextSecondary);
            skip.setOnClickListener(v -> mChat.answerPermission(item, false));
            buttons.addView(skip);
            if (anyMultiple) {
                Button send = newButton(R.string.claudedroid_chat_question_send, R.color.claudedroid_orange);
                send.setEnabled(ClaudedroidChat.allAnswered(item));
                send.setOnClickListener(v -> mChat.sendAnswers(item));
                buttons.addView(send);
            }
            card.addView(buttons, matchWidth());
        } else {
            boolean answered = item.permission == ClaudedroidChat.ALLOWED;
            TextView status = newText(13, answered ? R.color.claudedroid_orange : R.attr.cdTextSecondary);
            status.setText(answered ? getString(R.string.claudedroid_chat_question_answered, TextUtils.join("  ·  ", summary))
                : getString(R.string.claudedroid_chat_question_skipped));
            status.setPadding(0, dp(8), 0, dp(4));
            card.addView(status, matchWidth());
        }
    }

    private void bindAssistant(TextView view, ClaudedroidChat.Item item) {
        // The home folder as "~", as in the terminal (shorter, and nobody needs the real path).
        ClaudedroidFileLinks.show(this, mMarkwon, view, ClaudedroidChat.shortenPath(item.text.toString()), mChat.getProject().getDirectory());
    }

    /** @param color a theme attribute (R.attr.cdText...) or the orange color resource. */
    private TextView newText(int sp, int color) {
        TextView text = new TextView(this);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        text.setTextColor(resolve(color));
        return text;
    }

    private int resolve(int color) {
        return color == R.color.claudedroid_orange ? androidx.core.content.ContextCompat.getColor(this, color) : ClaudedroidTheme.color(this, color);
    }

    private Button newButton(int textRes, int colorRes) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        if (textRes != 0) button.setText(textRes);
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

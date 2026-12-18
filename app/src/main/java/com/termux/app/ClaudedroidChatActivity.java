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
import android.text.method.LinkMovementMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.termux.R;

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
    /** Text shared from another app (Share → Claudedroid): goes into the message box. */
    static final String EXTRA_SHARED_TEXT = "shared_text";
    // A picture shared from another app comes as the intent's data (with read permission).

    private static final int CAMERA_REQUEST_CODE = 1704;
    private static final int GALLERY_REQUEST_CODE = 1705;
    private static final String STATE_PENDING = "pending_images";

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
    private TextView mModel;
    private View mAttachmentsScroll;
    private LinearLayout mAttachments;
    private ClaudedroidVoiceInput mVoice;

    /** Pictures for the next message (files in ~/.claudedroid/attachments). */
    private final ArrayList<String> mPendingImages = new ArrayList<>();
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
        mModel = findViewById(R.id.claudedroid_chat_model);
        mAttachmentsScroll = findViewById(R.id.claudedroid_chat_attachments_scroll);
        mAttachments = findViewById(R.id.claudedroid_chat_attachments);
        mCameraFile = new File(getCacheDir(), "camera/photo.jpg");
        mVoice = new ClaudedroidVoiceInput(this, mInput, findViewById(R.id.claudedroid_chat_mic),
            findViewById(R.id.claudedroid_chat_mic_pulse));

        mSend.setOnClickListener(v -> onSendClicked());
        mMode.setOnClickListener(v -> {
            mChat.cycleMode();
            updateMode();
        });
        mModel.setOnClickListener(v -> chooseModel());
        findViewById(R.id.claudedroid_chat_attach).setOnClickListener(v -> chooseAttachment());
        findViewById(R.id.claudedroid_chat_history).setOnClickListener(v -> showHistory());
        findViewById(R.id.claudedroid_chat_new).setOnClickListener(v -> confirmNewChat());
        findViewById(R.id.claudedroid_chat_terminal).setOnClickListener(v -> openTerminal());
        findViewById(R.id.claudedroid_chat_settings).setOnClickListener(v -> openSettings());
        findViewById(R.id.claudedroid_chat_project_button).setOnClickListener(v -> chooseProject());

        if (savedInstanceState != null) {
            ArrayList<String> pending = savedInstanceState.getStringArrayList(STATE_PENDING);
            if (pending != null) mPendingImages.addAll(pending);
        }
        showAttachments();

        ClaudedroidPermissions.requestOnStart(this);
        handleIntent(getIntent());
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putStringArrayList(STATE_PENDING, mPendingImages);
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
        else if (requestCode == CAMERA_REQUEST_CODE && resultCode == RESULT_OK)
            importImage(FileProvider.getUriForFile(this, cameraAuthority(), mCameraFile));
        else if (requestCode == GALLERY_REQUEST_CODE && resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null)
                for (int i = 0; i < data.getClipData().getItemCount(); i++) importImage(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) importImage(data.getData());
        }
    }

    // ---------------------------------------------------------------- actions

    private void onSendClicked() {
        if (mChat.isBusy()) {
            mChat.interrupt();
            return;
        }
        mVoice.cancel(); // or the words still being recognized would come back into the box
        String text = mInput.getText().toString().trim();
        if (text.isEmpty() && mPendingImages.isEmpty()) return;
        mInput.setText("");
        mChat.send(text, new ArrayList<>(mPendingImages));
        mPendingImages.clear();
        showAttachments();
        scrollToBottom();
    }

    // ---------------------------------------------------------------- pictures

    private String cameraAuthority() {
        return getPackageName() + ".claudedroid.camera";
    }

    private void chooseAttachment() {
        new AlertDialog.Builder(this)
            .setItems(new String[]{getString(R.string.claudedroid_attach_camera), getString(R.string.claudedroid_attach_gallery)},
                (dialog, which) -> {
                    if (which == 0) openCamera();
                    else openGallery();
                })
            .show();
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
        mAttachments.removeAllViews();
        mAttachmentsScroll.setVisibility(mPendingImages.isEmpty() ? View.GONE : View.VISIBLE);
        for (String path : mPendingImages) {
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(ClaudedroidImages.thumbnail(path, dp(128)));
            image.setContentDescription(getString(R.string.claudedroid_attach_remove));
            image.setOnClickListener(v -> {
                mPendingImages.remove(path);
                showAttachments();
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(64), dp(64));
            params.setMarginEnd(dp(8));
            mAttachments.addView(image, params);
        }
    }

    // ---------------------------------------------------------------- model

    private void chooseModel() {
        String[] names = {getString(R.string.claudedroid_model_default), "Opus", "Sonnet", "Haiku"};
        String[] descriptions = {getString(R.string.claudedroid_model_default_text), getString(R.string.claudedroid_model_opus_text),
            getString(R.string.claudedroid_model_sonnet_text), getString(R.string.claudedroid_model_haiku_text)};
        String[] labels = new String[names.length];
        for (int i = 0; i < names.length; i++) labels[i] = names[i] + "  ·  " + descriptions[i];
        int checked = Math.max(0, Arrays.asList(ClaudedroidChat.MODELS).indexOf(mChat.getModel()));
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_model_title)
            .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                dialog.dismiss();
                mChat.setModel(ClaudedroidChat.MODELS[which]);
                updateModel();
            })
            .show();
    }

    private void updateModel() {
        String model = mChat.getModel();
        mModel.setText(model.isEmpty() ? getString(R.string.claudedroid_model_default)
            : Character.toUpperCase(model.charAt(0)) + model.substring(1));
    }

    // ---------------------------------------------------------------- history and export

    private void showHistory() {
        List<ClaudedroidChat.Saved> history = mChat.getHistory();
        List<String> labels = new ArrayList<>();
        boolean canExport = !mChat.getItems().isEmpty();
        if (canExport) labels.add("↗  " + getString(R.string.claudedroid_history_export));
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        for (ClaudedroidChat.Saved saved : history)
            labels.add((saved.title.isEmpty() ? getString(R.string.claudedroid_history_untitled) : saved.title)
                + "\n" + format.format(new Date(saved.date)));
        final int offset = canExport ? 1 : 0;

        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle(R.string.claudedroid_history_title);
        if (labels.isEmpty()) {
            builder.setMessage(R.string.claudedroid_history_empty).setPositiveButton(R.string.claudedroid_close, null).show();
            return;
        }
        AlertDialog dialog = builder
            .setItems(labels.toArray(new String[0]), (d, which) -> {
                if (which < offset) exportChat();
                else if (!mChat.openSaved(history.get(which - offset)))
                    Toast.makeText(this, R.string.claudedroid_history_busy, Toast.LENGTH_LONG).show();
            })
            .setNegativeButton(R.string.claudedroid_close, null)
            .create();
        dialog.show();
        if (!history.isEmpty()) {
            TextView hint = newText(12, R.attr.cdTextSecondary);
            hint.setText(R.string.claudedroid_history_hint);
            hint.setPadding(dp(24), dp(8), dp(24), dp(8));
            dialog.getListView().addFooterView(hint, null, false);
        }
        // Long press: delete that chat.
        dialog.getListView().setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < offset || position - offset >= history.size()) return false;
            ClaudedroidChat.Saved saved = history.get(position - offset);
            new AlertDialog.Builder(this)
                .setMessage(R.string.claudedroid_history_delete_confirm)
                .setPositiveButton(R.string.claudedroid_history_delete, (d, w) -> {
                    mChat.deleteSaved(saved);
                    dialog.dismiss();
                    showHistory();
                })
                .setNegativeButton(R.string.claudedroid_chat_cancel, null)
                .show();
            return true;
        });
    }

    /** Shares the chat as Markdown (to Drive, a notes app, an email...). */
    private void exportChat() {
        String markdown = mChat.toMarkdown(this);
        // Very long texts do not fit in an Intent: keep the end, the most recent part.
        if (markdown.length() > 200_000) markdown = "…\n\n" + markdown.substring(markdown.length() - 200_000);
        Intent intent = new Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Claudedroid chat")
            .putExtra(Intent.EXTRA_TEXT, markdown);
        startActivity(Intent.createChooser(intent, getString(R.string.claudedroid_history_export)));
    }

    // ---------------------------------------------------------------- copy and share

    /** Long press on a message: copy, share or select part of it. */
    private void showMessageMenu(ClaudedroidChat.Item item) {
        String text = item.text.toString();
        new AlertDialog.Builder(this)
            .setItems(new String[]{getString(R.string.claudedroid_message_copy), getString(R.string.claudedroid_message_share),
                getString(R.string.claudedroid_message_select)}, (dialog, which) -> {
                if (which == 0) {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Claudedroid", text));
                    Toast.makeText(this, R.string.claudedroid_message_copied, Toast.LENGTH_SHORT).show();
                } else if (which == 1) {
                    startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, text), getString(R.string.claudedroid_message_share)));
                } else {
                    TextView view = newText(15, R.attr.cdText);
                    view.setText(text);
                    view.setTextIsSelectable(true);
                    view.setPadding(dp(24), dp(16), dp(24), dp(8));
                    ScrollView scroll = new ScrollView(this);
                    scroll.addView(view);
                    new AlertDialog.Builder(this).setView(scroll).setPositiveButton(R.string.claudedroid_close, null).show();
                }
            })
            .show();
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

    /** Shortcut "New chat" (long press on the app icon) and Share → Claudedroid. */
    private void handleIntent(@Nullable Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra(EXTRA_NEW_CHAT, false)) {
            intent.removeExtra(EXTRA_NEW_CHAT);
            if (!mChat.isBusy()) mChat.clear();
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
            importImage(uri);
        }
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
        // General's name is taken again here: the language may have changed since the chat was loaded.
        mProject.setText(project.isGeneral() ? getString(R.string.claudedroid_project_general) + "  ▾"
            : project.name + "  ·  " + project.path + "  ▾");
        mEmpty.setText(project.isGeneral() ? getString(R.string.claudedroid_chat_empty)
            : getString(R.string.claudedroid_chat_empty_project, project.name));
        updateMode();
        updateModel();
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
                    message.addView(image, imageParams);
                }
                if (item.text.length() > 0) {
                    TextView text = newText(16, R.attr.cdText);
                    text.setText(item.text);
                    text.setBackgroundResource(R.drawable.claudedroid_bubble_user);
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
                TextView text = newText(16, R.attr.cdText);
                text.setLineSpacing(0, 1.15f);
                text.setMovementMethod(LinkMovementMethod.getInstance());
                text.setOnLongClickListener(v -> {
                    showMessageMenu(item);
                    return true;
                });
                text.setLinkTextColor(getColor(R.color.claudedroid_orange));
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = dp(8);
                params.bottomMargin = dp(4);
                text.setLayoutParams(params);
                bindAssistant(text, item);
                return text;
            }
            case TOOL: {
                TextView text = newText(13, item.toolError ? R.attr.cdError : R.attr.cdTextSecondary);
                text.setText(getString(R.string.claudedroid_chat_tool_line, item.tool, item.text));
                text.setTypeface(Typeface.MONOSPACE);
                text.setMaxLines(3);
                text.setEllipsize(TextUtils.TruncateAt.END);
                // Tap: what it changed (diff) or returned.
                TypedValue ripple = new TypedValue();
                getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
                text.setBackgroundResource(ripple.resourceId);
                text.setPadding(0, dp(2), 0, dp(2));
                text.setOnClickListener(v -> ClaudedroidToolDetail.show(this, item));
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
            detail.setMaxLines(8);
            detail.setEllipsize(TextUtils.TruncateAt.END);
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
                button.setText((multiple ? (selected ? "☑  " : "☐  ") : (selected ? "●  " : "○  ")) + label
                    + (description.isEmpty() ? "" : "\n" + description));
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

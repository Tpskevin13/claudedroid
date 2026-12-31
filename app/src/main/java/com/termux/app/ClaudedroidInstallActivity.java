package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.ArrayList;

/**
 * Claudedroid: entry screen. It sends the user where they belong
 * ({@link ClaudedroidSetupActivity#nextScreen}): the setup the first time, the chat once everything
 * is ready; otherwise it shows the logo and a progress bar while {@link ClaudedroidInstaller} works.
 * The user can leave the screen: the installation continues and ends with a notification.
 */
public class ClaudedroidInstallActivity extends Activity implements ClaudedroidInstaller.Listener {

    /** Launcher shortcuts (res/xml/shortcuts.xml). */
    static final String ACTION_NEW_CHAT = "com.claudedroid.action.NEW_CHAT";
    /** Widget: open the chat and start the microphone. */
    static final String ACTION_VOICE = "com.claudedroid.action.VOICE";
    private static final String ACTION_SETTINGS = "com.claudedroid.action.SETTINGS";
    private static final String ACTION_TERMINAL = "com.claudedroid.action.TERMINAL";

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase)); // app language
    }

    private ProgressBar mProgress;
    private TextView mPercent;
    private TextView mStep;
    private View mProgressGroup;
    private View mErrorGroup;
    private TextView mErrorTitle, mErrorText, mErrorDetail;
    private Button mErrorSettings, mErrorMore;
    @Nullable private AlertDialog mCancelDialog;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ClaudedroidTheme.apply(this);
        super.onCreate(savedInstanceState);
        if (isOnScreenAlready()) {
            finish();
            overridePendingTransition(0, 0);
            return;
        }

        // Without Claude Code (cancelled): the terminal and the tools still need the base system.
        if (ClaudedroidInstaller.isSkipped(this)) ClaudedroidInstaller.get().prepareBase(this);
        if (ClaudedroidSetupActivity.nextScreen(this) != null) {
            openNext();
            return;
        }

        setContentView(R.layout.activity_claudedroid_install);
        ClaudedroidTheme.paintContent(this);
        // The installation takes a few minutes: keep the screen on while it is visible.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        mProgress = findViewById(R.id.claudedroid_progress);
        mPercent = findViewById(R.id.claudedroid_percent);
        mStep = findViewById(R.id.claudedroid_step);
        mProgressGroup = findViewById(R.id.claudedroid_progress_group);
        mErrorGroup = findViewById(R.id.claudedroid_error_group);
        mErrorTitle = findViewById(R.id.claudedroid_error_title);
        mErrorText = findViewById(R.id.claudedroid_error_text);
        mErrorDetail = findViewById(R.id.claudedroid_error_detail);
        mErrorSettings = findViewById(R.id.claudedroid_error_settings);
        mErrorMore = findViewById(R.id.claudedroid_error_more);
        mErrorMore.setOnClickListener(v -> {
            mErrorMore.setVisibility(View.GONE);
            mErrorDetail.setVisibility(View.VISIBLE);
        });
        findViewById(R.id.claudedroid_error_report).setOnClickListener(v -> startActivity(new Intent(this, ClaudedroidDiagnosticsActivity.class)));
        findViewById(R.id.claudedroid_retry).setOnClickListener(v -> startInstall());
        findViewById(R.id.claudedroid_install_cancel).setOnClickListener(v -> confirmCancel());
        findViewById(R.id.claudedroid_install_skip).setOnClickListener(v -> {
            ClaudedroidInstaller.skip(this);
            openNext();
        });

        startInstall();
    }

    /** The notification of the chat that is on screen: the app comes back as it was, with whatever was open over the chat. */
    private boolean isOnScreenAlready() {
        String chat = getIntent().getStringExtra(ClaudedroidShortcuts.EXTRA_CHAT);
        return isFromNotification() && !isTaskRoot() && chat != null
            && ClaudedroidChat.get(this).isShortcut(getIntent().getStringExtra(ClaudedroidShortcuts.EXTRA_PROJECT), chat);
    }

    /** Not an icon of the home screen, that opens a chat too. */
    private boolean isFromNotification() {
        return ClaudedroidShortcuts.ACTION_OPEN.equals(getIntent().getAction()) && getIntent().getData() != null;
    }

    private void confirmCancel() {
        mCancelDialog = new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_install_cancel_title)
            .setMessage(ClaudedroidInstaller.isInstalled() ? R.string.claudedroid_renew_cancel_text : R.string.claudedroid_install_cancel_text)
            .setPositiveButton(R.string.claudedroid_install_cancel, (dialog, which) -> ClaudedroidInstaller.get().cancel())
            .setNegativeButton(R.string.claudedroid_install_keep, null)
            .show();
    }

    @Override
    public void onCancelled() {
        openNext();
    }

    private void startInstall() {
        mErrorGroup.setVisibility(View.GONE);
        mProgressGroup.setVisibility(View.VISIBLE);
        ClaudedroidInstaller.get().start(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mProgress == null) return;
        // Cancelled from the notification while this screen was not visible.
        if (ClaudedroidInstaller.isSkipped(this)) openNext();
        else ClaudedroidInstaller.get().setListener(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mProgress != null) ClaudedroidInstaller.get().setListener(null);
    }

    @Override
    public void onProgress(int percent, String label) {
        mProgress.setProgress(percent);
        mPercent.setText(percent + "%");
        mStep.setText(label);
    }

    @Override
    public void onFinished(boolean success, @Nullable String errorDetail) {
        if (mCancelDialog != null) mCancelDialog.dismiss(); // nothing left to cancel
        if (success) {
            // A moment at 100% and then the setup (login, tools) or the chat.
            mProgress.postDelayed(this::openNext, 700);
        } else {
            mProgressGroup.setVisibility(View.GONE);
            mErrorGroup.setVisibility(View.VISIBLE);
            showProblem(errorDetail == null ? "" : errorDetail);
        }
    }

    /** What went wrong and what to do about it. What the installer wrote is one tap away. */
    private void showProblem(String errorDetail) {
        String log = ClaudedroidReport.tail(ClaudedroidTheme.readFile(ClaudedroidInstaller.getLogFile())).trim();
        android.net.ConnectivityManager network = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        android.net.NetworkInfo active = network == null ? null : network.getActiveNetworkInfo();
        ClaudedroidInstallProblem problem = ClaudedroidInstallProblem.of(errorDetail + "\n" + log,
            active != null && active.isConnected(), ClaudedroidDiagnostics.freeBytes());
        mErrorTitle.setText(problem.title);
        mErrorText.setText(problem.text);
        mErrorSettings.setVisibility(problem.settings == null ? View.GONE : View.VISIBLE);
        mErrorSettings.setOnClickListener(v -> ClaudedroidReady.open(this, problem.settings));
        String detail = log.contains(errorDetail) ? log : (errorDetail + "\n" + log).trim();
        mErrorDetail.setText(detail);
        mErrorDetail.setVisibility(View.GONE);
        mErrorMore.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /**
     * Share → Claudedroid: the text goes into the message box, pictures and files are attached.
     * The chat opens in the app's own task (this screen opened in the task of the app that shared).
     */
    private void addShared(Intent shared, Intent chat) {
        CharSequence text = shared.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String subject = shared.getStringExtra(Intent.EXTRA_SUBJECT);
        String value = text == null ? "" : text.toString().trim();
        if (subject != null && !subject.trim().isEmpty() && !value.contains(subject.trim()))
            value = value.isEmpty() ? subject.trim() : subject.trim() + "\n" + value;
        if (!value.isEmpty()) chat.putExtra(ClaudedroidChatActivity.EXTRA_SHARED_TEXT, value);
        ArrayList<Uri> files = new ArrayList<>();
        try {
            if (Intent.ACTION_SEND_MULTIPLE.equals(shared.getAction())) {
                ArrayList<Uri> all = shared.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (all != null) for (Uri file : all) if (file != null) files.add(file);
            } else {
                Uri file = shared.getParcelableExtra(Intent.EXTRA_STREAM);
                if (file != null) files.add(file);
            }
        } catch (RuntimeException ignored) {} // not files: the other app's mistake must not close this one
        for (Uri file : new ArrayList<>(files))
            if (ClaudedroidImages.isPrivate(this, file)) {
                files.remove(file);
                Toast.makeText(this, R.string.claudedroid_attach_private, Toast.LENGTH_LONG).show();
            }
        if (!files.isEmpty()) {
            chat.putParcelableArrayListExtra(ClaudedroidChatActivity.EXTRA_SHARED_FILES, files);
            // The permission to read them goes with the clip data, not with an extra.
            ClipData clip = ClipData.newRawUri("", files.get(0));
            for (int i = 1; i < files.size(); i++) clip.addItem(new ClipData.Item(files.get(i)));
            chat.setClipData(clip);
            chat.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        chat.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private void openNext() {
        if (isFinishing()) return;
        Intent next = ClaudedroidSetupActivity.nextScreen(this);
        if (next == null) next = new Intent(this, ClaudedroidChatActivity.class);
        boolean toChat = ClaudedroidChatActivity.class.getName().equals(next.getComponent().getClassName());
        String action = getIntent() != null ? getIntent().getAction() : null;
        // From the widget or a notification the chat can be open already: that one, not another on top.
        // And from a chat's notification, what is open over it stays under it: it can be a file being edited.
        if (toChat) next.addFlags((isFromNotification() ? Intent.FLAG_ACTIVITY_REORDER_TO_FRONT : Intent.FLAG_ACTIVITY_CLEAR_TOP)
            | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (toChat && ACTION_SETTINGS.equals(action)) {
            // Settings on top of the chat, so Back goes to the chat.
            startActivities(new Intent[]{next, new Intent(this, ClaudedroidSettingsActivity.class)});
        } else if (toChat && ACTION_TERMINAL.equals(action)) {
            startActivities(new Intent[]{next, new Intent(this, TermuxActivity.class)});
        } else {
            if (toChat && ACTION_NEW_CHAT.equals(action)) next.putExtra(ClaudedroidChatActivity.EXTRA_NEW_CHAT, true);
            if (toChat && ACTION_VOICE.equals(action)) next.putExtra(ClaudedroidChatActivity.EXTRA_VOICE, true);
            if (toChat && ClaudedroidShortcuts.ACTION_OPEN.equals(action))
                next.putExtra(ClaudedroidShortcuts.EXTRA_PROJECT, getIntent().getStringExtra(ClaudedroidShortcuts.EXTRA_PROJECT))
                    .putExtra(ClaudedroidShortcuts.EXTRA_CHAT, getIntent().getStringExtra(ClaudedroidShortcuts.EXTRA_CHAT));
            if (toChat && (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action))) addShared(getIntent(), next);
            startActivity(next);
        }
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }
}

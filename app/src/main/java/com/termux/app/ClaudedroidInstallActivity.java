package com.termux.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.termux.R;

/**
 * Claudedroid: entry screen. It sends the user where they belong
 * ({@link ClaudedroidSetupActivity#nextScreen}): the setup the first time, the chat once everything
 * is ready; otherwise it shows the logo and a progress bar while {@link ClaudedroidInstaller} works.
 * The user can leave the screen: the installation continues and ends with a notification.
 */
public class ClaudedroidInstallActivity extends Activity implements ClaudedroidInstaller.Listener {

    private ProgressBar mProgress;
    private TextView mPercent;
    private TextView mStep;
    private View mProgressGroup;
    private View mErrorGroup;
    private TextView mErrorDetail;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ClaudedroidTheme.apply(this);
        super.onCreate(savedInstanceState);

        if (ClaudedroidSetupActivity.nextScreen(this) != null) {
            openNext();
            return;
        }

        setContentView(R.layout.activity_claudedroid_install);
        // The installation takes a few minutes: keep the screen on while it is visible.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        mProgress = findViewById(R.id.claudedroid_progress);
        mPercent = findViewById(R.id.claudedroid_percent);
        mStep = findViewById(R.id.claudedroid_step);
        mProgressGroup = findViewById(R.id.claudedroid_progress_group);
        mErrorGroup = findViewById(R.id.claudedroid_error_group);
        mErrorDetail = findViewById(R.id.claudedroid_error_detail);
        findViewById(R.id.claudedroid_retry).setOnClickListener(v -> startInstall());

        startInstall();
    }

    private void startInstall() {
        mErrorGroup.setVisibility(View.GONE);
        mProgressGroup.setVisibility(View.VISIBLE);
        ClaudedroidInstaller.get().start(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mProgress != null) ClaudedroidInstaller.get().setListener(this);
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
        if (success) {
            // A moment at 100% and then the setup (login, tools) or the chat.
            mProgress.postDelayed(this::openNext, 700);
        } else {
            mProgressGroup.setVisibility(View.GONE);
            mErrorGroup.setVisibility(View.VISIBLE);
            String log = getString(R.string.claudedroid_install_error_log);
            mErrorDetail.setText(errorDetail == null ? log : errorDetail + "\n\n" + log);
        }
    }

    private void openNext() {
        if (isFinishing()) return;
        Intent next = ClaudedroidSetupActivity.nextScreen(this);
        startActivity(next != null ? next : new Intent(this, ClaudedroidChatActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }
}

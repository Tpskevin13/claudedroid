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
 * Claudedroid: entry screen. If Claude Code is already installed it opens the terminal right away;
 * otherwise it shows the logo and a progress bar while {@link ClaudedroidInstaller} works.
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
        super.onCreate(savedInstanceState);

        if (ClaudedroidInstaller.isInstalled() && !ClaudedroidInstaller.get().isRunning()) {
            openTerminal();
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
            // A moment at 100% and then the terminal, which opens Claude Code on a clean screen.
            mProgress.postDelayed(this::openTerminal, 700);
        } else {
            mProgressGroup.setVisibility(View.GONE);
            mErrorGroup.setVisibility(View.VISIBLE);
            String log = getString(R.string.claudedroid_install_error_log);
            mErrorDetail.setText(errorDetail == null ? log : errorDetail + "\n\n" + log);
        }
    }

    private void openTerminal() {
        if (isFinishing()) return;
        Intent intent = new Intent(this, TermuxActivity.class);
        if (getIntent() != null && getIntent().getExtras() != null) intent.putExtras(getIntent().getExtras());
        startActivity(intent);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }
}

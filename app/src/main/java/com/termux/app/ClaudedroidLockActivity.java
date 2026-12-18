package com.termux.app;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.termux.R;

/**
 * Covers Claudedroid until the phone's lock (fingerprint, face, PIN, pattern or password) is
 * passed. See {@link ClaudedroidSecurity}. Back sends the app to the background: the chat stays
 * hidden.
 */
public class ClaudedroidLockActivity extends Activity {

    private static final int CONFIRM_REQUEST_CODE = 1801;

    /** Ask by itself when the screen appears (not again right after the user cancels). */
    private boolean mAskOnResume = true;
    private boolean mAsking;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase)); // app language
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ClaudedroidTheme.apply(this);
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(ClaudedroidTheme.color(this, R.attr.cdBackground));
        root.setPadding(dp(32), dp(32), dp(32), dp(32));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.claudedroid_logo);
        root.addView(logo, new LinearLayout.LayoutParams(dp(88), dp(88)));

        TextView title = text(22, R.attr.cdText);
        title.setText(R.string.claudedroid_lock_title);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleParams = wrap();
        titleParams.topMargin = dp(24);
        root.addView(title, titleParams);

        TextView text = text(15, R.attr.cdTextSecondary);
        text.setText(R.string.claudedroid_lock_text);
        LinearLayout.LayoutParams textParams = wrap();
        textParams.topMargin = dp(8);
        root.addView(text, textParams);

        TextView unlock = text(16, 0);
        unlock.setText(R.string.claudedroid_lock_button);
        unlock.setTextColor(Color.WHITE);
        unlock.setTypeface(Typeface.DEFAULT_BOLD);
        unlock.setBackgroundResource(R.drawable.claudedroid_lock_button);
        unlock.setPadding(dp(28), dp(14), dp(28), dp(14));
        unlock.setOnClickListener(v -> ask());
        LinearLayout.LayoutParams unlockParams = wrap();
        unlockParams.topMargin = dp(32);
        root.addView(unlock, unlockParams);

        setContentView(root);
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        mAskOnResume = true; // back from the background
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!ClaudedroidSecurity.isLockOn(this) || !ClaudedroidSecurity.isPhoneLocked(this)) {
            done();
            return;
        }
        if (mAskOnResume) {
            mAskOnResume = false;
            ask();
        }
    }

    @Override
    public void onBackPressed() {
        moveTaskToBack(true); // the chat stays covered
    }

    private void ask() {
        if (mAsking) return;
        mAsking = true;
        String title = getString(R.string.claudedroid_lock_prompt);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                askBiometric(title);
                return;
            } catch (Exception e) {
                // Some phones refuse a combination: the system's PIN screen below works everywhere.
            }
        }
        askCredential(title);
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private void askBiometric(String title) {
        {
            BiometricPrompt.Builder builder = new BiometricPrompt.Builder(this).setTitle(title);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                    | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
            else
                //noinspection deprecation
                builder.setDeviceCredentialAllowed(true);
            builder.build().authenticate(new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    mAsking = false;
                    done();
                }

                @Override
                public void onAuthenticationError(int errorCode, CharSequence errString) {
                    mAsking = false; // cancelled: the button asks again
                }
            });
        }
    }

    /** The system's screen for the phone's PIN, pattern or password (and fingerprint on many phones). */
    private void askCredential(String title) {
        {
            KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            //noinspection deprecation
            Intent intent = keyguard == null ? null : keyguard.createConfirmDeviceCredentialIntent(title, null);
            if (intent == null) {
                mAsking = false;
                done();
            } else {
                //noinspection deprecation
                startActivityForResult(intent, CONFIRM_REQUEST_CODE);
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != CONFIRM_REQUEST_CODE) return;
        mAsking = false;
        if (resultCode == RESULT_OK) done();
    }

    private void done() {
        ClaudedroidSecurity.unlocked();
        finish();
        overridePendingTransition(0, 0);
    }

    // ---------------------------------------------------------------- helpers

    private TextView text(int sp, int colorAttr) {
        TextView view = new TextView(this);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setGravity(Gravity.CENTER);
        if (colorAttr != 0) view.setTextColor(ClaudedroidTheme.color(this, colorAttr));
        return view;
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

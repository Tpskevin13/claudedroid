package com.termux.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

import androidx.annotation.Nullable;

/**
 * Claudedroid: opens the floating panel from outside the app, then closes. Two ways in:
 * "Ask Claude" in the menu of selected text (PROCESS_TEXT), with the text quoted in the box, and
 * the phone's assistant (ASSIST: holding the home button, where the phone lets an app be it).
 */
public final class ClaudedroidAskActivity extends Activity {

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        String text = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Intent.ACTION_PROCESS_TEXT.equals(intent.getAction())) {
            CharSequence selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            if (selected != null && selected.toString().trim().length() > 0)
                text = "\"" + selected.toString().trim() + "\"\n\n";
        }
        startActivity(ClaudedroidQuickAskActivity.ask(this, text, false));
        finish();
    }
}

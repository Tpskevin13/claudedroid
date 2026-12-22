package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

/**
 * "Use from computer": turns the phone's MCP server on and off and shows the addresses to paste
 * in the computer's Claude ({@link ClaudedroidPc}). With no Claude account it is the app's home.
 */
public class ClaudedroidPcActivity extends Activity {

    private TextView mTitle;
    private TextView mSubtitle;
    private LinearLayout mContent;
    private ProgressBar mProgress;
    private TextView mStatus;
    private Button mPrimary;
    private Button mSecondary;
    private final Runnable mChanged = this::show;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase)); // app language
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ClaudedroidTheme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_claudedroid_setup);
        ClaudedroidTheme.paintContent(this);
        mTitle = findViewById(R.id.claudedroid_setup_title);
        mSubtitle = findViewById(R.id.claudedroid_setup_subtitle);
        mContent = findViewById(R.id.claudedroid_setup_content);
        mProgress = findViewById(R.id.claudedroid_setup_progress);
        mStatus = findViewById(R.id.claudedroid_setup_status);
        mPrimary = findViewById(R.id.claudedroid_setup_primary);
        mSecondary = findViewById(R.id.claudedroid_setup_secondary);
        findViewById(R.id.claudedroid_setup_step).setVisibility(View.GONE);
        ClaudedroidPc.resume(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ClaudedroidTheme.recreateIfStyleChanged(this)) return;
        ClaudedroidSecurity.onResume(this);
        ClaudedroidPc.setListener(mChanged);
        show(); // the accessibility setting may have changed
    }

    @Override
    protected void onPause() {
        ClaudedroidPc.setListener(null);
        super.onPause();
        ClaudedroidSecurity.onPause(this);
    }

    private void show() {
        if (isFinishing()) return;
        mContent.removeAllViews();
        mTitle.setText(R.string.claudedroid_pc_title);
        mSubtitle.setText(R.string.claudedroid_pc_subtitle);
        mProgress.setVisibility(View.GONE);
        boolean on = ClaudedroidPc.isRunning();
        String error = ClaudedroidPc.getError();
        mStatus.setVisibility(error == null ? View.GONE : View.VISIBLE);
        mStatus.setText(error);

        if (on) {
            // Same Wi-Fi
            String local = ClaudedroidPc.getLocalAddress(this);
            mContent.addView(card(getString(R.string.claudedroid_pc_local),
                local != null ? local + "\n" + getString(R.string.claudedroid_pc_tap_copy) : getString(R.string.claudedroid_pc_no_wifi),
                local != null, local == null ? null : v -> copy(local)));

            // Internet
            String internet = ClaudedroidPc.getInternetAddress(this);
            ClaudedroidPc.Tunnel tunnel = ClaudedroidPc.getTunnel();
            if (!ClaudedroidPc.isInternetWanted(this)) {
                mContent.addView(card(getString(R.string.claudedroid_pc_internet), getString(R.string.claudedroid_pc_internet_off),
                    false, v -> ClaudedroidPc.setInternet(this, true)));
            } else if (internet != null) {
                mContent.addView(card(getString(R.string.claudedroid_pc_internet),
                    internet + "\n" + getString(R.string.claudedroid_pc_tap_copy), true, v -> copy(internet)));
                Button off = outlineButton(R.string.claudedroid_pc_internet_stop);
                off.setOnClickListener(v -> ClaudedroidPc.setInternet(this, false));
                mContent.addView(off);
            } else if (tunnel == ClaudedroidPc.Tunnel.FAILED) {
                String detail = ClaudedroidPc.getTunnelError();
                mContent.addView(card(getString(R.string.claudedroid_pc_internet),
                    getString(R.string.claudedroid_pc_internet_failed) + (detail == null ? "" : "\n" + detail),
                    false, v -> { ClaudedroidPc.setInternet(this, false); ClaudedroidPc.setInternet(this, true); }));
            } else {
                mContent.addView(card(getString(R.string.claudedroid_pc_internet), getString(R.string.claudedroid_pc_internet_starting), false, null));
                mProgress.setVisibility(View.VISIBLE);
            }

            String prompt = prompt(this);
            if (prompt != null)
                mContent.addView(card(getString(R.string.claudedroid_pc_prompt), getString(R.string.claudedroid_pc_prompt_text),
                    false, v -> copy(prompt)));
            mContent.addView(card(getString(R.string.claudedroid_pc_how), getString(R.string.claudedroid_pc_how_text), false, v -> showHow()));
            boolean screen = ClaudedroidPhone.isServiceOn(this);
            mContent.addView(card(getString(R.string.claudedroid_pc_screen),
                getString(screen ? R.string.claudedroid_pc_screen_on : R.string.claudedroid_pc_screen_off),
                false, v -> ClaudedroidPhone.openAccessibilitySettings(this)));
            mContent.addView(card(getString(R.string.claudedroid_pc_new_key), getString(R.string.claudedroid_pc_new_key_text),
                false, v -> new AlertDialog.Builder(this)
                    .setMessage(R.string.claudedroid_pc_new_key_confirm)
                    .setNegativeButton(R.string.claudedroid_chat_cancel, null)
                    .setPositiveButton(R.string.claudedroid_pc_new_key, (d, w) -> { ClaudedroidPc.newKey(this); show(); })
                    .show()));
            mContent.addView(message(getString(R.string.claudedroid_pc_warning)));
        } else {
            mContent.addView(message(getString(R.string.claudedroid_pc_intro)));
            mContent.addView(card(getString(R.string.claudedroid_pc_can), getString(R.string.claudedroid_pc_can_text), false, null));
            mContent.addView(card(getString(R.string.claudedroid_pc_clients), getString(R.string.claudedroid_pc_clients_text), false, null));
        }

        mPrimary.setEnabled(true);
        mPrimary.setText(on ? R.string.claudedroid_pc_turn_off : R.string.claudedroid_pc_turn_on);
        mPrimary.setOnClickListener(v -> {
            if (ClaudedroidPc.isRunning()) ClaudedroidPc.stop(this);
            else ClaudedroidPc.start(this);
        });
        mSecondary.setVisibility(View.VISIBLE);
        if (ClaudedroidPc.isNoAccount(this)) {
            // No chat to come back to: the rest of the app is reached from here.
            Button settings = outlineButton(R.string.claudedroid_settings_title);
            settings.setOnClickListener(v -> startActivity(new Intent(this, ClaudedroidSettingsActivity.class)));
            mContent.addView(settings);
            Button terminal = outlineButton(R.string.claudedroid_pc_terminal);
            terminal.setOnClickListener(v -> startActivity(new Intent(this, TermuxActivity.class)));
            mContent.addView(terminal);
            mSecondary.setText(R.string.claudedroid_pc_login);
            mSecondary.setOnClickListener(v -> {
                ClaudedroidPc.setNoAccount(this, false);
                startActivity(new Intent(this, ClaudedroidSetupActivity.class)
                    .putExtra(ClaudedroidSetupActivity.EXTRA_STEP, ClaudedroidSetupActivity.STEP_LOGIN));
                finish();
            });
        } else {
            mSecondary.setText(R.string.claudedroid_settings_back);
            mSecondary.setOnClickListener(v -> finish());
        }
    }

    /** The internet link when there is one (it works from anywhere), else the Wi-Fi address. */
    @Nullable
    private static String best(Context context) {
        String internet = ClaudedroidPc.getInternetAddress(context);
        return internet != null ? internet : ClaudedroidPc.getLocalAddress(context);
    }

    /** Claude Desktop's claude_desktop_config.json: mcp-remote turns the address into a local server. */
    @Nullable
    private static String desktopConfig(Context context) {
        String url = best(context);
        if (url == null) return null;
        return "{\n  \"mcpServers\": {\n    \"claudedroid\": {\n      \"command\": \"npx\",\n"
            + "      \"args\": [\"-y\", \"mcp-remote\", \"" + url + "\"" + (url.startsWith("http:") ? ", \"--allow-http\"" : "")
            + "]\n    }\n  }\n}";
    }

    @Nullable
    private static String codeCommand(Context context) {
        String url = best(context);
        return url == null ? null : "claude mcp add --transport http claudedroid " + url;
    }

    /**
     * A message to paste in the computer's AI: with the address and what to do with it, it adds
     * the server by itself (Claude Code runs the command, others edit their MCP config), or talks
     * to it over plain HTTP when it can only run commands.
     */
    @Nullable
    static String prompt(Context context) {
        String url = best(context);
        if (url == null) return null;
        String local = ClaudedroidPc.getLocalAddress(context);
        String curl = "curl -s " + url + " -H \"Content-Type: application/json\" -d '{\"jsonrpc\":\"2.0\",\"id\":1,"
            + "\"method\":\"tools/call\",\"params\":{\"name\":\"run_command\",\"arguments\":{\"command\":\"uname -a\"}}}'";
        StringBuilder text = new StringBuilder(context.getString(R.string.claudedroid_pc_prompt_intro)).append("\n").append(url).append("\n");
        if (local != null && !local.equals(url)) text.append(context.getString(R.string.claudedroid_pc_prompt_local, local)).append("\n");
        text.append("\n").append(context.getString(R.string.claudedroid_pc_prompt_steps,
            codeCommand(context), desktopConfig(context), curl));
        return text.toString();
    }

    private void showHow() {
        String desktop = desktopConfig(this);
        String code = codeCommand(this);

        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_pc_how)
            .setMessage(getString(R.string.claudedroid_pc_how_steps))
            .setNegativeButton(R.string.claudedroid_pc_close, null);
        if (desktop != null) dialog.setPositiveButton(R.string.claudedroid_pc_copy_desktop, (d, w) -> copy(desktop));
        if (code != null) dialog.setNeutralButton(R.string.claudedroid_pc_copy_code, (d, w) -> copy(code));
        dialog.show();
    }

    private void copy(String text) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Claudedroid", text));
        Toast.makeText(this, R.string.claudedroid_pc_copied, Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------------- views

    private View card(String title, String description, boolean monospace, @Nullable View.OnClickListener listener) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.claudedroid_option);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams params = matchWidth();
        params.bottomMargin = dp(12);
        card.setLayoutParams(params);
        TextView titleView = text(16, ClaudedroidTheme.color(this, R.attr.cdText));
        titleView.setText(title);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(titleView);
        TextView descriptionView = text(13, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        descriptionView.setText(description);
        if (monospace) descriptionView.setTypeface(Typeface.MONOSPACE);
        card.addView(descriptionView);
        if (listener != null) card.setOnClickListener(listener);
        return card;
    }

    private TextView message(String value) {
        TextView view = text(14, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        view.setText(value);
        view.setPadding(0, dp(4), 0, dp(12));
        return view;
    }

    private Button outlineButton(int textRes) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(textRes);
        button.setAllCaps(false);
        button.setTextColor(ClaudedroidTheme.accent(this));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.END;
        params.bottomMargin = dp(8);
        button.setLayoutParams(params);
        return button;
    }

    private TextView text(int sp, int color) {
        TextView view = new TextView(this);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        return view;
    }

    private LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

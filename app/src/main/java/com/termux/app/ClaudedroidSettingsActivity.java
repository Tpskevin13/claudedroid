package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.BuildConfig;
import com.termux.R;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Claudedroid: settings. Account (log in, log out), appearance (theme, language), projects,
 * tools, terminal and about. Theme, account and tools reuse the setup screen's steps.
 */
public class ClaudedroidSettingsActivity extends Activity {

    static final String REPO_URL = "https://github.com/Tpskevin13/claudedroid";
    private static final String GUIDE_URL = "https://tpskevin13.github.io/claudedroid/";

    private LinearLayout mList;
    private TextView mAccountTitle;
    private TextView mAccountText;
    private TextView mClaudeVersion;
    /** "Log out": hidden while there is no account. */
    private View mLogout;
    /** Theme and language this screen was built with: if they change, it is rebuilt. */
    private String mTheme;
    private String mLanguage;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase)); // app language
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ClaudedroidTheme.apply(this);
        mTheme = ClaudedroidTheme.get(this);
        mLanguage = ClaudedroidLocale.current(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_claudedroid_settings);
        findViewById(R.id.claudedroid_settings_back).setOnClickListener(v -> finish());
        mList = findViewById(R.id.claudedroid_settings_list);
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!mTheme.equals(ClaudedroidTheme.get(this)) || !mLanguage.equals(ClaudedroidLocale.current(this))) {
            recreate();
            return;
        }
        refreshAccount();
    }

    private void build() {
        section(R.string.claudedroid_settings_account);
        View account = row(getString(R.string.claudedroid_setup_login_checking), "…", v -> openStep(ClaudedroidSetupActivity.STEP_LOGIN));
        mAccountTitle = account.findViewWithTag("title");
        mAccountText = account.findViewWithTag("text");
        mLogout = row(getString(R.string.claudedroid_settings_logout), getString(R.string.claudedroid_settings_logout_text), v -> confirmLogout());
        mLogout.<TextView>findViewWithTag("title").setTextColor(ClaudedroidTheme.color(this, R.attr.cdError));
        mLogout.setVisibility(View.GONE);

        section(R.string.claudedroid_settings_appearance);
        row(getString(R.string.claudedroid_menu_theme), getString(ClaudedroidTheme.nameOf(mTheme)),
            v -> openStep(ClaudedroidSetupActivity.STEP_THEME));
        row(getString(R.string.claudedroid_settings_language), getString(ClaudedroidLocale.nameOf(mLanguage)),
            v -> chooseLanguage());

        section(R.string.claudedroid_settings_work);
        ClaudedroidProjects.Project project = ClaudedroidProjects.current(this);
        row(getString(R.string.claudedroid_project_title), project.name + "  ·  " + project.path,
            v -> ClaudedroidProjects.showPicker(this, chosen -> {
                if (ClaudedroidChat.get(this).switchProject(chosen)) recreate();
                else Toast.makeText(this, R.string.claudedroid_project_busy, Toast.LENGTH_LONG).show();
            }));
        row(getString(R.string.claudedroid_menu_tools), getString(R.string.claudedroid_settings_tools_text),
            v -> openStep(ClaudedroidSetupActivity.STEP_TOOLS));
        row(getString(R.string.claudedroid_menu_terminal), getString(R.string.claudedroid_settings_terminal_text),
            v -> startActivity(new Intent(this, TermuxActivity.class)));

        section(R.string.claudedroid_settings_about);
        View app = row("Claudedroid " + BuildConfig.VERSION_NAME, getString(R.string.claudedroid_settings_update_checking),
            v -> openUrl(REPO_URL + "/releases/latest"));
        checkAppUpdate(app.findViewWithTag("text"));
        View version = row(getString(R.string.claudedroid_settings_claude_version), "…", v -> confirmClaudeUpdate());
        mClaudeVersion = version.findViewWithTag("text");
        if (sUpdatingClaude) mClaudeVersion.setText(R.string.claudedroid_settings_claude_updating);
        else loadClaudeVersion();
        row(getString(R.string.claudedroid_settings_guide), GUIDE_URL.replace("https://", ""), v -> openUrl(GUIDE_URL));
        row(getString(R.string.claudedroid_settings_source), REPO_URL.replace("https://", ""), v -> openUrl(REPO_URL));
        row(getString(R.string.claudedroid_settings_report), getString(R.string.claudedroid_settings_report_text),
            v -> openUrl(REPO_URL + "/issues/new"));
        row(getString(R.string.claudedroid_settings_licenses), getString(R.string.claudedroid_settings_licenses_text),
            v -> openUrl(REPO_URL + "#license-and-credits"));
    }

    // ---------------------------------------------------------------- account

    private void refreshAccount() {
        ClaudedroidLogin.fetchAccount(this, account -> {
            if (isFinishing()) return;
            boolean apiKey = ClaudedroidLogin.hasApiKey();
            mLogout.setVisibility(apiKey || account != null && account.optBoolean("loggedIn") ? View.VISIBLE : View.GONE);
            if (account != null && account.optBoolean("loggedIn")) {
                String email = account.optString("email");
                mAccountTitle.setText(email.isEmpty() ? getString(R.string.claudedroid_setup_logged_in) : email);
                mAccountText.setText(describePlan(account));
            } else if (apiKey) {
                mAccountTitle.setText(R.string.claudedroid_login_api_key);
                mAccountText.setText(R.string.claudedroid_settings_change_account);
            } else {
                mAccountTitle.setText(R.string.claudedroid_settings_logged_out);
                mAccountText.setText(R.string.claudedroid_settings_log_in);
            }
        });
    }

    private String describePlan(JSONObject account) {
        String plan = account.optString("subscriptionType");
        String method = account.optString("authMethod");
        String text;
        if (!plan.isEmpty()) text = "Claude " + Character.toUpperCase(plan.charAt(0)) + plan.substring(1);
        else if (method.contains("console") || method.contains("api")) text = getString(R.string.claudedroid_login_console);
        else text = getString(R.string.claudedroid_login_subscription);
        return text + "  ·  " + getString(R.string.claudedroid_settings_change_account);
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
            .setMessage(R.string.claudedroid_settings_logout_confirm)
            .setPositiveButton(R.string.claudedroid_settings_logout, (dialog, which) -> {
                mAccountTitle.setText(R.string.claudedroid_settings_logging_out);
                ClaudedroidLogin.logout(this, () -> {
                    ClaudedroidChat.get(this).restart();
                    refreshAccount();
                });
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    // ---------------------------------------------------------------- appearance

    private void chooseLanguage() {
        String[] languages = {ClaudedroidLocale.ENGLISH, ClaudedroidLocale.SPANISH};
        String[] names = {getString(R.string.claudedroid_language_english), getString(R.string.claudedroid_language_spanish)};
        int checked = ClaudedroidLocale.SPANISH.equals(mLanguage) ? 1 : 0;
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_settings_language)
            .setSingleChoiceItems(names, checked, (dialog, which) -> {
                dialog.dismiss();
                ClaudedroidLocale.set(this, languages[which]);
                recreate();
            })
            .show();
    }

    // ---------------------------------------------------------------- about

    /** Asks GitHub for the latest release and says whether it is newer than this one. */
    private void checkAppUpdate(TextView status) {
        new Thread(() -> {
            String latest = null;
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL(
                    "https://api.github.com/repos/Tpskevin13/claudedroid/releases/latest").openConnection();
                connection.setConnectTimeout(10_000);
                connection.setReadTimeout(10_000);
                connection.setRequestProperty("Accept", "application/vnd.github+json");
                try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                    StringBuilder body = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) body.append(line);
                    latest = new JSONObject(body.toString()).optString("tag_name", null);
                } finally {
                    connection.disconnect();
                }
            } catch (Exception ignored) {}
            final String tag = latest;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (tag == null) status.setText(R.string.claudedroid_settings_update_unknown);
                else if (isNewer(tag, BuildConfig.VERSION_NAME)) {
                    status.setText(getString(R.string.claudedroid_settings_update_available, tag));
                    status.setTextColor(getColor(R.color.claudedroid_orange));
                } else status.setText(R.string.claudedroid_settings_update_none);
            });
        }, "claudedroid-app-update").start();
    }

    /** "v1.1" vs "1.0": compares the numbers one by one. */
    static boolean isNewer(String tag, String current) {
        String[] a = tag.replaceAll("[^0-9.]", "").split("\\.");
        String[] b = current.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length && !a[i].isEmpty() ? Integer.parseInt(a[i]) : 0;
            int y = i < b.length && !b[i].isEmpty() ? Integer.parseInt(b[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    /** True while "claude --update-now" runs (also if this screen is closed and opened again). */
    private static volatile boolean sUpdatingClaude;

    private void confirmClaudeUpdate() {
        if (sUpdatingClaude) return;
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_settings_claude_update)
            .setMessage(R.string.claudedroid_settings_claude_update_text)
            .setPositiveButton(R.string.claudedroid_settings_claude_update_button, (dialog, which) -> updateClaude())
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    /**
     * The launcher of the claude-code-android installer checks for a new version, downloads it,
     * checks it and patches it for Android ("claude --update-now"). Then the chat starts the new
     * version with its next message.
     */
    private void updateClaude() {
        sUpdatingClaude = true;
        mClaudeVersion.setText(R.string.claudedroid_settings_claude_updating);
        Context app = getApplicationContext();
        new Thread(() -> {
            String last = "";
            int exitCode = -1;
            try {
                Process process = ClaudedroidProcess.startBash(app, true, "-c", "exec claude --update-now --version");
                process.getOutputStream().close();
                try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        line = line.replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", "").trim();
                        if (!line.isEmpty()) last = line;
                    }
                }
                exitCode = process.waitFor();
            } catch (Exception e) {
                last = e.getMessage() == null ? "" : e.getMessage();
            }
            sUpdatingClaude = false;
            final boolean success = exitCode == 0;
            final String result = last;
            runOnUiThread(() -> {
                ClaudedroidChat.get(app).restart();
                if (isDestroyed()) return;
                if (success) mClaudeVersion.setText(result);
                else mClaudeVersion.setText(getString(R.string.claudedroid_settings_claude_update_failed) + (result.isEmpty() ? "" : "\n" + result));
            });
        }, "claudedroid-claude-update").start();
    }

    private void loadClaudeVersion() {
        new Thread(() -> {
            String version = "";
            try {
                Process process = ClaudedroidProcess.startBash(this, true, "-c", "exec claude --version");
                process.getOutputStream().close();
                try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line = reader.readLine();
                    if (line != null) version = line.trim();
                }
                process.waitFor();
            } catch (Exception ignored) {}
            final String text = version.isEmpty() ? getString(R.string.claudedroid_settings_unknown)
                : version + "  ·  " + getString(R.string.claudedroid_settings_claude_tap_update);
            runOnUiThread(() -> mClaudeVersion.setText(text));
        }, "claudedroid-version").start();
    }

    // ---------------------------------------------------------------- helpers

    private void openStep(int step) {
        startActivity(new Intent(this, ClaudedroidSetupActivity.class)
            .putExtra(ClaudedroidSetupActivity.EXTRA_STEP, step)
            .putExtra(ClaudedroidSetupActivity.EXTRA_SINGLE, true));
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    private void section(int titleRes) {
        TextView title = text(13, getColor(R.color.claudedroid_orange));
        title.setText(titleRes);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(20), dp(24), dp(20), dp(6));
        mList.addView(title);
    }

    /** A row with a title and a text; tappable when listener is not null. Views tagged "title" and "text". */
    private View row(String titleValue, String textValue, @Nullable View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(20), dp(12), dp(20), dp(12));
        if (listener != null) {
            TypedValue ripple = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            row.setBackgroundResource(ripple.resourceId);
            row.setOnClickListener(listener);
        }

        TextView title = text(16, ClaudedroidTheme.color(this, R.attr.cdText));
        title.setText(titleValue);
        title.setTag("title");
        row.addView(title);
        TextView text = text(13, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        text.setText(textValue);
        text.setTag("text");
        text.setVisibility(textValue.isEmpty() ? View.GONE : View.VISIBLE);
        row.addView(text);

        mList.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private TextView text(int sp, int color) {
        TextView view = new TextView(this);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        return view;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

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
        row(getString(R.string.claudedroid_settings_logout), getString(R.string.claudedroid_settings_logout_text), v -> confirmLogout())
            .<TextView>findViewWithTag("title").setTextColor(ClaudedroidTheme.color(this, R.attr.cdError));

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
        row("Claudedroid " + BuildConfig.VERSION_NAME, getString(R.string.claudedroid_settings_about_text), null);
        View version = row(getString(R.string.claudedroid_settings_claude_version), "…", null);
        mClaudeVersion = version.findViewWithTag("text");
        loadClaudeVersion();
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
            final String text = version.isEmpty() ? getString(R.string.claudedroid_settings_unknown) : version;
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

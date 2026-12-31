package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Claudedroid: first-run setup in three steps: theme, login and tools. While the user picks a
 * theme, Claude Code is already being installed in the background; the login step comes once it
 * is installed. The chat menu opens a single step again (EXTRA_STEP + EXTRA_SINGLE).
 */
public class ClaudedroidSetupActivity extends Activity implements ClaudedroidInstaller.Listener {

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase)); // app language
    }

    static final int STEP_LANGUAGE = 0, STEP_THEME = 1, STEP_LOGIN = 2, STEP_TOOLS = 3, STEP_INSTALL = 4;
    private static final int STEP_COUNT = 5;
    /** The order the steps are shown in (the ids above keep their old values). */
    private static final int[] STEP_ORDER = {STEP_LANGUAGE, STEP_INSTALL, STEP_THEME, STEP_LOGIN, STEP_TOOLS};
    static final String EXTRA_STEP = "step";
    /** Only that step, then back to where it was opened from. */
    static final String EXTRA_SINGLE = "single";

    private static final String PREFS = "claudedroid";
    private static final String KEY_SETUP_DONE = "setup_done";

    private int mStep;
    private boolean mSingle;

    private TextView mStepText;
    private TextView mTitle;
    private TextView mSubtitle;
    private LinearLayout mContent;
    private ProgressBar mProgress;
    private TextView mStatus;
    private Button mPrimary;
    private Button mSecondary;

    private final ClaudedroidLogin mLogin = new ClaudedroidLogin();
    private final Map<ClaudedroidTools.Tool, CheckBox> mToolBoxes = new LinkedHashMap<>();
    private boolean mInstallingTools;
    private boolean mResumed;
    /** Code box of the browser login, while it is shown. */
    @Nullable private EditText mCodeInput;
    /** The lines of what the phone has, in the step that installs. */
    @Nullable private LinearLayout mReady;
    /** The guide is in the place of the ways to log in. */
    private boolean mGuide;
    /** Last clipboard text tried as a code, so it is not sent twice. */
    @Nullable private String mLastClipboardCode;

    // ---------------------------------------------------------------- where the app starts

    static boolean isSetupDone(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_SETUP_DONE, false);
    }

    private static final String KEY_LOGIN_PENDING = "login_pending";

    private static boolean isLoginPending(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_LOGIN_PENDING, false);
    }

    /**
     * The screen to show when the app opens, or null for the install screen: theme first
     * (installing in the background), then install progress, then login and tools, then the chat.
     * Without Claude Code (cancelled, or "Not now") it goes on the same, and the chat offers it.
     */
    @Nullable
    static Intent nextScreen(Context context) {
        if (ClaudedroidTheme.getChosen(context) == null)
            return new Intent(context, ClaudedroidSetupActivity.class).putExtra(EXTRA_STEP, STEP_LANGUAGE);
        boolean skipped = ClaudedroidInstaller.isSkipped(context);
        if (!ClaudedroidInstaller.isAccepted(context) && !skipped)
            return new Intent(context, ClaudedroidSetupActivity.class).putExtra(EXTRA_STEP, STEP_INSTALL);
        if (!ClaudedroidInstaller.isInstalled() && !skipped || ClaudedroidInstaller.get().isRunning())
            return null;
        // Set up without Claude Code and installed later: the login that was not possible then.
        if (!isSetupDone(context) || !skipped && isLoginPending(context))
            return new Intent(context, ClaudedroidSetupActivity.class).putExtra(EXTRA_STEP, STEP_LOGIN);
        if (ClaudedroidPc.isNoAccount(context))
            return new Intent(context, ClaudedroidPcActivity.class);
        return new Intent(context, ClaudedroidChatActivity.class);
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ClaudedroidTheme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_claudedroid_setup);
        ClaudedroidTheme.paintContent(this);

        mStepText = findViewById(R.id.claudedroid_setup_step);
        mTitle = findViewById(R.id.claudedroid_setup_title);
        mSubtitle = findViewById(R.id.claudedroid_setup_subtitle);
        mContent = findViewById(R.id.claudedroid_setup_content);
        mProgress = findViewById(R.id.claudedroid_setup_progress);
        mStatus = findViewById(R.id.claudedroid_setup_status);
        mPrimary = findViewById(R.id.claudedroid_setup_primary);
        mSecondary = findViewById(R.id.claudedroid_setup_secondary);

        mSingle = getIntent().getBooleanExtra(EXTRA_SINGLE, false);
        mStep = savedInstanceState != null
            ? savedInstanceState.getInt(EXTRA_STEP)
            : getIntent().getIntExtra(EXTRA_STEP, STEP_LANGUAGE);

        // Install Claude Code while the user picks a theme (once they chose to install it).
        if (!mSingle && isFirstSteps() && ClaudedroidInstaller.isAccepted(this)
            && !ClaudedroidInstaller.isInstalled() && !ClaudedroidInstaller.get().isRunning())
            ClaudedroidInstaller.get().start(this);

        showStep(mStep);
        // Choosing a theme recreates the screen: stay where the list was, not at the top.
        if (savedInstanceState != null) {
            int scrollY = savedInstanceState.getInt(KEY_SCROLL);
            View scroll = findViewById(R.id.claudedroid_setup_scroll);
            scroll.post(() -> scroll.scrollTo(0, scrollY));
        }
    }

    private static final String KEY_SCROLL = "scroll";

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(EXTRA_STEP, mStep);
        outState.putInt(KEY_SCROLL, findViewById(R.id.claudedroid_setup_scroll).getScrollY());
    }

    @Override
    protected void onResume() {
        super.onResume();
        ClaudedroidSecurity.onResume(this);
        mResumed = true;
        ClaudedroidNotifications.cancelLogin(this);
        if (isFirstSteps()) ClaudedroidInstaller.get().setListener(this);
        if (mStep == STEP_INSTALL && mReady != null) fillReady();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ClaudedroidSecurity.onPause(this);
        mResumed = false;
        if (isFirstSteps()) ClaudedroidInstaller.get().setListener(null);
        // Logging in in the browser: a notification brings the user back here.
        if (mLogin.isRunning()) ClaudedroidNotifications.notifyLoginWaiting(this);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Android lets an app read the clipboard only while it has focus.
        if (hasFocus) pasteCodeFromClipboard();
    }

    /** If the user copied the login code in the browser, sends it without asking to paste it. */
    private void pasteCodeFromClipboard() {
        if (mCodeInput == null || !mLogin.isRunning()) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null || !clipboard.hasPrimaryClip()) return;
        ClipData clip = clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0 || clip.getItemAt(0).getText() == null) return;
        String text = clip.getItemAt(0).getText().toString().trim();
        // Login codes are one long word, with a "#" between the code and the state.
        if (text.length() < 20 || !text.contains("#") || text.matches(".*\\s.*") || text.equals(mLastClipboardCode)) return;
        mLastClipboardCode = text;
        mCodeInput.setText(text);
        mLogin.sendCode(text);
        setStatus(getString(R.string.claudedroid_login_code_auto));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (!isChangingConfigurations()) mLogin.cancel();
    }

    @Override
    public void onBackPressed() {
        if (mInstallingTools) return; // wait for apt to finish
        if (mGuide && mStep == STEP_LOGIN) showLoginOptions();
        else if (!mSingle && mStep == STEP_TOOLS) showStep(STEP_LOGIN);
        else if (!mSingle && (mStep == STEP_THEME || mStep == STEP_INSTALL)) showStep(STEP_LANGUAGE);
        else super.onBackPressed();
    }

    private void showStep(int step) {
        boolean wasFirst = isFirstSteps();
        mStep = step;
        if (wasFirst && !isFirstSteps()) ClaudedroidInstaller.get().setListener(null);
        else if (!wasFirst && isFirstSteps() && mResumed) ClaudedroidInstaller.get().setListener(this);
        mContent.removeAllViews();
        mProgress.setVisibility(View.GONE);
        setStatus(null);
        mSecondary.setVisibility(View.GONE);
        mPrimary.setVisibility(View.VISIBLE);
        mPrimary.setEnabled(true);
        int number = 1;
        while (number < STEP_ORDER.length && STEP_ORDER[number - 1] != step) number++;
        mStepText.setText(mSingle ? "" : getString(R.string.claudedroid_setup_step, number, STEP_COUNT));

        switch (step) {
            case STEP_LANGUAGE: showLanguage(); break;
            case STEP_INSTALL: showInstall(); break;
            case STEP_THEME: showTheme(); break;
            case STEP_LOGIN: showLogin(); break;
            default: showTools(); break;
        }
    }

    /** Language and theme: Claude Code installs in the background meanwhile. */
    private boolean isFirstSteps() {
        return !mSingle && (mStep == STEP_LANGUAGE || mStep == STEP_INSTALL || mStep == STEP_THEME);
    }

    // ---------------------------------------------------------------- step 1: language

    private void showLanguage() {
        mTitle.setText(R.string.claudedroid_setup_language_title);
        mSubtitle.setText(R.string.claudedroid_setup_language_subtitle);
        String current = ClaudedroidLocale.current(this);
        for (String language : ClaudedroidLocale.ALL) {
            boolean selected = language.equals(current);
            View card = card(ClaudedroidLocale.nameOf(language), null, v -> {
                if (language.equals(ClaudedroidLocale.getChosen(this))) return;
                ClaudedroidLocale.set(this, language);
                recreate(); // shows the screen in the new language
            });
            if (selected) {
                card.setBackgroundResource(R.drawable.claudedroid_option_selected);
                // A check at the right of the title.
                TextView title = (TextView) ((LinearLayout) card).getChildAt(0);
                title.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                title.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, getDrawable(R.drawable.claudedroid_ic_check), null);
            }
            mContent.addView(card);
        }
        mPrimary.setText(mSingle ? R.string.claudedroid_setup_done : R.string.claudedroid_setup_continue);
        mPrimary.setOnClickListener(v -> {
            if (ClaudedroidLocale.getChosen(this) == null) ClaudedroidLocale.set(this, current);
            if (mSingle) finish();
            else showStep(ClaudedroidInstaller.isAccepted(this) && !ClaudedroidInstaller.isSkipped(this) ? STEP_THEME : STEP_INSTALL);
        });
    }

    // ---------------------------------------------------------------- step 2: install Claude Code

    /**
     * Claude Code is downloaded from the internet and is not free software: it is installed only
     * if the user chooses it here. "Not now" is as easy as installing: the setup goes on without it.
     */
    /** What the phone has and what it lacks for Claude Code. Again when the user comes back from solving something. */
    private void fillReady() {
        java.util.List<ClaudedroidReady.Line> lines = ClaudedroidReady.check(this);
        mReady.removeAllViews();
        for (ClaudedroidReady.Line line : lines) {
            boolean ok = line.state == ClaudedroidReady.State.OK;
            TextView view = text(14, ClaudedroidTheme.color(this, ok ? R.attr.cdTextSecondary : R.attr.cdText));
            view.setText(line.text);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(0, dp(8), 0, dp(line.settings == null ? 0 : 8));
            view.setCompoundDrawablePadding(dp(10));
            view.setCompoundDrawablesRelative(ClaudedroidViews.small(this, ok ? R.drawable.claudedroid_ic_check
                : line.state == ClaudedroidReady.State.WARNING ? R.drawable.claudedroid_ic_info : R.drawable.claudedroid_ic_close, 0), null,
                line.settings == null ? null : ClaudedroidViews.small(this, R.drawable.claudedroid_ic_settings, R.attr.cdTextSecondary), null);
            if (line.settings != null) view.setOnClickListener(v -> ClaudedroidReady.open(this, line.settings));
            mReady.addView(view, matchWidth());
        }
        mPrimary.setText(ClaudedroidReady.canInstall(lines) ? R.string.claudedroid_setup_install_yes : R.string.claudedroid_ready_anyway);
    }

    private void showInstall() {
        mTitle.setText(R.string.claudedroid_setup_install_title);
        mSubtitle.setText(R.string.claudedroid_setup_install_subtitle);
        LinearLayout ready = (LinearLayout) card(getString(R.string.claudedroid_ready_title), null, null);
        mReady = new LinearLayout(this);
        mReady.setOrientation(LinearLayout.VERTICAL);
        ready.addView(mReady, matchWidth());
        mContent.addView(ready);
        mContent.addView(card(getString(R.string.claudedroid_setup_install_what),
            getString(R.string.claudedroid_setup_install_what_text), null));
        mContent.addView(card(getString(R.string.claudedroid_setup_install_nonfree),
            getString(R.string.claudedroid_setup_install_nonfree_text), null));
        fillReady();
        mPrimary.setOnClickListener(v -> {
            ClaudedroidInstaller.setAccepted(this);
            if (!ClaudedroidInstaller.isInstalled() && !ClaudedroidInstaller.get().isRunning())
                ClaudedroidInstaller.get().start(this);
            showStep(STEP_THEME);
        });
        mSecondary.setVisibility(View.VISIBLE);
        mSecondary.setText(R.string.claudedroid_setup_install_no);
        mSecondary.setOnClickListener(v -> {
            ClaudedroidInstaller.skip(this);
            showStep(STEP_THEME);
        });
    }

    // ---------------------------------------------------------------- step 3: theme

    private void showTheme() {
        mTitle.setText(R.string.claudedroid_setup_theme_title);
        mSubtitle.setText(R.string.claudedroid_setup_theme_subtitle);
        String current = ClaudedroidTheme.get(this);
        for (String theme : ClaudedroidTheme.ALL) mContent.addView(createThemeCard(theme, theme.equals(current)));

        mPrimary.setText(mSingle ? R.string.claudedroid_setup_done : R.string.claudedroid_setup_continue);
        mPrimary.setOnClickListener(v -> {
            if (ClaudedroidTheme.getChosen(this) == null) ClaudedroidTheme.set(this, ClaudedroidTheme.DARK);
            if (mSingle) {
                ClaudedroidTheme.writeClaudeSettings(this);
                finish();
            } else if (ClaudedroidInstaller.isSkipped(this)
                || ClaudedroidInstaller.isInstalled() && !ClaudedroidInstaller.get().isRunning()) {
                showStep(STEP_LOGIN);
            } else {
                // Still installing (or failed): the install screen shows the progress and Retry.
                startActivity(new Intent(this, ClaudedroidInstallActivity.class));
                finish();
            }
        });
    }

    private View createThemeCard(String theme, boolean selected) {
        int background = ClaudedroidTheme.color(this, theme, R.attr.cdBackground);
        int text = ClaudedroidTheme.color(this, theme, R.attr.cdText);
        int secondary = ClaudedroidTheme.color(this, theme, R.attr.cdTextSecondary);
        int track = ClaudedroidTheme.color(this, theme, R.attr.cdTrack);
        int orange = ClaudedroidTheme.accent(this);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(background);
        shape.setCornerRadius(dp(14));
        shape.setStroke(dp(selected ? 2 : 1), selected ? orange : track);
        if (ClaudedroidTheme.isGradient(this, theme)) {
            // Gradient themes show their gradient, with the same border on top.
            shape.setColor(android.graphics.Color.TRANSPARENT);
            ClaudedroidTheme.Backdrop gradient = (ClaudedroidTheme.Backdrop) ClaudedroidTheme.backdrop(this, theme);
            card.setBackground(new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{gradient.corners(dp(14)), shape}));
        } else {
            card.setBackground(shape);
        }
        LinearLayout.LayoutParams params = matchWidth();
        params.bottomMargin = dp(12);
        card.setLayoutParams(params);

        // A small "chat" preview: a user bubble in the theme's colors.
        TextView sample = text(15, text);
        sample.setText("Aa");
        sample.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable bubble = new GradientDrawable();
        bubble.setColor(track);
        bubble.setCornerRadius(dp(12));
        sample.setBackground(bubble);
        sample.setPadding(dp(12), dp(8), dp(12), dp(8));
        card.addView(sample);

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        labelParams.setMarginStart(dp(14));
        TextView name = text(16, text);
        name.setText(ClaudedroidTheme.nameOf(theme));
        name.setTypeface(Typeface.DEFAULT_BOLD);
        labels.addView(name);
        TextView description = text(13, secondary);
        description.setText(themeDescription(theme));
        labels.addView(description);
        card.addView(labels, labelParams);

        if (selected) {
            ImageView check = new ImageView(this);
            check.setImageResource(R.drawable.claudedroid_ic_check);
            card.addView(check, new LinearLayout.LayoutParams(dp(24), dp(24)));
        }

        card.setOnClickListener(v -> {
            if (theme.equals(ClaudedroidTheme.getChosen(this))) return;
            ClaudedroidTheme.set(this, theme);
            recreate(); // shows the whole screen in the new theme
        });
        return card;
    }

    private int themeDescription(String theme) {
        switch (theme) {
            case ClaudedroidTheme.BLACK: return R.string.claudedroid_theme_black_text;
            case ClaudedroidTheme.LIGHT: return R.string.claudedroid_theme_light_text;
            case ClaudedroidTheme.MIDNIGHT: return R.string.claudedroid_theme_midnight_text;
            case ClaudedroidTheme.NEBULA: return R.string.claudedroid_theme_nebula_text;
            case ClaudedroidTheme.AURORA: return R.string.claudedroid_theme_aurora_text;
            case ClaudedroidTheme.SUNSET: return R.string.claudedroid_theme_sunset_text;
            case ClaudedroidTheme.OCEAN: return R.string.claudedroid_theme_ocean_text;
            default: return R.string.claudedroid_theme_dark_text;
        }
    }

    @Override
    public void onProgress(int percent, String label) {
        if (!isFirstSteps() || !ClaudedroidInstaller.get().isRunning()) return;
        setStatus(getString(R.string.claudedroid_setup_installing, percent));
        if (mStep == STEP_INSTALL || mSecondary.getVisibility() == View.VISIBLE) return;
        mSecondary.setVisibility(View.VISIBLE);
        mSecondary.setText(R.string.claudedroid_install_cancel);
        mSecondary.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_install_cancel_title)
            .setMessage(R.string.claudedroid_install_cancel_text)
            .setPositiveButton(R.string.claudedroid_install_cancel, (dialog, which) -> ClaudedroidInstaller.get().cancel())
            .setNegativeButton(R.string.claudedroid_install_keep, null)
            .show());
    }

    @Override
    public void onCancelled() {
        if (!isFirstSteps()) return;
        if (mStep != STEP_INSTALL) mSecondary.setVisibility(View.GONE);
        setStatus(getString(R.string.claudedroid_not_installed));
    }

    @Override
    public void onFinished(boolean success, @Nullable String errorDetail) {
        if (!isFirstSteps()) return;
        if (mStep != STEP_INSTALL) mSecondary.setVisibility(View.GONE); // nothing left to cancel
        setStatus(getString(success ? R.string.claudedroid_setup_installed : R.string.claudedroid_setup_install_failed));
    }

    // ---------------------------------------------------------------- step 4: login

    private void showLogin() {
        mTitle.setText(R.string.claudedroid_setup_login_title);
        mSubtitle.setText(R.string.claudedroid_setup_login_subtitle);
        if (!ClaudedroidInstaller.isInstalled()) {
            // Only Claude Code knows; without it, only an API key can be saved already.
            if (ClaudedroidLogin.hasApiKey()) showLoggedIn();
            else showLoginOptions();
            return;
        }
        mContent.addView(message(getString(R.string.claudedroid_setup_login_checking)));
        mProgress.setVisibility(View.VISIBLE);
        mPrimary.setEnabled(false);
        mPrimary.setVisibility(View.INVISIBLE); // nothing to go on with yet
        mPrimary.setText(R.string.claudedroid_setup_continue);
        mSecondary.setVisibility(View.VISIBLE); // without a connection this can take a while
        mSecondary.setText(R.string.claudedroid_setup_later);
        mSecondary.setOnClickListener(v -> afterLogin());
        ClaudedroidLogin.checkStatus(this, loggedIn -> {
            if (isFinishing() || mStep != STEP_LOGIN) return;
            if (loggedIn) showLoggedIn();
            else showLoginOptions();
        });
    }

    private static final int REQUEST_DRIVE = 1831;

    /** Back from Google Drive with everything recovered: the account too. */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_DRIVE && resultCode == RESULT_OK) recreate(); // in its theme and language, and looks at the account again
    }

    private void showLoggedIn() {
        mContent.removeAllViews();
        mProgress.setVisibility(View.GONE);
        mTitle.setText(R.string.claudedroid_setup_logged_in);
        mSubtitle.setText(R.string.claudedroid_setup_logged_in_text);
        mPrimary.setVisibility(View.VISIBLE);
        mPrimary.setEnabled(true);
        mPrimary.setText(mSingle ? R.string.claudedroid_setup_done : R.string.claudedroid_setup_continue);
        mPrimary.setOnClickListener(v -> afterLogin());
        mSecondary.setVisibility(View.VISIBLE);
        mSecondary.setText(R.string.claudedroid_setup_login_other);
        mSecondary.setOnClickListener(v -> showLoginOptions());
    }

    private void showLoginOptions() {
        mGuide = false;
        mTitle.setText(R.string.claudedroid_setup_login_title);
        mSubtitle.setText(R.string.claudedroid_setup_login_subtitle);
        mLogin.cancel();
        mCodeInput = null;
        mContent.removeAllViews();
        mProgress.setVisibility(View.GONE);
        setStatus(null);
        if (!ClaudedroidInstaller.isInstalled())
            mContent.addView(card(getString(R.string.claudedroid_not_installed),
                getString(R.string.claudedroid_not_installed_login), v -> ClaudedroidInstaller.askInstall(this)));
        mContent.addView(card(getString(R.string.claudedroid_guide_title), getString(R.string.claudedroid_guide_card), v -> showLoginGuide()));
        mContent.addView(card(getString(R.string.claudedroid_login_subscription),
            getString(R.string.claudedroid_login_subscription_text),
            v -> startBrowserLogin(ClaudedroidLogin.SUBSCRIPTION)));
        mContent.addView(card(getString(R.string.claudedroid_login_console),
            getString(R.string.claudedroid_login_console_text),
            v -> startBrowserLogin(ClaudedroidLogin.CONSOLE)));
        mContent.addView(card(getString(R.string.claudedroid_login_api_key),
            getString(R.string.claudedroid_login_api_key_text),
            v -> showApiKey()));
        mContent.addView(card(getString(R.string.claudedroid_login_pc),
            getString(R.string.claudedroid_login_pc_text),
            v -> useFromComputer()));
        if (!mSingle) // in Settings it has its own page
            mContent.addView(card(getString(R.string.claudedroid_login_drive),
                getString(R.string.claudedroid_login_drive_text),
                v -> startActivityForResult(new Intent(this, ClaudedroidSettingsActivity.class)
                    .putExtra(ClaudedroidSettingsActivity.EXTRA_SECTION, ClaudedroidSettingsActivity.SECTION_DRIVE)
                    .putExtra(ClaudedroidSettingsActivity.EXTRA_SETUP, true), REQUEST_DRIVE)), 0);

        mPrimary.setEnabled(false);
        mPrimary.setVisibility(View.INVISIBLE); // nothing to go on with yet
        mPrimary.setText(R.string.claudedroid_setup_continue);
        mSecondary.setVisibility(View.VISIBLE);
        mSecondary.setText(R.string.claudedroid_setup_later);
        mSecondary.setOnClickListener(v -> afterLogin());
    }

    /** Which account is needed and how to get it, for who does not know which option to choose. */
    private void showLoginGuide() {
        mGuide = true;
        mTitle.setText(R.string.claudedroid_guide_title);
        mSubtitle.setText(R.string.claudedroid_guide_subtitle);
        mPrimary.setVisibility(View.VISIBLE);
        mContent.removeAllViews();
        setStatus(null);
        mContent.addView(card(getString(R.string.claudedroid_guide_free_title), getString(R.string.claudedroid_guide_free), null));
        mContent.addView(card(getString(R.string.claudedroid_guide_plan), getString(R.string.claudedroid_guide_plan_text),
            v -> openUrl("https://claude.com/pricing")));
        mContent.addView(card(getString(R.string.claudedroid_guide_console), getString(R.string.claudedroid_guide_console_text),
            v -> openUrl("https://platform.claude.com/settings/billing")));
        TextView how = message(getString(R.string.claudedroid_guide_how));
        how.setTypeface(Typeface.DEFAULT_BOLD);
        mContent.addView(how);
        addSteps(R.string.claudedroid_guide_step_choose, R.string.claudedroid_guide_step_open, R.string.claudedroid_guide_step_account,
            R.string.claudedroid_guide_step_authorize, R.string.claudedroid_guide_step_back);
        mPrimary.setEnabled(true);
        mPrimary.setText(R.string.claudedroid_guide_choose);
        mPrimary.setOnClickListener(v -> showLoginOptions());
        mSecondary.setVisibility(View.GONE);
    }

    /** Numbered, one under the other. */
    private void addSteps(int... steps) {
        for (int i = 0; i < steps.length; i++) {
            LinearLayout row = new LinearLayout(this);
            TextView number = text(15, ClaudedroidTheme.accent(this));
            number.setText(getString(R.string.claudedroid_guide_number, i + 1));
            number.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(number, new LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView step = text(15, ClaudedroidTheme.color(this, R.attr.cdText));
            step.setText(steps[i]);
            row.addView(step, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout.LayoutParams params = matchWidth();
            params.bottomMargin = dp(12);
            mContent.addView(row, params);
        }
    }

    private void startBrowserLogin(String method) {
        if (!ClaudedroidInstaller.isInstalled()) { // Claude Code itself does this login
            ClaudedroidInstaller.askInstall(this);
            return;
        }
        mContent.removeAllViews();
        mProgress.setVisibility(View.VISIBLE);
        addSteps(R.string.claudedroid_guide_step_open, R.string.claudedroid_guide_step_account,
            R.string.claudedroid_guide_step_authorize, R.string.claudedroid_guide_step_back);

        final String[] url = {null};
        Button reopen = outlineButton(R.string.claudedroid_login_open_again);
        reopen.setVisibility(View.GONE);
        reopen.setOnClickListener(v -> openUrl(url[0]));
        mContent.addView(reopen);

        mContent.addView(message(getString(R.string.claudedroid_login_code_help)));
        EditText code = mCodeInput = input(R.string.claudedroid_login_code_hint, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        mContent.addView(code);
        Button send = outlineButton(R.string.claudedroid_login_send_code);
        send.setOnClickListener(v -> {
            if (code.getText().toString().trim().isEmpty()) return;
            mLogin.sendCode(code.getText().toString());
            setStatus(getString(R.string.claudedroid_login_checking_code));
        });
        mContent.addView(send);

        mPrimary.setEnabled(false);
        mPrimary.setVisibility(View.INVISIBLE); // nothing to go on with yet
        mSecondary.setVisibility(View.VISIBLE);
        mSecondary.setText(R.string.claudedroid_chat_cancel);
        mSecondary.setOnClickListener(v -> showLoginOptions());

        mLogin.start(this, method, new ClaudedroidLogin.Listener() {
            @Override
            public void onUrl(String link) {
                url[0] = link;
                reopen.setVisibility(View.VISIBLE);
                openUrl(link);
            }

            @Override
            public void onFinished(boolean success, String detail) {
                mCodeInput = null;
                if (isFinishing() || mStep != STEP_LOGIN) return;
                if (success) {
                    if (!mResumed) ClaudedroidNotifications.notifyLoginDone(ClaudedroidSetupActivity.this);
                    showLoggedIn();
                } else {
                    showLoginOptions();
                    setStatus(getString(R.string.claudedroid_login_failed) + (detail.isEmpty() ? "" : "\n" + detail)
                        + (ClaudedroidLogin.SUBSCRIPTION.equals(method) ? "\n" + getString(R.string.claudedroid_guide_free) : ""));
                }
            }
        });
    }

    private void showApiKey() {
        mLogin.cancel();
        mContent.removeAllViews();
        mContent.addView(message(getString(R.string.claudedroid_login_api_key_help)));
        EditText key = input(R.string.claudedroid_login_api_key_hint, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        mContent.addView(key);

        mPrimary.setVisibility(View.VISIBLE);
        mPrimary.setEnabled(true);
        mPrimary.setText(R.string.claudedroid_login_save);
        mPrimary.setOnClickListener(v -> {
            String value = key.getText().toString().trim();
            if (!value.startsWith("sk-ant-")) {
                setStatus(getString(R.string.claudedroid_login_api_key_invalid));
                return;
            }
            if (ClaudedroidLogin.saveApiKey(value)) showLoggedIn();
            else setStatus(getString(R.string.claudedroid_login_failed));
        });
        mSecondary.setVisibility(View.VISIBLE);
        mSecondary.setText(R.string.claudedroid_chat_cancel);
        mSecondary.setOnClickListener(v -> showLoginOptions());
    }

    /** No Claude account on the phone: the computer's Claude uses it (ClaudedroidPc). */
    private void useFromComputer() {
        mLogin.cancel();
        ClaudedroidPc.setNoAccount(this, true);
        ClaudedroidPc.start(this);
        if (mSingle) {
            startActivity(new Intent(this, ClaudedroidPcActivity.class));
            finish();
        } else {
            showStep(STEP_TOOLS);
        }
    }

    private void afterLogin() {
        mLogin.cancel();
        if (ClaudedroidInstaller.isInstalled())
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_LOGIN_PENDING, false).apply();
        // The account may have changed: the chat starts Claude Code again with its next message.
        ClaudedroidPlan.forget(this);
        ClaudedroidChat.restart();
        if (mSingle) finish();
        else showStep(STEP_TOOLS);
    }

    private void openUrl(@Nullable String url) {
        if (url == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            setStatus(url); // no browser: at least show the link, it can be copied
        }
    }

    // ---------------------------------------------------------------- step 5: tools

    private void showTools() {
        mTitle.setText(R.string.claudedroid_setup_tools_title);
        mSubtitle.setText(R.string.claudedroid_setup_tools_subtitle);
        mToolBoxes.clear();
        boolean firstTime = !isSetupDone(this);
        for (ClaudedroidTools.Tool tool : ClaudedroidTools.TOOLS) {
            boolean installed = tool.isInstalled();
            CheckBox box = new CheckBox(this);
            box.setText(installed ? getString(R.string.claudedroid_tool_installed, tool.name) : tool.name);
            box.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
            box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            box.setButtonTintList(android.content.res.ColorStateList.valueOf(ClaudedroidTheme.accent(this)));
            box.setChecked(installed || (firstTime && tool.recommended));
            box.setEnabled(!installed);
            box.setOnCheckedChangeListener((button, checked) -> updateToolsButton());
            LinearLayout.LayoutParams boxParams = matchWidth();
            boxParams.topMargin = dp(6);
            mContent.addView(box, boxParams);

            TextView description = text(13, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
            description.setText(tool.descriptionRes);
            description.setPadding(dp(32), 0, 0, dp(4));
            mContent.addView(description);
            if (!installed) mToolBoxes.put(tool, box);
        }

        mPrimary.setOnClickListener(v -> {
            List<ClaudedroidTools.Tool> selected = selectedTools();
            if (selected.isEmpty()) finishTools();
            else installTools(selected);
        });
        mSecondary.setVisibility(View.VISIBLE);
        mSecondary.setText(R.string.claudedroid_setup_skip);
        mSecondary.setOnClickListener(v -> finishTools());
        updateToolsButton();
    }

    private List<ClaudedroidTools.Tool> selectedTools() {
        List<ClaudedroidTools.Tool> selected = new ArrayList<>();
        for (Map.Entry<ClaudedroidTools.Tool, CheckBox> entry : mToolBoxes.entrySet())
            if (entry.getValue().isChecked()) selected.add(entry.getKey());
        return selected;
    }

    private void updateToolsButton() {
        int count = selectedTools().size();
        if (count == 0) mPrimary.setText(mSingle ? R.string.claudedroid_setup_done : R.string.claudedroid_setup_finish);
        else mPrimary.setText(getString(R.string.claudedroid_setup_install_count, count));
    }

    private void installTools(List<ClaudedroidTools.Tool> tools) {
        mInstallingTools = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        for (CheckBox box : mToolBoxes.values()) box.setEnabled(false);
        mPrimary.setEnabled(false);
        mSecondary.setVisibility(View.GONE);
        mProgress.setVisibility(View.VISIBLE);
        setStatus(getString(R.string.claudedroid_setup_installing_tools));

        ClaudedroidTools.install(this, tools, new ClaudedroidTools.Listener() {
            @Override
            public void onLine(String line) {
                setStatus(line);
            }

            @Override
            public void onFinished(boolean success) {
                mInstallingTools = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (isFinishing() || isDestroyed()) return;
                if (success) {
                    finishTools();
                } else {
                    showStep(STEP_TOOLS);
                    setStatus(getString(R.string.claudedroid_setup_tools_failed));
                }
            }
        });
    }

    private void finishTools() {
        if (mSingle) {
            finish();
            return;
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_SETUP_DONE, true)
            .putBoolean(KEY_LOGIN_PENDING, !ClaudedroidInstaller.isInstalled() && !ClaudedroidLogin.hasApiKey()
                && !ClaudedroidPc.isNoAccount(this)).apply();
        ClaudedroidTheme.writeClaudeSettings(this);
        startActivity(new Intent(this, ClaudedroidPc.isNoAccount(this) ? ClaudedroidPcActivity.class : ClaudedroidChatActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    // ---------------------------------------------------------------- views

    private void setStatus(@Nullable String text) {
        mStatus.setVisibility(text == null ? View.GONE : View.VISIBLE);
        mStatus.setText(text);
    }

    /** A card with a title and a description; tappable when listener is not null. */
    private View card(String title, @Nullable String description, @Nullable View.OnClickListener listener) {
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
        card.addView(titleView, matchWidth());
        if (description != null) {
            TextView descriptionView = text(13, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
            descriptionView.setText(description);
            card.addView(descriptionView);
        }

        if (listener != null) {
            card.setOnClickListener(listener);
            titleView.setCompoundDrawablePadding(dp(8));
            titleView.setCompoundDrawablesRelative(null, null,
                ClaudedroidViews.small(this, R.drawable.claudedroid_ic_chevron_right, R.attr.cdTextSecondary), null);
        }
        return card;
    }

    private TextView message(String value) {
        TextView view = text(15, ClaudedroidTheme.color(this, R.attr.cdText));
        view.setText(value);
        view.setPadding(0, dp(4), 0, dp(12));
        return view;
    }

    private EditText input(int hintRes, int inputType) {
        EditText input = new EditText(this);
        input.setHint(hintRes);
        input.setInputType(inputType);
        input.setSingleLine(true);
        input.setBackgroundResource(R.drawable.claudedroid_input);
        input.setPadding(dp(18), dp(12), dp(18), dp(12));
        input.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        input.setHintTextColor(ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        LinearLayout.LayoutParams params = matchWidth();
        params.bottomMargin = dp(8);
        input.setLayoutParams(params);
        return input;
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

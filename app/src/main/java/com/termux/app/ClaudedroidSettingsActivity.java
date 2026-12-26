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
import android.widget.ImageView;
import android.view.Gravity;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.BuildConfig;
import com.termux.R;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Claudedroid: settings. Account (log in, log out), appearance (theme, language), projects,
 * tools, terminal and about. Theme, account and tools reuse the setup screen's steps.
 */
public class ClaudedroidSettingsActivity extends Activity {

    /** From the "update ready" notification: opens the installer. */
    static final String EXTRA_INSTALL_UPDATE = "install_update";
    /** The page to show (SECTION_*); none: the list of pages. */
    static final String EXTRA_SECTION = "section";
    static final String SECTION_ACCOUNT = "account", SECTION_CLAUDE = "claude", SECTION_SECURITY = "security", SECTION_APPEARANCE = "appearance",
        SECTION_CHAT = "chat", SECTION_WORK = "work", SECTION_STORAGE = "storage", SECTION_POWER = "power", SECTION_ABOUT = "about", SECTION_DRIVE = "drive";
    /** The Drive page, opened from the setup: only to recover a copy. RESULT_OK when it is done. */
    static final String EXTRA_SETUP = "setup";
    private static final int REQUEST_SECTION = 1813;
    /** A page asks the list under it to close too (back to the chat). */
    private static final int RESULT_CLOSE = RESULT_FIRST_USER;

    static final String REPO_URL = "https://github.com/Tpskevin13/claudedroid";
    private static final String GUIDE_URL = "https://tpskevin13.github.io/claudedroid/";

    private LinearLayout mList;
    /** The page on view (SECTION_*), or null for the list of pages. */
    @Nullable private String mSection;
    private TextView mAccountTitle;
    private TextView mAccountAvatar;
    /** The card the next rows go into (see section()). */
    private LinearLayout mCard;
    private TextView mAccountText;
    private TextView mClaudeVersion;
    /** The Google Drive page, when it is the one on view. */
    @Nullable private ClaudedroidDrivePage mDrive;
    /** In the list of pages: how the copies are. */
    private TextView mDriveText;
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
        ClaudedroidTheme.paintContent(this);
        findViewById(R.id.claudedroid_settings_back).setOnClickListener(v -> finish());
        mList = findViewById(R.id.claudedroid_settings_list);
        mSection = getIntent().getStringExtra(EXTRA_SECTION);
        // The "update ready" notification opens About, where the update is.
        if (mSection == null && getIntent().getBooleanExtra(EXTRA_INSTALL_UPDATE, false)) mSection = SECTION_ABOUT;
        if (mSection != null) ((TextView) findViewById(R.id.claudedroid_settings_header)).setText(pageTitle(mSection));
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ClaudedroidTheme.recreateIfStyleChanged(this)) return;
        ClaudedroidSecurity.onResume(this);
        if (!mTheme.equals(ClaudedroidTheme.get(this)) || !mLanguage.equals(ClaudedroidLocale.current(this))) {
            recreate();
            return;
        }
        if (mAccountTitle != null) refreshAccount();
        if (SECTION_POWER.equals(mSection)) rebuild(); // back from Shizuku or the root manager
        if (mDrive != null) mDrive.onResume();
        if (mDriveText != null) mDriveText.setText(driveStatus());
        sShown = new java.lang.ref.WeakReference<>(this);
        if (mAppStatus != null && sWaitingPermission && sDownloadedApk != null && sDownloadedApk.isFile() && ClaudedroidUpdater.canInstall(this)) {
            mAppStatus.setText(R.string.claudedroid_update_ready);
            installUpdate(sDownloadedApk);
        }
    }

    /**
     * The Claude page: model and effort, the mode new chats start in, the user's
     * profile (.md) and Claude Code's settings.json.
     */
    private void buildClaude() {
        section(0);
        ClaudedroidChat chat = ClaudedroidChat.get(this);
        View model = row(R.drawable.claudedroid_ic_tune, getString(R.string.claudedroid_claude_model), modelSummary(chat), null);
        setClick(model, v -> chooseModel(model.findViewWithTag("text")));
        View mode = row(R.drawable.claudedroid_ic_command, getString(R.string.claudedroid_claude_mode),
            modeName(chat.getDefaultMode()), null);
        setClick(mode, v -> chooseDefaultMode(mode.findViewWithTag("text")));
        View profile = row(R.drawable.claudedroid_ic_instructions, getString(R.string.claudedroid_profile_title),
            ClaudedroidProfile.summary(this), null);
        setClick(profile, v -> ClaudedroidProfile.edit(this,
            () -> profile.<TextView>findViewWithTag("text").setText(ClaudedroidProfile.summary(this))));
        row(R.drawable.claudedroid_ic_code, getString(R.string.claudedroid_claude_settings), "~/.claude/settings.json",
            v -> ClaudedroidClaudeSettings.edit(this));
        row(R.drawable.claudedroid_ic_remote, getString(R.string.claudedroid_pc_title),
            getString(ClaudedroidPc.isRunning() ? R.string.claudedroid_pc_row_on : R.string.claudedroid_pc_row_off),
            v -> startActivity(new Intent(this, ClaudedroidPcActivity.class)));
    }

    private String modelSummary(ClaudedroidChat chat) {
        String effort = ClaudedroidModels.getEffort(this);
        String name = ClaudedroidModels.getChosenName(this);
        if (name.isEmpty()) name = getString(R.string.claudedroid_model_default);
        return name + (effort.isEmpty() || !ClaudedroidModels.getEffortLevels(this).contains(effort) ? "" : " · " + effortName(effort));
    }

    private String effortName(String level) {
        switch (level) {
            case "low": return getString(R.string.claudedroid_effort_low);
            case "medium": return getString(R.string.claudedroid_effort_medium);
            case "high": return getString(R.string.claudedroid_effort_high);
            case "xhigh": return getString(R.string.claudedroid_effort_xhigh);
            case "max": return getString(R.string.claudedroid_effort_max);
            default: return level;
        }
    }

    private String modeName(String mode) {
        switch (mode) {
            case "acceptEdits": return getString(R.string.claudedroid_chat_mode_acceptEdits);
            case "plan": return getString(R.string.claudedroid_chat_mode_plan);
            default: return getString(R.string.claudedroid_chat_mode_default);
        }
    }

    /** The same models and efforts as the chat's model button. */
    private void chooseModel(TextView status) {
        ClaudedroidChat chat = ClaudedroidChat.get(this);
        String current = ClaudedroidModels.getChosen(this);
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_claude_model));
        boolean more = false;
        for (ClaudedroidModels.Model model : ClaudedroidModels.list()) {
            if (model.more && !more) {
                more = true;
                sheet.note(getString(R.string.claudedroid_model_more));
            }
            String name = "default".equals(model.value) && model.description.isEmpty()
                ? getString(R.string.claudedroid_model_default) : model.name;
            sheet.option(name, model.description, model.value.equals(current), () -> {
                chat.setModel(model.value);
                status.setText(modelSummary(chat));
            });
        }
        java.util.List<String> levels = ClaudedroidModels.getEffortLevels(this);
        if (!levels.isEmpty()) {
            String effort = ClaudedroidModels.getEffort(this);
            sheet.note(getString(R.string.claudedroid_effort_title));
            sheet.option(getString(R.string.claudedroid_effort_auto), getString(R.string.claudedroid_effort_auto_text), effort.isEmpty(), () -> {
                chat.setEffort("");
                status.setText(modelSummary(chat));
            });
            for (String level : levels)
                sheet.option(effortName(level), null, level.equals(effort), () -> {
                    chat.setEffort(level);
                    status.setText(modelSummary(chat));
                });
        }
        if (!ClaudedroidModels.isKnown()) {
            sheet.note(getString(R.string.claudedroid_model_loading));
            chat.loadModels();
        } else {
            sheet.note(getString(R.string.claudedroid_model_note));
        }
        sheet.show();
    }

    private void chooseDefaultMode(TextView status) {
        ClaudedroidChat chat = ClaudedroidChat.get(this);
        String current = chat.getDefaultMode();
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_claude_mode));
        String[][] modes = {
            {"default", getString(R.string.claudedroid_mode_default_text)},
            {"acceptEdits", getString(R.string.claudedroid_mode_acceptEdits_text)},
            {"plan", getString(R.string.claudedroid_mode_plan_text)}};
        for (String[] mode : modes)
            sheet.option(modeName(mode[0]), mode[1], mode[0].equals(current), () -> {
                chat.setDefaultMode(mode[0]);
                status.setText(modeName(mode[0]));
            });
        sheet.note(getString(R.string.claudedroid_claude_mode_note));
        sheet.show();
    }

    /** GitHub for git and gh: log in (device code) or out. */
    private void buildGitHub() {
        String user = ClaudedroidGitHub.user();
        View github = row(R.drawable.claudedroid_ic_github, user == null ? getString(R.string.claudedroid_github_connect) : "GitHub · " + user,
            getString(user == null ? R.string.claudedroid_github_connect_text : R.string.claudedroid_github_connected_text), null);
        setClick(github, v -> {
            Runnable refresh = () -> {
                String now = ClaudedroidGitHub.user();
                github.<TextView>findViewWithTag("title").setText(now == null ? getString(R.string.claudedroid_github_connect) : "GitHub · " + now);
                github.<TextView>findViewWithTag("text").setText(now == null ? R.string.claudedroid_github_connect_text : R.string.claudedroid_github_connected_text);
            };
            if (ClaudedroidGitHub.user() == null) ClaudedroidGitHub.login(this, refresh);
            else ClaudedroidGitHub.logout(this, refresh);
        });
    }

    private void build() {
        if (mSection == null) {
            buildMenu();
            return;
        }
        switch (mSection) {
            case SECTION_ACCOUNT: buildAccount(); break;
            case SECTION_CLAUDE: buildClaude(); break;
            case SECTION_SECURITY: buildSecurity(); break;
            case SECTION_APPEARANCE: buildAppearance(); break;
            case SECTION_CHAT: buildChat(); break;
            case SECTION_WORK: buildWork(); break;
            case SECTION_STORAGE: buildStorage(); break;
            case SECTION_POWER: buildPower(); break;
            case SECTION_DRIVE:
                if (mDrive == null) mDrive = new ClaudedroidDrivePage(this, getIntent().getBooleanExtra(EXTRA_SETUP, false));
                mDrive.build();
                break;
            default: buildAbout(); break;
        }
    }

    // ---------------------------------------------------------------- the list of pages

    /** The first screen: the account, then one row per page; each opens its own screen. */
    private void buildMenu() {
        section(0);
        View account = row(0, getString(R.string.claudedroid_setup_login_checking), "…", v -> openSection(SECTION_ACCOUNT));
        mAccountTitle = account.findViewWithTag("title");
        mAccountText = account.findViewWithTag("text");
        mAccountAvatar = account.findViewWithTag("avatar");
        mAccountTitle.setSingleLine(true);
        mAccountTitle.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        mDriveText = menuRow(R.drawable.claudedroid_ic_cloud, SECTION_DRIVE, driveStatus()).findViewWithTag("text");

        section(0);
        menuRow(R.drawable.claudedroid_ic_claudedroid, SECTION_CLAUDE, getString(R.string.claudedroid_page_claude_text));
        menuRow(R.drawable.claudedroid_ic_lock, SECTION_SECURITY, getString(R.string.claudedroid_page_security_text));
        menuRow(R.drawable.claudedroid_ic_theme, SECTION_APPEARANCE, getString(R.string.claudedroid_page_appearance_text));
        menuRow(R.drawable.claudedroid_ic_text, SECTION_CHAT, getString(R.string.claudedroid_page_chat_text));
        menuRow(R.drawable.claudedroid_ic_folder, SECTION_WORK, getString(R.string.claudedroid_page_work_text));
        menuRow(R.drawable.claudedroid_ic_storage, SECTION_STORAGE, getString(R.string.claudedroid_page_storage_text));
        menuRow(R.drawable.claudedroid_ic_key, SECTION_POWER, getString(R.string.claudedroid_page_power_text));

        section(0);
        row(R.drawable.claudedroid_ic_search, getString(R.string.claudedroid_diag_title), getString(R.string.claudedroid_diag_text),
            v -> startActivity(new Intent(this, ClaudedroidDiagnosticsActivity.class)));
        menuRow(R.drawable.claudedroid_ic_info, SECTION_ABOUT, getString(R.string.claudedroid_page_about_text, BuildConfig.VERSION_NAME));
    }

    private View menuRow(int icon, String section, String text) {
        return row(icon, getString(pageTitle(section)), text, v -> openSection(section));
    }

    private String driveStatus() {
        return ClaudedroidDrive.isSignedIn(this) ? ClaudedroidDrive.describe(this) : getString(R.string.claudedroid_page_drive_text);
    }

    private int pageTitle(String section) {
        switch (section) {
            case SECTION_ACCOUNT: return R.string.claudedroid_page_account;
            case SECTION_CLAUDE: return R.string.claudedroid_page_claude;
            case SECTION_SECURITY: return R.string.claudedroid_page_security;
            case SECTION_APPEARANCE: return R.string.claudedroid_page_appearance;
            case SECTION_CHAT: return R.string.claudedroid_page_chat;
            case SECTION_WORK: return R.string.claudedroid_page_work;
            case SECTION_STORAGE: return R.string.claudedroid_page_storage;
            case SECTION_POWER: return R.string.claudedroid_page_power;
            case SECTION_DRIVE: return R.string.claudedroid_page_drive;
            default: return R.string.claudedroid_page_about;
        }
    }

    private void openSection(String section) {
        startActivityForResult(new Intent(this, ClaudedroidSettingsActivity.class).putExtra(EXTRA_SECTION, section), REQUEST_SECTION);
    }

    // ---------------------------------------------------------------- pages

    /** Account: who is logged in, log out, GitHub. */
    private void buildAccount() {
        section(0);
        View account = row(0, getString(R.string.claudedroid_setup_login_checking), "…", v -> openStep(ClaudedroidSetupActivity.STEP_LOGIN));
        mAccountTitle = account.findViewWithTag("title");
        mAccountText = account.findViewWithTag("text");
        mAccountAvatar = account.findViewWithTag("avatar");
        mAccountTitle.setSingleLine(true);
        mAccountTitle.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        mLogout = row(R.drawable.claudedroid_ic_logout, getString(R.string.claudedroid_settings_logout),
            getString(R.string.claudedroid_settings_logout_text), v -> confirmLogout());
        mLogout.<TextView>findViewWithTag("title").setTextColor(ClaudedroidTheme.color(this, R.attr.cdError));
        mLogout.setVisibility(View.GONE);
        buildGitHub();
    }

    private void buildAppearance() {
        section(0);
        row(R.drawable.claudedroid_ic_theme, getString(R.string.claudedroid_menu_theme), getString(ClaudedroidTheme.nameOf(mTheme)),
            v -> openStep(ClaudedroidSetupActivity.STEP_THEME));
        row(R.drawable.claudedroid_ic_language, getString(R.string.claudedroid_settings_language), ClaudedroidLocale.nameOf(mLanguage),
            v -> chooseLanguage());
        View textSize = row(R.drawable.claudedroid_ic_text_size, getString(R.string.claudedroid_options_text_size),
            textSizeName(ClaudedroidOptions.getTextSize(this)), null);
        setClick(textSize, v -> chooseTextSize(textSize.findViewWithTag("text")));
        View usage = row(R.drawable.claudedroid_ic_usage, getString(R.string.claudedroid_options_usage),
            usageName(ClaudedroidOptions.getUsage(this)), null);
        setClick(usage, v -> chooseUsage(usage.findViewWithTag("text")));
        row(R.drawable.claudedroid_ic_code, getString(R.string.claudedroid_style_title), styleStatus(), v -> chooseStyle());
    }

    private void buildChat() {
        section(0);
        toggle(R.drawable.claudedroid_ic_enter, getString(R.string.claudedroid_options_enter),
            getString(R.string.claudedroid_options_enter_text), ClaudedroidOptions.isEnterSends(this), on -> {
                ClaudedroidOptions.setEnterSends(this, on);
                return true;
            });
        toggle(R.drawable.claudedroid_ic_screen, getString(R.string.claudedroid_options_screen),
            getString(R.string.claudedroid_options_screen_text), ClaudedroidOptions.isKeepScreenOn(this), on -> {
                ClaudedroidOptions.setKeepScreenOn(this, on);
                return true;
            });
        toggle(R.drawable.claudedroid_ic_speak, getString(R.string.claudedroid_options_speak),
            getString(R.string.claudedroid_options_speak_text), ClaudedroidOptions.isSpeak(this), on -> {
                ClaudedroidOptions.setSpeak(this, on);
                return true;
            });
        toggle(R.drawable.claudedroid_ic_vibrate, getString(R.string.claudedroid_options_vibrate),
            getString(R.string.claudedroid_options_vibrate_text), ClaudedroidOptions.isVibrate(this), on -> {
                ClaudedroidOptions.setVibrate(this, on);
                return true;
            });

        row(R.drawable.claudedroid_ic_assistant, getString(R.string.claudedroid_assistant_title),
            getString(R.string.claudedroid_assistant_text), v -> openAssistantSettings());
    }

    private void buildWork() {
        section(0);
        ClaudedroidProjects.Project project = ClaudedroidProjects.current(this);
        row(R.drawable.claudedroid_ic_folder, getString(R.string.claudedroid_project_title), project.name + "  ·  " + ClaudedroidToolText.shortenPath(project.path),
            v -> ClaudedroidProjects.showPicker(this, chosen -> {
                if (chosen.id.equals(ClaudedroidChat.get(this).getProject().id)) return;
                ClaudedroidChatActivity.confirmTasksEnd(this, () -> {
                    if (ClaudedroidChat.get(this).switchProject(chosen)) recreate();
                    else Toast.makeText(this, R.string.claudedroid_project_busy, Toast.LENGTH_LONG).show();
                });
            }));
        View limits = row(R.drawable.claudedroid_ic_tune, getString(R.string.claudedroid_limits_title),
            ClaudedroidLimits.describe(this, ClaudedroidLimits.get(this)), null);
        setClick(limits, v -> chooseLimits(limits.findViewWithTag("text")));
        View schedule = row(R.drawable.claudedroid_ic_calendar, getString(R.string.claudedroid_schedule_title), scheduleStatus(), null);
        setClick(schedule, v -> ClaudedroidScheduleSheet.show(this, () -> ((TextView) schedule.findViewWithTag("text")).setText(scheduleStatus())));
        row(R.drawable.claudedroid_ic_usage, getString(R.string.claudedroid_usage_title), getString(R.string.claudedroid_usage_settings_text),
            v -> ClaudedroidUsageActivity.open(this));
        row(R.drawable.claudedroid_ic_tools, getString(R.string.claudedroid_menu_tools), getString(R.string.claudedroid_settings_tools_text),
            v -> openStep(ClaudedroidSetupActivity.STEP_TOOLS));
        row(R.drawable.claudedroid_ic_terminal, getString(R.string.claudedroid_menu_terminal), getString(R.string.claudedroid_settings_terminal_text),
            v -> startActivity(new Intent(this, TermuxActivity.class)));
    }

    private void buildStorage() {
        section(0);
        View storage = row(R.drawable.claudedroid_ic_storage, getString(R.string.claudedroid_storage_files),
            getString(R.string.claudedroid_storage_measuring), null);
        setClick(storage, v -> confirmClearFiles(storage.findViewWithTag("text")));
        measureFiles(storage.findViewWithTag("text"));
        row(R.drawable.claudedroid_ic_share, getString(R.string.claudedroid_backup_title),
            getString(R.string.claudedroid_backup_text), v -> askBackup());
        row(R.drawable.claudedroid_ic_update, getString(R.string.claudedroid_restore_title),
            getString(R.string.claudedroid_restore_text), v -> pickBackup());
    }

    private void buildAbout() {
        section(0);
        if (BuildConfig.SELF_UPDATE) addAppUpdateRows();
        // F-Droid build: F-Droid updates the app (its APKs have F-Droid's signature, not ours).
        else row(R.drawable.claudedroid_ic_info, "Claudedroid " + BuildConfig.VERSION_NAME,
            getString(R.string.claudedroid_update_store), null);
        View version = row(R.drawable.claudedroid_ic_update, getString(R.string.claudedroid_settings_claude_version), "…", v -> confirmClaudeUpdate());
        mClaudeVersion = version.findViewWithTag("text");
        if (sUpdatingClaude) mClaudeVersion.setText(R.string.claudedroid_settings_claude_updating);
        else loadClaudeVersion();
        row(R.drawable.claudedroid_ic_tour, getString(R.string.claudedroid_tutorial_again), getString(R.string.claudedroid_tutorial_again_text), v -> {
            ClaudedroidTutorial.setDone(this, false);
            setResult(RESULT_CLOSE); // the list closes too: the chat, under it, shows the tour
            finish();
        });
        row(R.drawable.claudedroid_ic_book, getString(R.string.claudedroid_settings_guide), GUIDE_URL.replace("https://", ""), v -> openUrl(GUIDE_URL));
        row(R.drawable.claudedroid_ic_code, getString(R.string.claudedroid_settings_source), REPO_URL.replace("https://", ""), v -> openUrl(REPO_URL));
        row(R.drawable.claudedroid_ic_report, getString(R.string.claudedroid_settings_report), getString(R.string.claudedroid_settings_report_text),
            v -> startActivity(new Intent(this, ClaudedroidDiagnosticsActivity.class)));
        row(R.drawable.claudedroid_ic_license, getString(R.string.claudedroid_settings_licenses), getString(R.string.claudedroid_settings_licenses_text),
            v -> openUrl(REPO_URL + "#license-and-credits"));
        row(R.drawable.claudedroid_ic_heart, getString(R.string.claudedroid_settings_support), getString(R.string.claudedroid_settings_support_text),
            v -> openUrl(KOFI_URL));
    }

    /** A row built without an action gets one (and the arrow) afterwards: for rows whose action needs the row's own text. */
    void setClick(View outer, View.OnClickListener listener) {
        LinearLayout row = (LinearLayout) ((LinearLayout) outer).getChildAt(((LinearLayout) outer).getChildCount() - 1);
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        row.setBackgroundResource(ripple.resourceId);
        row.setOnClickListener(listener);
        ImageView arrow = new ImageView(this);
        arrow.setImageDrawable(ClaudedroidTheme.icon(this, R.drawable.claudedroid_ic_chevron_right,
            ClaudedroidTheme.color(this, R.attr.cdTextSecondary)));
        row.addView(arrow, new LinearLayout.LayoutParams(dp(20), dp(20)));
    }

    // ---------------------------------------------------------------- appearance and chat options

    private String textSizeName(int sp) {
        return getString(sp <= ClaudedroidOptions.TEXT_SIZES[0] ? R.string.claudedroid_options_text_small
            : sp >= ClaudedroidOptions.TEXT_SIZES[2] ? R.string.claudedroid_options_text_large : R.string.claudedroid_options_text_normal);
    }

    private void chooseTextSize(TextView status) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_options_text_size));
        int current = ClaudedroidOptions.getTextSize(this);
        for (int sp : ClaudedroidOptions.TEXT_SIZES)
            sheet.option(textSizeName(sp), null, sp == current, () -> {
                ClaudedroidOptions.setTextSize(this, sp);
                status.setText(textSizeName(sp));
            });
        sheet.show();
    }

    private String usageName(String usage) {
        switch (usage) {
            case ClaudedroidOptions.USAGE_TOKENS: return getString(R.string.claudedroid_options_usage_tokens);
            case ClaudedroidOptions.USAGE_COST: return getString(R.string.claudedroid_options_usage_cost);
            case ClaudedroidOptions.USAGE_BOTH: return getString(R.string.claudedroid_options_usage_both);
            default: return getString(R.string.claudedroid_options_usage_none);
        }
    }

    private void chooseLimits(TextView status) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_limits_title));
        String current = ClaudedroidLimits.get(this);
        for (String mode : ClaudedroidLimits.ALL)
            sheet.option(ClaudedroidLimits.describe(this, mode), getString(ClaudedroidLimits.textOf(mode)), mode.equals(current), () -> {
                ClaudedroidLimits.set(this, mode);
                status.setText(ClaudedroidLimits.describe(this, mode));
                ClaudedroidChat.get(this).restart(); // Claude starts again with them at the next message
            });
        sheet.note(getString(R.string.claudedroid_limits_note));
        sheet.show();
    }

    private void chooseUsage(TextView status) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_options_usage));
        String current = ClaudedroidOptions.getUsage(this);
        for (String usage : ClaudedroidOptions.USAGES)
            sheet.option(usageName(usage), null, usage.equals(current), () -> {
                ClaudedroidOptions.setUsage(this, usage);
                status.setText(usageName(usage));
            });
        sheet.note(getString(R.string.claudedroid_options_usage_note));
        sheet.show();
    }

    // ---------------------------------------------------------------- storage

    /** Attachments sent to Claude, camera photos and downloaded updates: copies, safe to delete. */
    private java.util.List<File> fileDirectories() {
        // A set: without the storage permission both attachment folders are the same one.
        return new java.util.ArrayList<>(new java.util.LinkedHashSet<>(java.util.Arrays.asList(
            ClaudedroidImages.getAttachmentsDirectory(), ClaudedroidImages.getPrivateDirectory(),
            new File(getCacheDir(), "camera"), new File(getCacheDir(), "updates"),
            new File(getCacheDir(), "exports"))));
    }

    private void measureFiles(TextView status) {
        new Thread(() -> {
            long size = 0;
            for (File directory : fileDirectories()) size += sizeOf(directory);
            final long total = size;
            runOnUiThread(() -> {
                if (!isDestroyed()) status.setText(getString(R.string.claudedroid_storage_files_text,
                    android.text.format.Formatter.formatShortFileSize(this, total)));
            });
        }, "claudedroid-storage").start();
    }

    private static long sizeOf(File file) {
        if (file.isFile()) return file.length();
        long size = 0;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) size += sizeOf(child);
        return size;
    }

    private static void deleteContents(File directory) {
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) deleteContents(child);
            //noinspection ResultOfMethodCallIgnored
            child.delete();
        }
    }

    private void confirmClearFiles(TextView status) {
        if (ClaudedroidChat.get(this).isBusy()) {
            Toast.makeText(this, R.string.claudedroid_storage_busy, Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this)
            .setMessage(R.string.claudedroid_storage_clear_confirm)
            .setPositiveButton(R.string.claudedroid_history_delete, (d, w) -> new Thread(() -> {
                for (File directory : fileDirectories()) deleteContents(directory);
                sDownloadedApk = null;
                runOnUiThread(() -> {
                    if (!isDestroyed()) measureFiles(status);
                });
            }, "claudedroid-storage-clear").start())
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    // ---------------------------------------------------------------- app update

    private static final String KOFI_URL = "https://ko-fi.com/kevindibella";
    /** True while an update downloads (also if this screen is closed and opened again). */
    private static volatile boolean sDownloading;
    /** The checked APK, kept while this run of the app lasts: tapping again installs it without downloading. */
    @Nullable private static File sDownloadedApk;
    /** Waiting for Android's permission to install apps: back here, the installer opens. */
    private static boolean sWaitingPermission;
    /**
     * The Settings screen on view. The download outlives the screen (a new theme or language
     * builds it again): its progress and end go to the one on view, not to a closed one.
     */
    @Nullable private static java.lang.ref.WeakReference<ClaudedroidSettingsActivity> sShown;
    private TextView mAppStatus;
    @Nullable private ClaudedroidUpdater.Release mLatest;

    @Nullable
    private static ClaudedroidSettingsActivity shown() {
        ClaudedroidSettingsActivity activity = sShown == null ? null : sShown.get();
        return activity == null || activity.isFinishing() || activity.isDestroyed() || activity.mAppStatus == null ? null : activity;
    }

    private void onAppUpdateClicked() {
        if (sDownloading) {
            AtomicBoolean cancel = sCancelDownload;
            new AlertDialog.Builder(this)
                .setTitle(R.string.claudedroid_install_cancel_title)
                .setPositiveButton(R.string.claudedroid_install_cancel, (d, w) -> cancel.set(true))
                .setNegativeButton(R.string.claudedroid_install_keep, null)
                .show();
            return;
        }
        if (sDownloadedApk != null && sDownloadedApk.isFile()) {
            installUpdate(sDownloadedApk); // already downloaded and checked
            return;
        }
        if (mLatest == null) {
            // No answer yet (or no network): ask again.
            mAppStatus.setText(R.string.claudedroid_settings_update_checking);
            checkAppUpdate(mAppStatus);
            return;
        }
        if (!isNewer(mLatest.tag, BuildConfig.VERSION_NAME)) {
            Toast.makeText(this, R.string.claudedroid_update_latest, Toast.LENGTH_SHORT).show();
            return;
        }
        // What is new, then Update.
        String notes = mLatest.notes.replaceFirst("^\\s*#+[^\\n]*\\n", "").trim();
        CharSequence message = notes.isEmpty() ? getString(R.string.claudedroid_update_text)
            : io.noties.markwon.Markwon.create(this).toMarkdown(notes);
        new AlertDialog.Builder(this)
            .setTitle(getString(R.string.claudedroid_update_title, mLatest.tag))
            .setMessage(message)
            .setPositiveButton(R.string.claudedroid_update_button, (d, w) -> downloadUpdate(mLatest))
            .setNegativeButton(R.string.claudedroid_update_later, null)
            .show();
    }

    /** Set to stop the update's download. */
    private static AtomicBoolean sCancelDownload = new AtomicBoolean();

    private void downloadUpdate(ClaudedroidUpdater.Release release) {
        if (sDownloading) return;
        sDownloading = true;
        AtomicBoolean cancel = sCancelDownload = new AtomicBoolean();
        mAppStatus.setText(R.string.claudedroid_update_downloading_start);
        mAppStatus.setTextColor(ClaudedroidTheme.accent(this));
        ClaudedroidUpdater.download(this, release, cancel,
            percent -> {
                ClaudedroidSettingsActivity shown = shown();
                if (shown != null && percent >= 0)
                    shown.mAppStatus.setText(shown.getString(R.string.claudedroid_update_downloading, percent)
                        + "  ·  " + shown.getString(R.string.claudedroid_update_tap_cancel));
            },
            (apk, error) -> {
                sDownloading = false;
                sDownloadedApk = apk;
                ClaudedroidSettingsActivity shown = shown();
                if (apk != null && shown == null) {
                    sWaitingPermission = true; // installed when Settings is on view again
                    return;
                }
                if (shown == null) return;
                if (apk == null && cancel.get()) {
                    shown.showAppUpdate(shown.mAppStatus, release.tag); // offered again
                    return;
                }
                if (apk == null) {
                    shown.mAppStatus.setText(R.string.claudedroid_update_failed);
                    Toast.makeText(shown, shown.getString(R.string.claudedroid_update_failed) + (error == null ? "" : "\n" + error),
                        Toast.LENGTH_LONG).show();
                    return;
                }
                shown.mAppStatus.setText(R.string.claudedroid_update_ready);
                shown.installUpdate(apk);
            });
    }

    private void installUpdate(File apk) {
        if (ClaudedroidUpdater.canInstall(this)) {
            sWaitingPermission = false;
            ClaudedroidUpdater.install(this, apk);
            return;
        }
        // Android asks once to let Claudedroid install apps; back here, the installer opens.
        sWaitingPermission = true;
        mAppStatus.setText(R.string.claudedroid_update_needs_permission);
        new AlertDialog.Builder(this)
            .setMessage(R.string.claudedroid_update_permission)
            .setPositiveButton(R.string.claudedroid_security_open_settings, (d, w) -> ClaudedroidUpdater.askInstallPermission(this))
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    // ---------------------------------------------------------------- account

    private void refreshAccount() {
        // The last answer at once, then Claude Code's (it takes a few seconds).
        JSONObject cached = cachedAccount(this);
        if (cached != null) showAccount(cached);
        ClaudedroidLogin.fetchAccount(this, account -> {
            if (isFinishing() || isDestroyed()) return;
            if (account != null) cache(this).edit().putString(CACHE_ACCOUNT, account.toString()).apply();
            else if (cached != null) return; // no answer (no network?): keep the last one
            showAccount(account);
        });
    }

    private void showAccount(@Nullable JSONObject account) {
        {
            boolean apiKey = ClaudedroidLogin.hasApiKey();
            if (mLogout != null) mLogout.setVisibility(apiKey || account != null && account.optBoolean("loggedIn") ? View.VISIBLE : View.GONE);
            if (apiKey) { // before the account: it is what Claude Code uses, and charges
                mAccountTitle.setText(R.string.claudedroid_login_api_key);
                setAvatar(null);
                mAccountText.setText(R.string.claudedroid_settings_change_account);
            } else if (account != null && account.optBoolean("loggedIn")) {
                String email = field(account, "email");
                mAccountTitle.setText(email.isEmpty() ? getString(R.string.claudedroid_setup_logged_in) : email);
                setAvatar(email.isEmpty() ? "C" : email.substring(0, 1).toUpperCase(java.util.Locale.ROOT));
                mAccountText.setText(describePlan(account));
            } else {
                mAccountTitle.setText(R.string.claudedroid_settings_logged_out);
                setAvatar("?");
                mAccountText.setText(R.string.claudedroid_settings_log_in);
            }
        }
    }

    /** The account's initial, or a key for an API key (letter null). */
    private void setAvatar(@Nullable String letter) {
        mAccountAvatar.setText(letter == null ? "" : letter);
        mAccountAvatar.setCompoundDrawablesRelativeWithIntrinsicBounds(letter == null ? getDrawable(R.drawable.claudedroid_ic_key) : null, null, null, null);
        mAccountAvatar.setPaddingRelative(letter == null ? dp(7) : 0, 0, 0, 0);
    }

    /** A text of the JSON, "" when it is not there or null (optString would say "null"). */
    static String field(JSONObject json, String name) {
        return json.isNull(name) ? "" : json.optString(name);
    }

    private String describePlan(JSONObject account) {
        String plan = field(account, "subscriptionType");
        String method = field(account, "authMethod");
        String text;
        if (!plan.isEmpty()) text = "Claude " + Character.toUpperCase(plan.charAt(0)) + plan.substring(1);
        else if (method.contains("console") || method.contains("api")) text = getString(R.string.claudedroid_login_console);
        else text = getString(R.string.claudedroid_login_subscription);
        return mSection == null ? text : text + "  ·  " + getString(R.string.claudedroid_settings_change_account);
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
            .setMessage(R.string.claudedroid_settings_logout_confirm)
            .setPositiveButton(R.string.claudedroid_settings_logout, (dialog, which) -> {
                mAccountTitle.setText(R.string.claudedroid_settings_logging_out);
                cache(this).edit().remove(CACHE_ACCOUNT).apply();
                ClaudedroidLogin.logout(this, () -> {
                    ClaudedroidChat.get(this).restart();
                    refreshAccount();
                });
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ClaudedroidSecurity.onPause(this);
        if (mDrive != null) mDrive.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (mDrive != null) mDrive.onPermissions(requestCode);
    }

    // ---------------------------------------------------------------- security

    private void buildSecurity() {
        section(0);
        toggle(R.drawable.claudedroid_ic_lock, getString(R.string.claudedroid_security_lock),
            getString(R.string.claudedroid_security_lock_text), ClaudedroidSecurity.isLockOn(this), on -> {
                if (on && !ClaudedroidSecurity.isPhoneLocked(this)) {
                    new AlertDialog.Builder(this)
                        .setMessage(R.string.claudedroid_security_no_lock)
                        .setPositiveButton(R.string.claudedroid_security_open_settings,
                            (d, w) -> startActivity(new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)))
                        .setNegativeButton(R.string.claudedroid_chat_cancel, null)
                        .show();
                    return false;
                }
                ClaudedroidSecurity.setLockOn(this, on);
                if (on) {
                    Toast.makeText(this, R.string.claudedroid_security_lock_on, Toast.LENGTH_LONG).show();
                    recreate(); // the notification options changed with it
                }
                return true;
            });
        TextView[] timeoutText = new TextView[1];
        View timeout = row(R.drawable.claudedroid_ic_timer, getString(R.string.claudedroid_security_timeout),
            timeoutName(ClaudedroidSecurity.getTimeout(this)), v -> chooseTimeout(timeoutText[0]));
        timeoutText[0] = timeout.findViewWithTag("text");
        toggle(R.drawable.claudedroid_ic_eye_off, getString(R.string.claudedroid_security_hide),
            getString(R.string.claudedroid_security_hide_text), ClaudedroidSecurity.isScreenHidden(this), on -> {
                ClaudedroidSecurity.setScreenHidden(this, on);
                ClaudedroidSecurity.onResume(this); // now, on this screen too
                return true;
            });
        toggle(R.drawable.claudedroid_ic_bell, getString(R.string.claudedroid_security_buttons),
            getString(R.string.claudedroid_security_buttons_text), ClaudedroidSecurity.hasNotificationButtons(this), on -> {
                ClaudedroidSecurity.setNotificationButtons(this, on);
                return true;
            });
        toggle(R.drawable.claudedroid_ic_eye_off, getString(R.string.claudedroid_security_private),
            getString(R.string.claudedroid_security_private_text), ClaudedroidSecurity.arePrivateNotifications(this), on -> {
                ClaudedroidSecurity.setPrivateNotifications(this, on);
                return true;
            });
        View delete = row(R.drawable.claudedroid_ic_delete, getString(R.string.claudedroid_security_delete),
            getString(R.string.claudedroid_security_delete_text), v -> new AlertDialog.Builder(this)
                .setMessage(R.string.claudedroid_security_delete_confirm)
                .setPositiveButton(R.string.claudedroid_history_delete, (d, w) -> Toast.makeText(this,
                    ClaudedroidChat.get(this).deleteAllChats() ? R.string.claudedroid_security_deleted : R.string.claudedroid_history_busy,
                    Toast.LENGTH_LONG).show())
                .setNegativeButton(R.string.claudedroid_chat_cancel, null)
                .show());
        delete.<TextView>findViewWithTag("title").setTextColor(ClaudedroidTheme.color(this, R.attr.cdError));
    }

    // ---------------------------------------------------------------- advanced access (root, Shizuku)

    /** Set while Shizuku asks "allow Claudedroid?": it answers on a listener, not on onActivityResult. */
    @Nullable private Runnable mRemoveShizukuListener;

    private void buildPower() {
        section(R.string.claudedroid_power_root_section);
        toggle(R.drawable.claudedroid_ic_key, getString(R.string.claudedroid_power_root), getString(R.string.claudedroid_power_root_text),
            ClaudedroidPower.isRootOn(this), on -> {
                if (on) confirmPower(R.string.claudedroid_power_root_confirm, this::turnRootOn);
                else ClaudedroidPower.setRootOn(this, false);
                return !on; // on: only after the phone gives root
            });

        section(R.string.claudedroid_power_shizuku_section);
        int state = ClaudedroidPower.shizukuState(this);
        toggle(R.drawable.claudedroid_ic_plug, getString(R.string.claudedroid_power_shizuku), getString(R.string.claudedroid_power_shizuku_text),
            ClaudedroidPower.isShizukuOn(this), on -> {
                if (on) turnShizukuOn();
                else ClaudedroidPower.setShizukuOn(this, false);
                return !on;
            });
        row(R.drawable.claudedroid_ic_info, getString(R.string.claudedroid_power_status), getString(shizukuStatus(state)),
            state == ClaudedroidPower.SHIZUKU_UNSUPPORTED || state == ClaudedroidPower.SHIZUKU_READY ? null
                : state == ClaudedroidPower.SHIZUKU_NO_PERMISSION ? v -> turnShizukuOn() : v -> openShizuku());

        TextView note = text(13, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        note.setText(R.string.claudedroid_power_note);
        note.setPadding(dp(32), dp(16), dp(32), 0);
        mList.addView(note);
    }

    /** The page again, with what changed. */
    void rebuild() {
        if (isFinishing() || isDestroyed()) return;
        mList.removeAllViews();
        build();
    }

    private int shizukuStatus(int state) {
        switch (state) {
            case ClaudedroidPower.SHIZUKU_UNSUPPORTED: return R.string.claudedroid_power_shizuku_unsupported;
            case ClaudedroidPower.SHIZUKU_MISSING: return R.string.claudedroid_power_shizuku_missing;
            case ClaudedroidPower.SHIZUKU_STOPPED: return R.string.claudedroid_power_shizuku_stopped;
            case ClaudedroidPower.SHIZUKU_NO_PERMISSION: return R.string.claudedroid_power_shizuku_permission;
            default: return R.string.claudedroid_power_shizuku_ready;
        }
    }

    private void confirmPower(int messageRes, Runnable turnOn) {
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_power_confirm_title)
            .setMessage(messageRes)
            .setPositiveButton(R.string.claudedroid_phone_turn_on, (d, w) -> turnOn.run())
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private void turnRootOn() {
        AlertDialog progress = progressDialog(R.string.claudedroid_power_root_asking);
        Context app = getApplicationContext();
        new Thread(() -> {
            int result = ClaudedroidPower.checkRoot();
            runOnUiThread(() -> {
                if (result == ClaudedroidPower.ROOT_OK) ClaudedroidPower.setRootOn(app, true);
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                rebuild();
                if (result == ClaudedroidPower.ROOT_OK) return;
                new AlertDialog.Builder(this)
                    .setMessage(result == ClaudedroidPower.ROOT_NONE ? R.string.claudedroid_power_root_none : R.string.claudedroid_power_root_denied)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            });
        }, "claudedroid-root-check").start();
    }

    private void turnShizukuOn() {
        int state = ClaudedroidPower.shizukuState(this);
        switch (state) {
            case ClaudedroidPower.SHIZUKU_UNSUPPORTED:
                Toast.makeText(this, shizukuStatus(state), Toast.LENGTH_LONG).show();
                break;
            case ClaudedroidPower.SHIZUKU_MISSING:
            case ClaudedroidPower.SHIZUKU_STOPPED:
                boolean missing = state == ClaudedroidPower.SHIZUKU_MISSING;
                new AlertDialog.Builder(this)
                    .setTitle(shizukuStatus(state))
                    .setMessage(R.string.claudedroid_power_shizuku_steps)
                    .setPositiveButton(missing ? R.string.claudedroid_power_shizuku_get : R.string.claudedroid_power_shizuku_open, (d, w) -> openShizuku())
                    .setNegativeButton(R.string.claudedroid_chat_cancel, null)
                    .show();
                break;
            case ClaudedroidPower.SHIZUKU_NO_PERMISSION:
                confirmPower(R.string.claudedroid_power_shizuku_confirm, this::askShizuku);
                break;
            default:
                confirmPower(R.string.claudedroid_power_shizuku_confirm, () -> {
                    ClaudedroidPower.setShizukuOn(this, true);
                    rebuild();
                });
        }
    }

    /** Shizuku's own "allow Claudedroid?"; if the user allows it, the switch goes on. */
    private void askShizuku() {
        removeShizukuListener();
        rikka.shizuku.Shizuku.OnRequestPermissionResultListener listener = (requestCode, result) -> {
            if (requestCode != ClaudedroidPower.SHIZUKU_REQUEST) return;
            runOnUiThread(() -> {
                removeShizukuListener();
                if (result == android.content.pm.PackageManager.PERMISSION_GRANTED) ClaudedroidPower.setShizukuOn(this, true);
                else Toast.makeText(this, R.string.claudedroid_power_shizuku_denied, Toast.LENGTH_LONG).show();
                rebuild();
            });
        };
        mRemoveShizukuListener = () -> rikka.shizuku.Shizuku.removeRequestPermissionResultListener(listener);
        try {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(listener);
            rikka.shizuku.Shizuku.requestPermission(ClaudedroidPower.SHIZUKU_REQUEST);
        } catch (RuntimeException e) { // Shizuku ended in between
            removeShizukuListener();
            rebuild();
        }
    }

    private void removeShizukuListener() {
        if (mRemoveShizukuListener != null) mRemoveShizukuListener.run();
        mRemoveShizukuListener = null;
    }

    @Override
    protected void onDestroy() {
        removeShizukuListener();
        super.onDestroy();
    }

    private void openShizuku() {
        Intent app = getPackageManager().getLaunchIntentForPackage(ClaudedroidPower.SHIZUKU_PACKAGE);
        if (app != null) startActivity(app);
        else openUrl(ClaudedroidPower.SHIZUKU_URL);
    }

    private String timeoutName(long ms) {
        int[] names = {R.string.claudedroid_security_timeout_0, R.string.claudedroid_security_timeout_1,
            R.string.claudedroid_security_timeout_5, R.string.claudedroid_security_timeout_15};
        for (int i = 0; i < ClaudedroidSecurity.TIMEOUTS.length; i++)
            if (ClaudedroidSecurity.TIMEOUTS[i] == ms) return getString(names[i]);
        return getString(names[0]);
    }

    private void chooseTimeout(TextView status) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_security_timeout));
        long current = ClaudedroidSecurity.getTimeout(this);
        for (long ms : ClaudedroidSecurity.TIMEOUTS)
            sheet.option(timeoutName(ms), null, ms == current, () -> {
                ClaudedroidSecurity.setTimeout(this, ms);
                status.setText(timeoutName(ms));
            });
        sheet.show();
    }

    /** What a switch row does when tapped; false keeps the switch as it was. */
    interface OnToggle {
        boolean toggled(boolean on);
    }

    /** A row with a switch at the end instead of the arrow. */
    void toggle(int icon, String title, String text, boolean checked, OnToggle onToggle) {
        android.widget.Switch swtch = new android.widget.Switch(this);
        swtch.setChecked(checked);
        swtch.setClickable(false); // the whole row toggles it
        swtch.setFocusable(false);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            int[][] states = {{android.R.attr.state_checked}, {}};
            swtch.setThumbTintList(new android.content.res.ColorStateList(states,
                new int[]{ClaudedroidTheme.accent(this), ClaudedroidTheme.color(this, R.attr.cdTextSecondary)}));
            swtch.setTrackTintList(new android.content.res.ColorStateList(states,
                new int[]{ClaudedroidTheme.accent(this), ClaudedroidTheme.color(this, R.attr.cdTrack)}));
        }
        View outer = row(icon, title, text, v -> {
            boolean on = !swtch.isChecked();
            if (onToggle.toggled(on)) swtch.setChecked(on);
        });
        LinearLayout row = (LinearLayout) ((LinearLayout) outer).getChildAt(((LinearLayout) outer).getChildCount() - 1);
        row.removeViewAt(row.getChildCount() - 1); // the arrow
        row.addView(swtch);
    }

    // ---------------------------------------------------------------- appearance

    private void chooseLanguage() {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_settings_language));
        for (String language : ClaudedroidLocale.ALL)
            sheet.option(ClaudedroidLocale.nameOf(language), null, language.equals(mLanguage), () -> setLanguage(language));
        sheet.show();
    }

    private void setLanguage(String language) {
        if (language.equals(mLanguage)) return;
        ClaudedroidLocale.set(this, language);
        recreate();
    }

    // ---------------------------------------------------------------- code injection (style file)

    private String styleStatus() {
        if (!ClaudedroidStyle.file().isFile()) return getString(R.string.claudedroid_style_none);
        if (!ClaudedroidStyle.isEnabled(this)) return getString(R.string.claudedroid_style_off);
        String error = ClaudedroidStyle.error(this);
        if (error != null) return getString(R.string.claudedroid_style_error, error);
        return getString(R.string.claudedroid_style_on);
    }

    private void chooseStyle() {
        boolean exists = ClaudedroidStyle.file().isFile();
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, getString(R.string.claudedroid_style_title))
            .note(getString(R.string.claudedroid_style_text, "~/" + ClaudedroidStyle.FILE))
            .option(getString(R.string.claudedroid_style_ask), getString(R.string.claudedroid_style_ask_text), false, this::askStyle)
            .option(getString(R.string.claudedroid_style_edit), getString(R.string.claudedroid_style_edit_text), false, this::editStyle);
        if (exists) {
            boolean on = ClaudedroidStyle.isEnabled(this);
            sheet.option(getString(on ? R.string.claudedroid_style_turn_off : R.string.claudedroid_style_turn_on), null, false, () -> {
                ClaudedroidStyle.setEnabled(this, !on);
                recreate();
            });
            sheet.option(getString(R.string.claudedroid_style_delete), null, false, () -> new AlertDialog.Builder(this)
                .setMessage(R.string.claudedroid_style_delete_confirm)
                .setPositiveButton(R.string.claudedroid_style_delete, (d, w) -> {
                    //noinspection ResultOfMethodCallIgnored
                    ClaudedroidStyle.file().delete();
                    recreate();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());
        }
        sheet.show();
    }

    /** A new chat with the request already written: the user only adds what they want. */
    private void askStyle() {
        ClaudedroidStyle.setEnabled(this, true);
        startActivity(new Intent(this, ClaudedroidChatActivity.class)
            .putExtra(ClaudedroidChatActivity.EXTRA_NEW_CHAT, true)
            .putExtra(ClaudedroidChatActivity.EXTRA_SHARED_TEXT, ClaudedroidStyle.prompt(this)));
    }

    /** The file in a text box; saved only when it is valid JSON. */
    private void editStyle() {
        java.io.File file = ClaudedroidStyle.file();
        String current = file.isFile() ? ClaudedroidTheme.readFile(file) : ClaudedroidStyle.example();
        android.widget.EditText editor = new android.widget.EditText(this);
        editor.setText(current);
        editor.setTypeface(android.graphics.Typeface.MONOSPACE);
        editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        editor.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setHorizontallyScrolling(true);
        editor.setMinLines(8);
        editor.setMaxLines(16);
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(editor);
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_style_edit)
            .setView(box)
            .setPositiveButton(R.string.claudedroid_style_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String text = editor.getText().toString().trim();
            try {
                new org.json.JSONObject(text);
            } catch (org.json.JSONException e) {
                editor.setError(getString(R.string.claudedroid_style_invalid));
                return;
            }
            ClaudedroidTheme.writeFile(file, text + "\n");
            ClaudedroidStyle.setEnabled(this, true);
            dialog.dismiss();
            String error = ClaudedroidStyle.error(this);
            if (error != null) Toast.makeText(this, getString(R.string.claudedroid_style_error, error), Toast.LENGTH_LONG).show();
            recreate();
        }));
        dialog.show();
    }

    // ---------------------------------------------------------------- about

    /** Claudedroid's version, with the update from GitHub and the automatic update (not in F-Droid builds). */
    private void addAppUpdateRows() {
        View app = row(R.drawable.claudedroid_ic_info, "Claudedroid " + BuildConfig.VERSION_NAME, getString(R.string.claudedroid_settings_update_checking),
            null);
        mAppStatus = app.findViewWithTag("text");
        setClick(app, v -> onAppUpdateClicked());
        // A download from an earlier visit or from the automatic update.
        if (!sDownloading && (sDownloadedApk == null || !sDownloadedApk.isFile())) sDownloadedApk = ClaudedroidUpdater.downloaded(this);
        if (sDownloading) mAppStatus.setText(R.string.claudedroid_update_downloading_start);
        else if (sDownloadedApk != null && sDownloadedApk.isFile()) mAppStatus.setText(R.string.claudedroid_update_downloaded);
        else checkAppUpdate(mAppStatus);
        toggle(R.drawable.claudedroid_ic_timer, getString(R.string.claudedroid_update_auto),
            getString(R.string.claudedroid_update_auto_text), ClaudedroidUpdater.isAuto(this), on -> {
                ClaudedroidUpdater.setAuto(this, on);
                if (on) Toast.makeText(this, R.string.claudedroid_update_auto_on, Toast.LENGTH_LONG).show();
                return true;
            });
        // Tapped the "update ready" notification.
        if (getIntent().getBooleanExtra(EXTRA_INSTALL_UPDATE, false)) {
            getIntent().removeExtra(EXTRA_INSTALL_UPDATE);
            if (sDownloadedApk != null && sDownloadedApk.isFile()) {
                mAppStatus.setText(R.string.claudedroid_update_ready);
                installUpdate(sDownloadedApk);
            }
        }
    }

    /** Asks GitHub for the latest release and says whether it is newer than this one (the last answer at once). */
    private void checkAppUpdate(TextView status) {
        String cached = cache(this).getString(CACHE_LATEST, null);
        if (cached != null) showAppUpdate(status, cached);
        new Thread(() -> {
            ClaudedroidUpdater.Release release = ClaudedroidUpdater.fetchLatest();
            String tag = release == null || release.tag.isEmpty() ? null : release.tag;
            if (tag != null) cache(this).edit().putString(CACHE_LATEST, tag).apply();
            runOnUiThread(() -> mLatest = release);
            runOnUiThread(() -> {
                if (isDestroyed() || tag == null && cached != null) return;
                showAppUpdate(status, tag);
            });
        }, "claudedroid-app-update").start();
    }

    private void showAppUpdate(TextView status, @Nullable String tag) {
        if (tag == null) status.setText(R.string.claudedroid_settings_update_unknown);
        else if (isNewer(tag, BuildConfig.VERSION_NAME)) {
            status.setText(getString(R.string.claudedroid_settings_update_available, tag));
            status.setTextColor(ClaudedroidTheme.accent(this));
        } else status.setText(R.string.claudedroid_settings_update_none);
    }

    /** The tag of the latest Claudedroid release on GitHub, or null. Not on the main thread. */
    @Nullable
    static String fetchLatestTag() {
        ClaudedroidUpdater.Release release = ClaudedroidUpdater.fetchLatest();
        return release == null || release.tag.isEmpty() ? null : release.tag;
    }

    static boolean isNewer(String tag, String current) {
        return ClaudedroidUpdater.isNewer(tag, current);
    }

    /** True while "claude --update-now" runs (also if this screen is closed and opened again). */
    private static volatile boolean sUpdatingClaude;

    private void confirmClaudeUpdate() {
        if (sUpdatingClaude) return;
        if (!ClaudedroidInstaller.isInstalled()) {
            ClaudedroidInstaller.askInstall(this);
            return;
        }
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
     * version with its next message. An older installer is renewed first: that does not come with
     * the new version.
     */
    private void updateClaude() {
        sUpdatingClaude = true;
        mClaudeVersion.setText(R.string.claudedroid_settings_claude_updating);
        Context app = getApplicationContext();
        new Thread(() -> {
            String last = "";
            int exitCode = -1;
            try {
                Process process = ClaudedroidProcess.startBash(app, true, "-c",
                    (ClaudedroidInstaller.isOutdated() ? "bash \"$1\" </dev/null; " : "") + "exec claude --update-now --version",
                    "bash", ClaudedroidSetup.getInstallScript().getAbsolutePath());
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
                if (success) {
                    cache(app).edit().putString(CACHE_VERSION, result).apply();
                    mClaudeVersion.setText(result);
                }
                else mClaudeVersion.setText(getString(R.string.claudedroid_settings_claude_update_failed) + (result.isEmpty() ? "" : "\n" + result));
            });
        }, "claudedroid-claude-update").start();
    }

    private void loadClaudeVersion() {
        if (!ClaudedroidInstaller.isInstalled()) {
            mClaudeVersion.setText(R.string.claudedroid_not_installed_tap);
            return;
        }
        String cached = cache(this).getString(CACHE_VERSION, null);
        if (cached != null) mClaudeVersion.setText(cached + "  ·  " + getString(R.string.claudedroid_settings_claude_tap_update));
        new Thread(() -> {
            String version = readClaudeVersion(this);
            if (!version.isEmpty()) cache(this).edit().putString(CACHE_VERSION, version).apply();
            else if (cached != null) return;
            final String text = version.isEmpty() ? getString(R.string.claudedroid_settings_unknown)
                : version + "  ·  " + getString(R.string.claudedroid_settings_claude_tap_update);
            runOnUiThread(() -> {
                if (!isDestroyed()) mClaudeVersion.setText(text);
            });
        }, "claudedroid-version").start();
    }

    /** "2.1.348 (Claude Code)", or "" if it does not answer. Not on the main thread. */
    static String readClaudeVersion(Context context) {
        if (!ClaudedroidInstaller.isInstalled()) return "";
        {
            String version = "";
            try {
                Process process = ClaudedroidProcess.startBash(context, true, "-c", "exec claude --version");
                process.getOutputStream().close();
                try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line = reader.readLine();
                    if (line != null) version = line.trim();
                }
                process.waitFor();
            } catch (Exception ignored) {}
            return version;
        }
    }

    // ---------------------------------------------------------------- cache

    /*
     * The account, Claude Code's version and the latest release take seconds to find out: the
     * screen shows the last answers at once and updates them when the new ones arrive. The chat
     * fills the cache in the background the first time (prefetch), so Settings opens complete.
     */
    private static final String CACHE_FILE = "claudedroid_settings_cache";
    private static final String CACHE_ACCOUNT = "account";
    private static final String CACHE_VERSION = "claude_version";
    private static final String CACHE_LATEST = "latest_tag";
    private static boolean sPrefetched;

    static android.content.SharedPreferences cache(Context context) {
        return context.getSharedPreferences(CACHE_FILE, Context.MODE_PRIVATE);
    }

    /** Another account came with a copy: it is asked again. */
    static void forgetAccount(Context context) {
        cache(context).edit().remove(CACHE_ACCOUNT).apply();
        sPrefetched = false;
    }

    /** The last account Claude Code gave (logged in or not), or null. */
    @Nullable
    static JSONObject cachedAccount(Context context) {
        String json = cache(context).getString(CACHE_ACCOUNT, null);
        try {
            return json == null ? null : new JSONObject(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** Once per app start: fills what the cache does not have yet, in the background. */
    static void prefetch(Context context) {
        if (sPrefetched) return;
        sPrefetched = true;
        Context app = context.getApplicationContext();
        android.content.SharedPreferences cache = cache(app);
        ClaudedroidLogin.fetchAccount(app, account -> {
            if (account != null) cache.edit().putString(CACHE_ACCOUNT, account.toString()).apply();
        });
        new Thread(() -> {
            String version = readClaudeVersion(app);
            if (!version.isEmpty()) cache.edit().putString(CACHE_VERSION, version).apply();
            String tag = fetchLatestTag();
            if (tag != null) cache.edit().putString(CACHE_LATEST, tag).apply();
        }, "claudedroid-prefetch").start();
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

    // ---------------------------------------------------------------- backup

    private static final int REQUEST_BACKUP = 1811;
    private static final int REQUEST_RESTORE = 1812;
    /** Like REQUEST_BACKUP, for one that has to be closed with {@link #mBackupPassword}. */
    private static final int REQUEST_BACKUP_CLOSED = 1814;
    private static final String STATE_BACKUP_PROJECTS = "backup_projects";
    /** The backup being saved includes the projects' files. */
    private boolean mBackupProjects;
    /** Only in memory: if Android closes the app while the user chooses where to save, the backup is not made. */
    @Nullable private String mBackupPassword;

    /** What goes in the backup, then where to save it (the phone, Drive...). */
    private void askBackup() {
        android.widget.CheckBox projects = new android.widget.CheckBox(this), close = new android.widget.CheckBox(this);
        projects.setText(R.string.claudedroid_backup_projects);
        projects.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        close.setText(R.string.claudedroid_backup_close);
        close.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        android.widget.EditText first = passwordField(R.string.claudedroid_drive_password_hint), second = passwordField(R.string.claudedroid_drive_password_repeat);
        TextView warning = text(13, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        warning.setText(R.string.claudedroid_backup_close_text);
        LinearLayout password = new LinearLayout(this);
        password.setOrientation(LinearLayout.VERTICAL);
        password.addView(first);
        password.addView(second);
        password.addView(warning);
        password.setVisibility(View.GONE);
        close.setOnCheckedChangeListener((view, checked) -> {
            password.setVisibility(checked ? View.VISIBLE : View.GONE);
            if (checked) first.requestFocus();
        });
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(projects);
        box.addView(close);
        box.addView(password);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_backup_title)
            .setMessage(R.string.claudedroid_backup_message)
            .setView(scroll)
            .setPositiveButton(R.string.claudedroid_backup_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show();
        // Set apart from the builder: the dialog stays when the passwords are not right.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String chosen = close.isChecked() ? first.getText().toString() : null;
            if (chosen != null && chosen.length() < ClaudedroidDrive.MIN_PASSWORD) {
                first.setError(getString(R.string.claudedroid_drive_password_short));
            } else if (chosen != null && !chosen.equals(second.getText().toString())) {
                second.setError(getString(R.string.claudedroid_drive_password_different));
            } else {
                dialog.dismiss();
                chooseBackupPlace(projects.isChecked(), chosen);
            }
        });
    }

    private void chooseBackupPlace(boolean projects, @Nullable String password) {
        mBackupProjects = projects;
        mBackupPassword = password;
        String date = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(password == null ? "application/zip" : "application/octet-stream") // closed, no other app can open it
            .putExtra(Intent.EXTRA_TITLE, "claudedroid-backup-" + date + (password == null ? ".zip" : ".cdvault"));
        try {
            startActivityForResult(intent, password == null ? REQUEST_BACKUP : REQUEST_BACKUP_CLOSED);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, R.string.claudedroid_backup_failed, Toast.LENGTH_LONG).show();
        }
    }

    private android.widget.EditText passwordField(int hint) {
        android.widget.EditText field = new android.widget.EditText(this);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setHint(hint);
        field.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        field.setHintTextColor(ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        return field;
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(STATE_BACKUP_PROJECTS, mBackupProjects); // Android can close this screen while the user chooses the place
    }

    @Override
    protected void onRestoreInstanceState(Bundle state) {
        super.onRestoreInstanceState(state);
        mBackupProjects = state.getBoolean(STATE_BACKUP_PROJECTS);
    }

    private void pickBackup() {
        if (ClaudedroidChat.get(this).isBusy()) {
            Toast.makeText(this, R.string.claudedroid_history_busy, Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        try {
            startActivityForResult(intent, REQUEST_RESTORE);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, R.string.claudedroid_restore_failed, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_SECTION) {
            if (resultCode == RESULT_CLOSE) finish();
            return;
        }
        if (mDrive != null) {
            mDrive.onActivityResult(requestCode, resultCode, data);
            return;
        }
        Uri uri = data == null ? null : data.getData();
        if (resultCode != RESULT_OK || uri == null) {
            mBackupPassword = null;
            return;
        }
        if (requestCode == REQUEST_BACKUP) saveBackup(uri, null);
        else if (requestCode == REQUEST_BACKUP_CLOSED) saveClosedBackup(uri);
        else if (requestCode == REQUEST_RESTORE) checkBackup(uri);
    }

    private void saveClosedBackup(Uri uri) {
        String password = mBackupPassword;
        mBackupPassword = null;
        if (password != null) {
            saveBackup(uri, password);
            return;
        }
        // Never one without the password that was asked for. Only the empty file just made is deleted: it can be an older backup.
        new Thread(() -> {
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null || in.read() != -1) return;
            } catch (Exception e) {
                return;
            }
            deleteDocument(uri);
        }).start();
        Toast.makeText(this, R.string.claudedroid_backup_failed, Toast.LENGTH_LONG).show();
    }

    /** A backup that could not be written whole: nobody should trust it later. */
    private void deleteDocument(Uri uri) {
        try {
            android.provider.DocumentsContract.deleteDocument(getContentResolver(), uri);
        } catch (Exception ignored) {} // where it is does not let the app delete it
    }

    private void saveBackup(Uri uri, @Nullable String password) {
        AlertDialog progress = progressDialog(R.string.claudedroid_backup_saving);
        boolean projects = mBackupProjects;
        Context app = getApplicationContext();
        new Thread(() -> {
            String message;
            boolean started = false;
            // "wt": over an older and longer backup, "w" alone leaves the end of the older one since Android 10.
            try (java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new java.io.IOException("No stream");
                started = true;
                java.io.OutputStream target = new java.io.BufferedOutputStream(out);
                if (password != null) target = ClaudedroidVault.close(target, ClaudedroidVault.newKey(password));
                ClaudedroidBackup.Saved saved = ClaudedroidBackup.write(app, target, projects);
                message = getString(R.string.claudedroid_backup_done,
                    getResources().getQuantityString(R.plurals.claudedroid_count_chats, saved.chats, saved.chats),
                    android.text.format.Formatter.formatShortFileSize(app, saved.bytes));
            } catch (Exception e) {
                com.termux.shared.logger.Logger.logStackTraceWithMessage("ClaudedroidSettings", "Backup failed", e);
                message = null;
            }
            if (message == null && started) deleteDocument(uri);
            String result = message != null ? message : getString(R.string.claudedroid_backup_failed);
            runOnUiThread(() -> {
                if (!isDestroyed()) progress.dismiss();
                Toast.makeText(app, result, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    /** Where a backup is read from: twice, to say what it has and to restore it. */
    private interface BackupSource {
        java.io.InputStream open() throws Exception;
    }

    /** One with a password is copied here to be read: it has to be checked to its end first. */
    private java.io.File closedBackup() {
        return new java.io.File(getCacheDir(), "restoring.cdvault");
    }

    private void checkBackup(Uri uri) {
        BackupSource source = () -> {
            java.io.InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) throw new java.io.IOException("No stream");
            return new java.io.BufferedInputStream(in);
        };
        AlertDialog progress = progressDialog(R.string.claudedroid_drive_checking);
        new Thread(() -> {
            boolean closed = false;
            byte[] header = new byte[ClaudedroidVault.HEADER];
            try (java.io.InputStream in = source.open()) {
                new java.io.DataInputStream(in).readFully(header);
                closed = ClaudedroidVault.isClosed(header);
                if (closed) try (java.io.OutputStream copy = new java.io.FileOutputStream(closedBackup())) {
                    copy.write(header);
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) copy.write(buffer, 0, read);
                }
            } catch (Exception e) { // too short, or it cannot be read: it is not one
                com.termux.shared.logger.Logger.logStackTraceWithMessage("ClaudedroidSettings", "Could not read the backup", e);
                closed = false;
                deleteClosedBackup();
            }
            boolean locked = closed;
            ClaudedroidBackup.Summary found = closed ? null : summary(source);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    deleteClosedBackup();
                    return;
                }
                progress.dismiss();
                if (locked) askBackupPassword(header, false);
                else confirmRestore(source, found);
            });
        }).start();
    }

    @Nullable
    private static ClaudedroidBackup.Summary summary(BackupSource source) {
        try (java.io.InputStream in = source.open()) {
            return ClaudedroidBackup.read(in);
        } catch (Exception e) {
            return null;
        }
    }

    private void deleteClosedBackup() {
        //noinspection ResultOfMethodCallIgnored
        closedBackup().delete();
    }

    private void askBackupPassword(byte[] header, boolean wrong) {
        android.widget.EditText field = passwordField(R.string.claudedroid_drive_password_hint);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(field);
        if (wrong) field.setError(getString(R.string.claudedroid_drive_password_wrong));
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_drive_password_ask)
            .setView(box)
            .setPositiveButton(R.string.claudedroid_drive_continue, (d, w) -> openClosedBackup(header, field.getText().toString()))
            .setNegativeButton(android.R.string.cancel, (d, w) -> deleteClosedBackup())
            .setOnCancelListener(d -> deleteClosedBackup())
            .show();
        field.requestFocus();
    }

    private void openClosedBackup(byte[] header, String password) {
        if (password.isEmpty()) {
            askBackupPassword(header, true);
            return;
        }
        AlertDialog progress = progressDialog(R.string.claudedroid_drive_checking);
        java.io.File file = closedBackup();
        new Thread(() -> {
            ClaudedroidVault.Key opened = null;
            boolean damaged = false;
            try {
                opened = ClaudedroidVault.open(password, header);
            } catch (java.security.GeneralSecurityException e) {
                damaged = true;
            }
            ClaudedroidVault.Key key = opened;
            boolean broken = damaged;
            BackupSource source = () -> ClaudedroidVault.open(file, key);
            ClaudedroidBackup.Summary found = key == null ? null : summary(source);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    deleteClosedBackup();
                    return;
                }
                progress.dismiss();
                if (key == null && !broken) askBackupPassword(header, true);
                else confirmRestore(source, found);
            });
        }).start();
    }

    /** Says what the backup has and asks before replacing the chats and settings with it. @param found null: it is not one */
    private void confirmRestore(BackupSource source, @Nullable ClaudedroidBackup.Summary found) {
        if (found == null) {
            deleteClosedBackup();
            Toast.makeText(this, R.string.claudedroid_restore_not_backup, Toast.LENGTH_LONG).show();
            return;
        }
        String date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            .format(new java.util.Date(found.date));
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_restore_title)
            .setMessage(getString(R.string.claudedroid_restore_confirm, date, found.version,
                getResources().getQuantityString(R.plurals.claudedroid_count_chats, found.chats, found.chats),
                getResources().getQuantityString(R.plurals.claudedroid_count_projects, found.projects, found.projects))
                + (found.projectFiles ? "\n\n" + getString(R.string.claudedroid_restore_with_files) : ""))
            .setPositiveButton(R.string.claudedroid_restore_button,
                (d, w) -> ClaudedroidChatActivity.confirmTasksEnd(this, () -> restoreBackup(source)))
            .setNegativeButton(android.R.string.cancel, (d, w) -> deleteClosedBackup())
            .setOnCancelListener(d -> deleteClosedBackup())
            .show();
    }

    private void restoreBackup(BackupSource source) {
        // It ends first, with what it had in the background: it would write over what is restored.
        if (!ClaudedroidChat.get(this).stopToRestore()) {
            deleteClosedBackup();
            Toast.makeText(this, R.string.claudedroid_history_busy, Toast.LENGTH_LONG).show();
            return;
        }
        AlertDialog progress = progressDialog(R.string.claudedroid_restore_working);
        Context app = getApplicationContext();
        new Thread(() -> {
            int result;
            boolean broken = false;
            try {
                Thread.sleep(ClaudedroidDrive.sWait); // Claude Code writes its own files when it ends: before they are replaced
            } catch (InterruptedException ignored) {}
            try (java.io.InputStream in = source.open()) {
                result = ClaudedroidBackup.restore(app, in);
            } catch (Exception e) {
                com.termux.shared.logger.Logger.logStackTraceWithMessage("ClaudedroidSettings", "Restore failed", e);
                result = ClaudedroidBackup.NOT_BACKUP;
                broken = true;
            }
            deleteClosedBackup();
            int missing = result;
            boolean halfWay = broken;
            runOnUiThread(() -> {
                if (!isDestroyed()) progress.dismiss();
                // Half way too: what the app had open would be saved over what did come back.
                if (missing != ClaudedroidBackup.NOT_BACKUP || halfWay) {
                    ClaudedroidChat.reload(app);
                    ClaudedroidSchedule.reschedule(app);
                } else {
                    ClaudedroidChat.get(app).restoreCancelled();
                }
                if (missing == ClaudedroidBackup.NOT_BACKUP) {
                    Toast.makeText(app, getString(R.string.claudedroid_restore_failed), Toast.LENGTH_LONG).show();
                    return;
                }
                String text = getString(R.string.claudedroid_restore_done);
                if (missing > 0) text += "\n" + getResources().getQuantityString(R.plurals.claudedroid_drive_missing, missing, missing);
                if (!ClaudedroidSchedule.list().isEmpty()) text += "\n" + getString(R.string.claudedroid_restore_tasks_off);
                Toast.makeText(app, text, Toast.LENGTH_LONG).show();
                if (!isDestroyed()) recreate(); // theme, language and the rows follow the restored settings
            });
        }).start();
    }

    /** A dialog with a turning circle while a backup is saved or restored. */
    AlertDialog progressDialog(int messageRes) {
        LinearLayout content = new LinearLayout(this);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(dp(24), dp(22), dp(24), dp(22));
        android.widget.ProgressBar spinner = new android.widget.ProgressBar(this);
        content.addView(spinner, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView text = text(15, ClaudedroidTheme.color(this, R.attr.cdText));
        text.setText(messageRes);
        text.setPadding(dp(16), 0, 0, 0);
        content.addView(text);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(content).setCancelable(false).create();
        dialog.show();
        return dialog;
    }

    /** "2 tasks · next at 09:00" or "None". */
    private String scheduleStatus() {
        java.util.List<ClaudedroidSchedule.Entry> entries = ClaudedroidSchedule.list();
        if (entries.isEmpty()) return getString(R.string.claudedroid_schedule_none);
        long next = Long.MAX_VALUE;
        for (ClaudedroidSchedule.Entry entry : entries) if (entry.enabled) next = Math.min(next, entry.next());
        String count = getResources().getQuantityString(R.plurals.claudedroid_schedule_count, entries.size(), entries.size());
        return next == Long.MAX_VALUE ? count : count + " · " + getString(R.string.claudedroid_schedule_next,
            android.text.format.DateUtils.formatDateTime(this, next, android.text.format.DateUtils.FORMAT_SHOW_TIME
                | (android.text.format.DateUtils.isToday(next) ? 0 : android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY)));
    }

    /**
     * The phone's settings for the assistant app (holding the home button): Claudedroid can be
     * chosen there on phones that list assistant apps that are not voice services.
     */
    private void openAssistantSettings() {
        Toast.makeText(this, R.string.claudedroid_assistant_hint, Toast.LENGTH_LONG).show();
        for (String action : new String[]{android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS,
            "android.settings.MANAGE_DEFAULT_APPS_SETTINGS", android.provider.Settings.ACTION_SETTINGS}) {
            try {
                startActivity(new Intent(action));
                return;
            } catch (Exception ignored) {}
        }
    }

    /** A section: its title (0: none, only a gap) and a rounded card that the next rows go into. */
    void scrollUp() {
        findViewById(R.id.claudedroid_settings_scroll).scrollTo(0, 0);
    }

    /** Small gray text under a card. */
    void note(String value) {
        TextView note = text(13, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        note.setText(value);
        note.setLineSpacing(0, 1.15f);
        note.setPadding(dp(32), dp(14), dp(32), dp(8));
        mList.addView(note);
    }

    void section(int titleRes) {
        TextView title = text(13, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        if (titleRes != 0) {
            title.setText(titleRes);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setPadding(dp(32), dp(22), dp(20), dp(8));
        } else title.setHeight(dp(16));
        mList.addView(title);

        mCard = new LinearLayout(this);
        mCard.setOrientation(LinearLayout.VERTICAL);
        mCard.setBackgroundResource(R.drawable.claudedroid_settings_card);
        mCard.setClipToOutline(true); // the rows' ripple keeps the rounded corners
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(16), 0, dp(16), 0);
        mList.addView(mCard, params);
    }

    /**
     * A row of the current card: an icon (0: a circle with a letter, tagged "avatar"), a title,
     * a text and an arrow when tappable. Views tagged "title" and "text".
     */
    View row(int icon, String titleValue, String textValue, @Nullable View.OnClickListener listener) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        if (mCard.getChildCount() > 0) {
            // A thin line between rows, starting after the icon.
            View divider = new View(this);
            divider.setBackgroundColor(ClaudedroidTheme.color(this, R.attr.cdTrack));
            LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
            dividerParams.setMarginStart(dp(68));
            outer.addView(divider, dividerParams);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(14), dp(12));
        row.setMinimumHeight(dp(64));
        if (listener != null) {
            TypedValue ripple = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            row.setBackgroundResource(ripple.resourceId);
            row.setOnClickListener(listener);
        }

        if (icon != 0) {
            ImageView image = new ImageView(this);
            image.setImageResource(icon);
            image.setBackgroundResource(R.drawable.claudedroid_icon_circle);
            image.setPadding(dp(8), dp(8), dp(8), dp(8));
            row.addView(image, new LinearLayout.LayoutParams(dp(38), dp(38)));
        } else {
            TextView avatar = text(17, ClaudedroidTheme.accent(this));
            avatar.setTypeface(Typeface.DEFAULT_BOLD);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackgroundResource(R.drawable.claudedroid_icon_circle);
            avatar.setTag("avatar");
            row.addView(avatar, new LinearLayout.LayoutParams(dp(38), dp(38)));
        }

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(14), 0, dp(8), 0);
        TextView title = text(16, ClaudedroidTheme.color(this, R.attr.cdText));
        title.setText(titleValue);
        title.setTag("title");
        labels.addView(title);
        TextView text = text(13, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        text.setText(textValue);
        text.setTag("text");
        text.setPadding(0, dp(2), 0, 0);
        text.setVisibility(textValue.isEmpty() ? View.GONE : View.VISIBLE);
        labels.addView(text);
        row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        if (listener != null) {
            ImageView arrow = new ImageView(this);
            arrow.setImageDrawable(ClaudedroidTheme.icon(this, R.drawable.claudedroid_ic_chevron_right,
                ClaudedroidTheme.color(this, R.attr.cdTextSecondary)));
            row.addView(arrow, new LinearLayout.LayoutParams(dp(20), dp(20)));
        }

        outer.addView(row);
        mCard.addView(outer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return outer;
    }

    private TextView text(int sp, int color) {
        TextView view = new TextView(this);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        return view;
    }

    int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

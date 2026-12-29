package com.termux.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.android.PermissionUtils;

import java.util.EnumMap;
import java.util.Map;

/**
 * Claudedroid: Settings > Diagnostics. Checks what Claude needs to work ({@link ClaudedroidDiagnostics}),
 * with a "Fix" button on what fails, and prepares a problem report ({@link ClaudedroidReport}).
 */
public class ClaudedroidDiagnosticsActivity extends Activity {

    private static final int REQUEST_STORAGE = 1820;

    private LinearLayout mCard;
    private TextView mReport;
    private final Map<ClaudedroidDiagnostics.Check, View> mRows = new EnumMap<>(ClaudedroidDiagnostics.Check.class);
    private final Map<ClaudedroidDiagnostics.Check, ClaudedroidDiagnostics.Result> mResults = new EnumMap<>(ClaudedroidDiagnostics.Check.class);
    /** Goes up every time the checks start: answers from the time before are ignored. */
    private int mRun;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase)); // app language
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ClaudedroidTheme.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_claudedroid_settings);
        ClaudedroidTheme.paintContent(this);
        ((TextView) findViewById(R.id.claudedroid_settings_header)).setText(R.string.claudedroid_diag_title);
        findViewById(R.id.claudedroid_settings_back).setOnClickListener(v -> finish());
        LinearLayout list = findViewById(R.id.claudedroid_settings_list);

        ClaudedroidDiagnostics.Cut cut = ClaudedroidDiagnostics.recentCut(this);
        if (cut != null) {
            addCard(list);
            View row = addRow(getString(R.string.claudedroid_cut_title));
            CharSequence when = DateUtils.getRelativeTimeSpanString(ClaudedroidDiagnostics.cutTime(this),
                System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
            show(row, ClaudedroidDiagnostics.State.WARNING, when + " · " + getString(cut.text), null);
        }
        addCard(list);
        for (ClaudedroidDiagnostics.Check check : ClaudedroidDiagnostics.Check.values())
            mRows.put(check, addRow(getString(check.title)));

        list.addView(button(R.string.claudedroid_diag_again, true, v -> runChecks()));
        mReport = button(R.string.claudedroid_settings_report, false, v -> prepareReport());
        list.addView(mReport);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ClaudedroidTheme.recreateIfStyleChanged(this)) return;
        ClaudedroidSecurity.onResume(this);
        runChecks(); // back from fixing something
    }

    @Override
    protected void onPause() {
        super.onPause();
        ClaudedroidSecurity.onPause(this);
    }

    // ---------------------------------------------------------------- checks

    private void runChecks() {
        int run = ++mRun;
        mResults.clear();
        mReport.setEnabled(false); // the report has the results in it
        mReport.setAlpha(0.5f);
        Context app = getApplicationContext();
        for (ClaudedroidDiagnostics.Check check : ClaudedroidDiagnostics.Check.values()) {
            show(mRows.get(check), null, getString(R.string.claudedroid_diag_checking), null);
            new Thread(() -> {
                ClaudedroidDiagnostics.Result result = ClaudedroidDiagnostics.run(app, check);
                runOnUiThread(() -> {
                    if (run != mRun || isDestroyed()) return;
                    mResults.put(check, result);
                    show(mRows.get(check), result.state, result.text,
                        result.state == ClaudedroidDiagnostics.State.OK ? null : () -> fix(check));
                    if (mResults.size() < ClaudedroidDiagnostics.Check.values().length) return;
                    mReport.setEnabled(true);
                    mReport.setAlpha(1);
                });
            }, "claudedroid-check-" + check).start();
        }
    }

    private void fix(ClaudedroidDiagnostics.Check check) {
        switch (check) {
            case CLAUDE:
                if (ClaudedroidInstaller.get().isRunning()) startActivity(new Intent(this, ClaudedroidInstallActivity.class));
                else if (!ClaudedroidInstaller.isInstalled()) ClaudedroidInstaller.askInstall(this);
                else startActivity(new Intent(this, ClaudedroidSettingsActivity.class) // "Claude Code version" downloads it again
                    .putExtra(ClaudedroidSettingsActivity.EXTRA_SECTION, ClaudedroidSettingsActivity.SECTION_ABOUT));
                break;
            case ACCOUNT:
                startActivity(new Intent(this, ClaudedroidSetupActivity.class)
                    .putExtra(ClaudedroidSetupActivity.EXTRA_STEP, ClaudedroidSetupActivity.STEP_LOGIN)
                    .putExtra(ClaudedroidSetupActivity.EXTRA_SINGLE, true));
                break;
            case INTERNET:
                open(new Intent(Settings.ACTION_WIRELESS_SETTINGS));
                break;
            case SYSTEM:
                if (!ClaudedroidDiagnostics.hasBaseSystem()) {
                    ClaudedroidInstaller.get().prepareBase(this);
                    Toast.makeText(this, R.string.claudedroid_diag_system_preparing, Toast.LENGTH_LONG).show();
                    break;
                }
                Context app = getApplicationContext();
                new Thread(() -> {
                    ClaudedroidSetup.setup(app); // copies proot and the scripts again
                    runOnUiThread(() -> { if (!isDestroyed()) runChecks(); });
                }, "claudedroid-fix-system").start();
                break;
            case BATTERY:
                if (PermissionUtils.requestDisableBatteryOptimizations(this) != null) open(appDetails());
                break;
            case CHILDREN:
                fixChildren();
                break;
            case NOTIFICATIONS:
                open(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                    : appDetails());
                break;
            case STORAGE:
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE);
                else open(appDetails());
                break;
            case SPACE:
                open(new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
                break;
        }
    }

    /** With root or Shizuku it is one tap; without them, only a computer can do it. */
    private void fixChildren() {
        Context app = getApplicationContext();
        new Thread(() -> {
            boolean done = ClaudedroidDiagnostics.allowChildren(app);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (done) {
                    runChecks();
                    return;
                }
                String command = "adb shell \"" + ClaudedroidDiagnostics.CHILDREN_COMMAND + "\"";
                new AlertDialog.Builder(this)
                    .setTitle(R.string.claudedroid_diag_children)
                    .setMessage(getString(R.string.claudedroid_diag_children_steps) + "\n\n" + command)
                    .setPositiveButton(R.string.claudedroid_diag_children_copy, (dialog, which) -> ClaudedroidViews.copy(this, "adb", command))
                    .setNeutralButton(R.string.claudedroid_diag_children_developer,
                        (dialog, which) -> open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)))
                    .setNegativeButton(R.string.claudedroid_chat_cancel, null)
                    .show();
            });
        }, "claudedroid-fix-children").start();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_STORAGE || grantResults.length == 0 || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)
            ClaudedroidPermissions.onRuntimePermissionsResult(this); // creates ~/storage
        // Denied for good: Android does not ask any more, only its settings can change it.
        else if (!shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)) open(appDetails());
    }

    private Intent appDetails() {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (Exception e) { // some phones do not have every settings screen
            Toast.makeText(this, R.string.claudedroid_diag_no_screen, Toast.LENGTH_LONG).show();
        }
    }

    // ---------------------------------------------------------------- report

    private void prepareReport() {
        Map<ClaudedroidDiagnostics.Check, ClaudedroidDiagnostics.Result> results = new EnumMap<>(mResults);
        ClaudedroidDiagnostics.Cut cut = ClaudedroidDiagnostics.recentCut(this);
        new Thread(() -> {
            long installedAt = 0;
            try {
                installedAt = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
            } catch (PackageManager.NameNotFoundException ignored) {}
            String report = ClaudedroidReport.build(results, cut, ClaudedroidGitHub.user(), installedAt);
            runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) showReport(report); });
        }, "claudedroid-report").start();
    }

    /** The whole report, to read and edit before anything leaves the phone. */
    private void showReport(String report) {
        EditText text = new EditText(this);
        text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        text.setHorizontallyScrolling(false);
        text.setGravity(Gravity.TOP);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        text.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        text.setMaxLines(14);
        text.setVerticalScrollBarEnabled(true);
        text.setText(report);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(text);
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_settings_report)
            .setMessage(R.string.claudedroid_report_message)
            .setView(box)
            .setPositiveButton(R.string.claudedroid_report_open, (dialog, which) ->
                open(new Intent(Intent.ACTION_VIEW, Uri.parse(ClaudedroidReport.issueUrlThatFits(text.getText().toString())))))
            .setNeutralButton(R.string.claudedroid_report_copy, (dialog, which) -> {
                ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Claudedroid", text.getText().toString()));
                Toast.makeText(this, R.string.claudedroid_report_copied, Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    // ---------------------------------------------------------------- views

    private void addCard(LinearLayout list) {
        mCard = new LinearLayout(this);
        mCard.setOrientation(LinearLayout.VERTICAL);
        mCard.setBackgroundResource(R.drawable.claudedroid_settings_card);
        mCard.setClipToOutline(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(16), dp(16), dp(16), 0);
        list.addView(mCard, params);
    }

    /** A row with an icon, a title, a text and the "Fix" button (tags "icon", "text", "fix"). */
    private View addRow(String titleValue) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(14), dp(12));
        row.setMinimumHeight(dp(64));

        ImageView icon = new ImageView(this);
        icon.setTag("icon");
        icon.setBackgroundResource(R.drawable.claudedroid_icon_circle);
        icon.setPadding(dp(8), dp(8), dp(8), dp(8));
        row.addView(icon, new LinearLayout.LayoutParams(dp(38), dp(38)));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(14), 0, dp(8), 0);
        TextView title = text(16, ClaudedroidTheme.color(this, R.attr.cdText));
        title.setText(titleValue);
        labels.addView(title);
        TextView text = text(13, ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        text.setTag("text");
        text.setPadding(0, dp(2), 0, 0);
        labels.addView(text);
        row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView fix = text(14, ClaudedroidTheme.accent(this));
        fix.setTag("fix");
        fix.setText(R.string.claudedroid_diag_fix);
        fix.setTypeface(Typeface.DEFAULT_BOLD);
        fix.setGravity(Gravity.CENTER);
        fix.setMinHeight(dp(48)); // easy to tap
        fix.setPadding(dp(10), 0, dp(6), 0);
        row.addView(fix);

        mCard.addView(row);
        return row;
    }

    /** @param state null while it is being checked. */
    private void show(View row, @Nullable ClaudedroidDiagnostics.State state, String text, @Nullable Runnable fix) {
        int icon = state == null ? R.drawable.claudedroid_ic_refresh : state == ClaudedroidDiagnostics.State.OK ? R.drawable.claudedroid_ic_check
            : state == ClaudedroidDiagnostics.State.WARNING ? R.drawable.claudedroid_ic_info : R.drawable.claudedroid_ic_close;
        int color = state == null ? ClaudedroidTheme.color(this, R.attr.cdTextSecondary)
            : state == ClaudedroidDiagnostics.State.PROBLEM ? ClaudedroidTheme.color(this, R.attr.cdError) : ClaudedroidTheme.accent(this);
        row.<ImageView>findViewWithTag("icon").setImageDrawable(ClaudedroidTheme.icon(this, icon, color));
        row.<TextView>findViewWithTag("text").setText(text);
        View button = row.findViewWithTag("fix");
        button.setVisibility(fix == null ? View.GONE : View.VISIBLE);
        button.setOnClickListener(fix == null ? null : v -> fix.run());
    }

    /** A solid button: orange (the user's accent) for the main action, the cards' color for the other. */
    private TextView button(int textRes, boolean primary, View.OnClickListener listener) {
        TextView button = text(15, primary ? ClaudedroidTheme.onAccent(this) : ClaudedroidTheme.accent(this));
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setText(textRes);
        button.setGravity(Gravity.CENTER);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(primary ? ClaudedroidTheme.accent(this) : ClaudedroidTheme.color(this, R.attr.cdSurface));
        shape.setCornerRadius(dp(26));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, null));
        button.setMinHeight(dp(52));
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(16), dp(14), dp(16), 0);
        button.setLayoutParams(params);
        return button;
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

package com.termux.app;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.termux.shell.ClaudedroidProot;

import java.io.File;

/**
 * Claudedroid: the chat screen's session panel. It unfolds under the top bar: the working folder,
 * its Git branch and instructions, the MCP servers, the links to use the chat from elsewhere and
 * phone control.
 */
final class ClaudedroidChatPanel extends ClaudedroidChatPart {

    private final LinearLayout mPanel;
    /** What unfolds: it scrolls when the rows do not fit. */
    private final android.widget.ScrollView mBox;
    private final View mScrim;
    private final ImageButton mButton;

    ClaudedroidChatPanel(ClaudedroidChatActivity activity, ClaudedroidChat chat) {
        super(activity, chat);
        mPanel = mActivity.findViewById(R.id.claudedroid_panel);
        mBox = mActivity.findViewById(R.id.claudedroid_panel_box);
        mBox.setClipToOutline(true); // the rows stay inside the round corners
        mScrim = mActivity.findViewById(R.id.claudedroid_panel_scrim);
        mButton = mActivity.findViewById(R.id.claudedroid_chat_panel_button);
        mButton.setOnClickListener(v -> {
            if (isOpen()) close();
            else open();
        });
        mScrim.setOnClickListener(v -> close());
        updateButton();
    }

    boolean isOpen() {
        return mBox.getVisibility() == View.VISIBLE;
    }

    /** The sliders get a dot while Claude can use the phone, or another device can use Claude. */
    void updateButton() {
        boolean phone = ClaudedroidPhone.isEnabled(mActivity);
        boolean shared = ClaudedroidRemote.isRunning() || ClaudedroidWebLink.isRunning();
        mButton.setImageResource(phone || shared ? R.drawable.claudedroid_ic_tune_active : R.drawable.claudedroid_ic_tune);
        mButton.setContentDescription(getString(phone ? R.string.claudedroid_panel_active
            : shared ? R.string.claudedroid_panel_shared : R.string.claudedroid_panel));
    }

    private void open() {
        mActivity.hideKeyboard();
        mActivity.mMenu.close();
        fill();
        mBox.scrollTo(0, 0);
        mScrim.setVisibility(View.VISIBLE);
        mScrim.setAlpha(0f);
        mScrim.animate().alpha(1f).setDuration(180).start();
        mBox.setVisibility(View.VISIBLE);
        // It unfolds from the button, at the top right.
        mBox.post(() -> {
            mBox.setPivotX(mBox.getWidth() - dp(60));
            mBox.setPivotY(0);
        });
        mBox.setAlpha(0f);
        mBox.setScaleY(0.6f);
        mBox.setScaleX(0.92f);
        mBox.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    void close() {
        if (!isOpen()) return;
        mScrim.animate().alpha(0f).setDuration(150).withEndAction(() -> mScrim.setVisibility(View.GONE)).start();
        mBox.animate().alpha(0f).scaleY(0.6f).scaleX(0.92f).setDuration(150)
            .withEndAction(() -> mBox.setVisibility(View.GONE)).start();
    }

    void fill() {
        mPanel.removeAllViews();
        ClaudedroidProjects.Project project = mChat.getProject();
        File directory = project.getDirectory();
        String claudePath = ClaudedroidProot.toVirtualPath(directory.getAbsolutePath());

        TextView header = newText(12, R.attr.cdTextSecondary);
        header.setText(R.string.claudedroid_panel_title);
        header.setLetterSpacing(0.06f);
        header.setPadding(dp(20), dp(6), dp(20), dp(4));
        mPanel.addView(header);

        // The folder Claude works in: tap to see its files, the copy button copies the path.
        ImageButton copy = new ImageButton(mActivity);
        copy.setImageDrawable(ClaudedroidTheme.icon(mActivity, R.drawable.claudedroid_ic_copy, ClaudedroidTheme.color(mActivity, R.attr.cdTextSecondary)));
        copy.setBackgroundResource(R.drawable.claudedroid_drawer_row);
        copy.setContentDescription(getString(R.string.claudedroid_panel_copy));
        copy.setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) mActivity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("path", claudePath));
            Toast.makeText(mActivity, R.string.claudedroid_panel_copied, Toast.LENGTH_SHORT).show();
        });
        mPanel.addView(panelRow(R.drawable.claudedroid_ic_folder, getString(R.string.claudedroid_panel_folder),
            folderText(project), copy, () -> {
                close();
                ClaudedroidFiles.show(mActivity, directory);
            }));
        mPanel.addView(panelRow(R.drawable.claudedroid_ic_globe, getString(R.string.claudedroid_preview_title),
            getString(R.string.claudedroid_preview_text), null, () -> {
                close();
                ClaudedroidWebActivity.choose(mActivity, directory);
            }));

        // Not in the home folder, unless it is a repository already: one there would have the user's keys in it.
        String branch = gitBranch(directory);
        if (branch != null || !project.isGeneral())
            mPanel.addView(panelRow(R.drawable.claudedroid_ic_branch, getString(R.string.claudedroid_git),
                branch != null ? getString(R.string.claudedroid_git_row, branch) : getString(R.string.claudedroid_git_row_none), null, () -> {
                    close();
                    ClaudedroidGitActivity.open(mActivity, project);
                }));

        // CLAUDE.md: what Claude reads at the start of every chat.
        mPanel.addView(panelRow(R.drawable.claudedroid_ic_instructions, getString(project.isGeneral()
                ? R.string.claudedroid_instructions_general : R.string.claudedroid_instructions_title),
            ClaudedroidInstructions.summary(mActivity, project), null, () -> {
                close();
                ClaudedroidInstructions.edit(mActivity, project, () -> {});
            }));

        mPanel.addView(panelRow(R.drawable.claudedroid_ic_lock, getString(R.string.claudedroid_rules_title),
            ClaudedroidRules.summary(mActivity, project.id), null, () -> {
                close();
                ClaudedroidRules.show(mActivity, project, () -> {});
            }));

        String changes = ClaudedroidChanges.summary(mActivity, ClaudedroidChanges.list(mChat.getItems()));
        if (changes != null)
            mPanel.addView(panelRow(R.drawable.claudedroid_ic_edit, getString(R.string.claudedroid_changes_title), changes, null, () -> {
                close();
                ClaudedroidChanges.show(mActivity, mChat);
            }));

        if (!mChat.getItems().isEmpty())
            mPanel.addView(panelRow(R.drawable.claudedroid_ic_share, getString(R.string.claudedroid_export_current),
                getString(R.string.claudedroid_export_text), null, () -> {
                    close();
                    mActivity.shareChat(mChat.exportCurrent(), mChat.getTitle());
                }));

        View divider = new View(mActivity);
        divider.setBackgroundColor(ClaudedroidTheme.color(mActivity, R.attr.cdTrack));
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2));
        line.setMargins(dp(20), dp(6), dp(20), dp(6));
        mPanel.addView(divider, line);

        // The user's MCP servers.
        int servers = ClaudedroidMcp.list(mActivity).size(), enabledServers = ClaudedroidMcp.countEnabled(mActivity);
        mPanel.addView(panelRow(R.drawable.claudedroid_ic_plug, getString(R.string.claudedroid_mcp_title),
            servers == 0 ? getString(R.string.claudedroid_mcp_none)
                : mActivity.getResources().getQuantityString(R.plurals.claudedroid_mcp_count, enabledServers, enabledServers, servers),
            null, () -> {
                close();
                ClaudedroidMcp.show(mActivity, () -> {});
            }));

        mPanel.addView(panelRow(R.drawable.claudedroid_ic_book, getString(R.string.claudedroid_skills_title),
            ClaudedroidSkills.summary(mActivity, project), null, () -> {
                close();
                ClaudedroidSkills.show(mActivity, project);
            }));

        // Remote Control: this session from claude.ai/code or the Claude app.
        ClaudedroidRemote.State remote = ClaudedroidRemote.getState();
        boolean remoteOn = ClaudedroidRemote.isRunning();
        String remoteText;
        if (remote == ClaudedroidRemote.State.ON) remoteText = getString(R.string.claudedroid_remote_on, ClaudedroidRemote.getFolder());
        else if (remote == ClaudedroidRemote.State.STARTING) remoteText = getString(R.string.claudedroid_remote_starting);
        else if (remote == ClaudedroidRemote.State.FAILED) remoteText = getString(R.string.claudedroid_remote_failed);
        else remoteText = getString(R.string.claudedroid_remote_off);
        View remoteRow = panelRow(R.drawable.claudedroid_ic_remote, getString(R.string.claudedroid_remote_title), remoteText,
            panelSwitch(remoteOn), () -> {
                if (remote == ClaudedroidRemote.State.ON) remoteOptions();
                else if (remoteOn) ClaudedroidRemote.stop(mActivity);
                else if (remote == ClaudedroidRemote.State.FAILED) remoteFailed();
                else confirmRemote();
            });
        if (remote == ClaudedroidRemote.State.FAILED)
            ((TextView) remoteRow.findViewWithTag("text")).setTextColor(ClaudedroidTheme.accent(mActivity));
        mPanel.addView(remoteRow);

        // Web link: this same chat from any browser.
        ClaudedroidWebLink.State web = ClaudedroidWebLink.getState();
        boolean webOn = ClaudedroidWebLink.isRunning();
        int webText = web == ClaudedroidWebLink.State.ON ? R.string.claudedroid_web_on
            : web == ClaudedroidWebLink.State.STARTING ? R.string.claudedroid_web_starting
            : web == ClaudedroidWebLink.State.FAILED ? R.string.claudedroid_web_failed : R.string.claudedroid_web_off;
        View webRow = panelRow(R.drawable.claudedroid_ic_link, getString(R.string.claudedroid_web_title), getString(webText),
            panelSwitch(webOn), () -> {
                if (web == ClaudedroidWebLink.State.ON) webLinkOptions();
                else if (webOn) ClaudedroidWebLink.stop(mActivity);
                else if (web == ClaudedroidWebLink.State.FAILED) webLinkFailed();
                else confirmWebLink();
            });
        if (web == ClaudedroidWebLink.State.FAILED || web == ClaudedroidWebLink.State.ON)
            ((TextView) webRow.findViewWithTag("text")).setTextColor(ClaudedroidTheme.accent(mActivity));
        mPanel.addView(webRow);

        // Phone control.
        boolean enabled = ClaudedroidPhone.isEnabled(mActivity);
        boolean service = ClaudedroidPhone.isServiceOn(mActivity);
        android.widget.Switch control = panelSwitch(enabled);
        View phone = panelRow(R.drawable.claudedroid_ic_phone_control, getString(R.string.claudedroid_phone_title),
            getString(!enabled ? R.string.claudedroid_phone_off : service ? R.string.claudedroid_phone_on : R.string.claudedroid_phone_needs_service),
            control, () -> {
                if (!enabled) confirmPhoneControl();
                else if (!service) explainAccessibility();
                else {
                    ClaudedroidPhone.setEnabled(mActivity, false);
                    updateButton();
                    fill();
                }
            });
        if (enabled && !service)
            ((TextView) phone.findViewWithTag("text")).setTextColor(ClaudedroidTheme.accent(mActivity));
        mPanel.addView(phone);
        if (enabled) {
            boolean ask = ClaudedroidPhone.isAsk(mActivity);
            mPanel.addView(panelRow(R.drawable.claudedroid_ic_lock, getString(R.string.claudedroid_phone_ask),
                getString(ask ? R.string.claudedroid_phone_ask_on : R.string.claudedroid_phone_ask_off), panelSwitch(ask), () -> {
                    ClaudedroidPhone.setAsk(mActivity, !ask);
                    fill();
                }));
        }
    }

    private void confirmRemote() {
        if (mActivity.needsInstall()) return;
        new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_remote_title)
            .setMessage(getString(R.string.claudedroid_remote_explain, folderText(mChat.getProject())))
            .setPositiveButton(R.string.claudedroid_remote_start, (d, w) -> {
                ClaudedroidProjects.Project project = mChat.getProject();
                String name = "Claudedroid · " + (project.isGeneral() ? getString(R.string.claudedroid_project_general) : project.name);
                ClaudedroidRemote.start(mActivity, project, name);
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** While it is on: open the session, copy its link, or stop. */
    private void remoteOptions() {
        String url = ClaudedroidRemote.getUrl();
        new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_remote_title))
            .option(getString(R.string.claudedroid_remote_open), url, false, () -> {
                try {
                    mActivity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(mActivity, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
                }
            }).icon(R.drawable.claudedroid_ic_remote)
            .option(getString(R.string.claudedroid_remote_copy), null, false, () -> {
                ClipboardManager clipboard = (ClipboardManager) mActivity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Remote Control", url));
                Toast.makeText(mActivity, R.string.claudedroid_panel_copied, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_copy)
            .option(getString(R.string.claudedroid_remote_stop), null, false, () -> ClaudedroidRemote.stop(mActivity))
            .icon(R.drawable.claudedroid_ic_stop)
            .note(getString(R.string.claudedroid_remote_note))
            .show();
    }

    private void confirmWebLink() {
        new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_web_title)
            .setMessage(R.string.claudedroid_web_explain)
            .setPositiveButton(R.string.claudedroid_web_start, (d, w) -> ClaudedroidWebLink.start(mActivity))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** While it is on: open, copy or share the link, or stop it. */
    private void webLinkOptions() {
        String link = ClaudedroidWebLink.getLink();
        if (link == null) return;
        new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_web_title))
            .option(getString(R.string.claudedroid_web_copy), null, false, () -> {
                ClipboardManager clipboard = (ClipboardManager) mActivity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    ClipData clip = ClipData.newPlainText(getString(R.string.claudedroid_web_title), link);
                    // Android 13+ shows copied text in a preview: marked sensitive, it hides the key.
                    if (android.os.Build.VERSION.SDK_INT >= 24) {
                        android.os.PersistableBundle extras = new android.os.PersistableBundle();
                        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                        clip.getDescription().setExtras(extras);
                    }
                    clipboard.setPrimaryClip(clip);
                }
                Toast.makeText(mActivity, R.string.claudedroid_panel_copied, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_copy)
            .option(getString(R.string.claudedroid_web_share), null, false, () -> {
                Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link);
                mActivity.startActivity(Intent.createChooser(share, getString(R.string.claudedroid_web_share)));
            }).icon(R.drawable.claudedroid_ic_share)
            .option(getString(R.string.claudedroid_web_open), null, false, () -> {
                try {
                    mActivity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(mActivity, R.string.claudedroid_attach_no_app, Toast.LENGTH_LONG).show();
                }
            }).icon(R.drawable.claudedroid_ic_link)
            .option(getString(R.string.claudedroid_web_stop), null, false, () -> ClaudedroidWebLink.stop(mActivity))
            .icon(R.drawable.claudedroid_ic_stop)
            .note(getString(R.string.claudedroid_web_note))
            .show();
    }

    private void webLinkFailed() {
        String error = ClaudedroidWebLink.getError();
        new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_web_failed)
            .setMessage(getString(R.string.claudedroid_web_failed_text) + (error == null ? "" : "\n\n" + error))
            .setPositiveButton(R.string.claudedroid_remote_retry, (d, w) -> confirmWebLink())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    private void remoteFailed() {
        String error = ClaudedroidRemote.getError();
        new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_remote_failed)
            .setMessage(getString(R.string.claudedroid_remote_failed_text) + (error == null ? "" : "\n\n" + error))
            .setPositiveButton(R.string.claudedroid_remote_retry, (d, w) -> confirmRemote())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** "~/projects/app", or "~ · personal folder" for General. */
    private String folderText(ClaudedroidProjects.Project project) {
        String path = ClaudedroidToolText.shortenPath(project.path);
        return "~".equals(path) ? "~ · " + getString(R.string.claudedroid_panel_home) : path;
    }

    /** A row of the panel: icon, title, text and something at the end (a switch, a button). */
    private View panelRow(int icon, String title, String text, @Nullable View end, @Nullable Runnable action) {
        LinearLayout row = new LinearLayout(mActivity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        if (action != null) {
            row.setBackgroundResource(R.drawable.claudedroid_drawer_row); // before the padding: its inset would replace it
            row.setOnClickListener(v -> action.run());
        }
        row.setPadding(dp(20), dp(8), dp(12), dp(8));
        ImageView image = new ImageView(mActivity);
        image.setImageResource(icon);
        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(dp(22), dp(22));
        imageParams.setMarginEnd(dp(16));
        row.addView(image, imageParams);
        LinearLayout texts = new LinearLayout(mActivity);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = newText(15, R.attr.cdText);
        titleView.setText(title);
        texts.addView(titleView);
        TextView textView = newText(12, R.attr.cdTextSecondary);
        textView.setText(text);
        textView.setTag("text");
        texts.addView(textView);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (end != null) {
            LinearLayout.LayoutParams endParams = end instanceof ImageButton
                ? new LinearLayout.LayoutParams(dp(40), dp(40)) : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            endParams.setMarginStart(dp(8));
            row.addView(end, endParams);
        }
        return row;
    }

    private android.widget.Switch panelSwitch(boolean checked) {
        android.widget.Switch swtch = new android.widget.Switch(mActivity);
        swtch.setChecked(checked);
        swtch.setClickable(false); // the whole row toggles it
        swtch.setFocusable(false);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            int orange = ClaudedroidTheme.accent(mActivity);
            int[][] states = {{android.R.attr.state_checked}, {}};
            swtch.setThumbTintList(new android.content.res.ColorStateList(states, new int[]{orange, ClaudedroidTheme.color(mActivity, R.attr.cdTextSecondary)}));
            swtch.setTrackTintList(new android.content.res.ColorStateList(states, new int[]{orange, ClaudedroidTheme.color(mActivity, R.attr.cdTrack)}));
        }
        return swtch;
    }

    /** The branch of the folder's Git repository ("main"), or null when it is not one. */
    @Nullable
    private static String gitBranch(File directory) {
        File head = new File(directory, ".git/HEAD");
        if (!head.isFile()) return null;
        String text = ClaudedroidTheme.readFile(head);
        if (text == null) return null;
        text = text.trim();
        if (text.startsWith("ref: refs/heads/")) return text.substring("ref: refs/heads/".length());
        return text.length() >= 7 ? text.substring(0, 7) : null; // a commit, not a branch
    }

    /** What phone control means, before turning it on. */
    private void confirmPhoneControl() {
        new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_phone_confirm_title)
            .setMessage(R.string.claudedroid_phone_confirm)
            .setPositiveButton(R.string.claudedroid_phone_turn_on, (d, w) -> {
                ClaudedroidPhone.setEnabled(mActivity, true);
                updateButton();
                fill();
                if (!ClaudedroidPhone.isServiceOn(mActivity)) explainAccessibility();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    /** Android only lets the user turn on an accessibility service, in its settings. */
    private void explainAccessibility() {
        new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_phone_service_title)
            .setMessage(R.string.claudedroid_phone_service_steps)
            .setPositiveButton(R.string.claudedroid_phone_open_accessibility, (d, w) -> ClaudedroidPhone.openAccessibilitySettings(mActivity))
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }
}

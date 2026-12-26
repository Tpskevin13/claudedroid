package com.termux.app;

import android.net.Uri;
import android.widget.Toast;

import com.termux.R;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Claudedroid: what another app shares. It goes into the message box, and a panel offers to
 * summarize it, translate it, explain it or save it in a project.
 */
final class ClaudedroidChatShare extends ClaudedroidChatPart {

    ClaudedroidChatShare(ClaudedroidChatActivity activity, ClaudedroidChat chat) {
        super(activity, chat);
    }

    void receive(String text, List<Uri> files) {
        String typed = mActivity.typedText();
        List<String> attached = attached();
        mActivity.setText(typed.isEmpty() || text.isEmpty() ? typed + text : typed + "\n" + text);
        mActivity.mAttachments.addShared(files);
        new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_share_title))
            .option(getString(R.string.claudedroid_share_summarize), null, false, () -> ask(R.string.claudedroid_share_summarize_ask, text, typed, attached))
            .icon(R.drawable.claudedroid_ic_text)
            .option(getString(R.string.claudedroid_share_translate), null, false, () -> ask(R.string.claudedroid_share_translate_ask, text, typed, attached))
            .icon(R.drawable.claudedroid_ic_language)
            .option(getString(R.string.claudedroid_share_explain), null, false, () -> ask(R.string.claudedroid_share_explain_ask, text, typed, attached))
            .icon(R.drawable.claudedroid_ic_info)
            .option(getString(R.string.claudedroid_share_save), getString(R.string.claudedroid_share_save_text), false, () -> chooseProject(text, files, typed, attached))
            .icon(R.drawable.claudedroid_ic_folder)
            .note(getString(R.string.claudedroid_share_note))
            .show();
    }

    private List<String> attached() {
        List<String> paths = mActivity.mAttachments.getImages();
        paths.addAll(mActivity.mAttachments.getFiles());
        return paths;
    }

    /**
     * Sends it with a question, in a chat of its own: it has nothing to do with the open one. While
     * Claude answers it waits its turn there. What was in the box before stays.
     */
    private void ask(int question, String text, String typed, List<String> attached) {
        if (mActivity.needsInstall() || ClaudedroidChatActivity.waitsForCopy(mActivity)) return; // it stays in the box
        mActivity.mAttachments.whenReady(() -> {
            List<String> images = mActivity.mAttachments.getImages(), files = mActivity.mAttachments.getFiles();
            images.removeAll(attached);
            files.removeAll(attached);
            if (text.isEmpty() && images.isEmpty() && files.isEmpty()) return; // they could not be read: a message said so
            Runnable send = () -> {
                mChat.sendOrQueue(getString(question) + (text.isEmpty() ? "" : "\n\n" + text), images, files);
                mActivity.setText(typed);
                List<String> sent = new ArrayList<>(images);
                sent.addAll(files);
                mActivity.mAttachments.sent(sent);
                mActivity.mMessages.scrollToBottom();
            };
            if (mChat.isBusy() || mChat.getItems().isEmpty()) send.run();
            else ClaudedroidChatActivity.confirmTasksEnd(mActivity, () -> {
                mChat.clear();
                send.run();
            });
        });
    }

    private void chooseProject(String text, List<Uri> files, String typed, List<String> attached) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_share_save));
        ClaudedroidProjects.OnChosen save = project -> save(project, text, files, typed, attached);
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mActivity))
            sheet.option(project.name, ClaudedroidToolText.shortenPath(project.path), false, () -> save.onChosen(project)).icon(R.drawable.claudedroid_ic_folder);
        sheet.action(getString(R.string.claudedroid_project_new), () -> ClaudedroidProjects.chooseKind(mActivity, save)).icon(R.drawable.claudedroid_ic_plus);
        sheet.show();
    }

    private void save(ClaudedroidProjects.Project project, String text, List<Uri> files, String typed, List<String> attached) {
        mActivity.mAttachments.whenReady(() -> new Thread(() -> {
            List<String> saved = new ArrayList<>();
            boolean failed = false;
            File folder = project.getDirectory();
            //noinspection ResultOfMethodCallIgnored
            folder.mkdirs();
            for (Uri uri : files) {
                File file = unique(folder, ClaudedroidImages.nameOf(mActivity, uri));
                if (ClaudedroidImages.copy(mActivity, uri, file, Long.MAX_VALUE)) saved.add(file.getName());
                else failed = true;
            }
            if (!text.isEmpty()) {
                File file = unique(folder, nameFor(text));
                try {
                    ClaudedroidTheme.replaceFile(file, (text + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    saved.add(file.getName());
                } catch (java.io.IOException e) {
                    failed = true;
                }
            }
            boolean all = !failed;
            mActivity.runOnUiThread(() -> {
                Toast.makeText(mActivity, all ? getString(R.string.claudedroid_share_saved, project.name, android.text.TextUtils.join(", ", saved))
                    : getString(R.string.claudedroid_share_failed), Toast.LENGTH_LONG).show();
                if (!all || mActivity.isDestroyed()) return; // it is still in the box
                mActivity.setText(typed);
                List<String> copies = attached();
                copies.removeAll(attached);
                mActivity.mAttachments.discard(copies);
            });
        }, "claudedroid-share").start());
    }

    /** A file name from the first words, or from the address of a link. */
    static String nameFor(String text) {
        String name = text.trim().split("\n")[0].replaceAll("^https?://(www\\.)?", "").replaceAll("[/?&=#]+", "-").replaceAll("^[-. ]+|[-. ]+$", "");
        if (name.length() > 60) name = name.substring(0, Character.isHighSurrogate(name.charAt(59)) ? 59 : 60).trim();
        return ClaudedroidImages.safeName(name.isEmpty() ? "text.md" : name + ".md");
    }

    /** "photo.jpg", or "photo (2).jpg" when there is one already. */
    static File unique(File folder, String name) {
        int dot = name.lastIndexOf('.');
        String start = dot > 0 ? name.substring(0, dot) : name, end = dot > 0 ? name.substring(dot) : "";
        File file = new File(folder, name);
        for (int n = 2; file.exists(); n++) file = new File(folder, start + " (" + n + ")" + end);
        return file;
    }
}

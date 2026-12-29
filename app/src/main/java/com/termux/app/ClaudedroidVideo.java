package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.BuildConfig;
import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Claudedroid: what making videos needs: the skill that teaches Claude to do it (with its program,
 * assets/video/video.py) and the packages it uses, which are installed the first time.
 */
final class ClaudedroidVideo {

    private static final String LOG_TAG = "ClaudedroidVideo";
    static final String SKILL = "claudedroid-video";
    private static final String[] FILES = {"SKILL.md", "video.py", "fonts/Poppins-ExtraBold.ttf", "fonts/Poppins-SemiBold.ttf",
        "fonts/Poppins-BlackItalic.ttf", "fonts/EBGaramond-Bold.ttf", "fonts/JetBrainsMono-Bold.ttf", "fonts/OFL.txt"};
    /** Inside the skill's folder: it is the app's, and can be written again. */
    private static final String MARK = ".claudedroid";
    private static final String KEY_SKILL = "skill_version";

    private ClaudedroidVideo() {}

    // ---------------------------------------------------------------- the skill

    /**
     * Writes the skill of this installation of the app. One of the user's with that name is not touched,
     * and one the user deleted does not come back until the next update (or the video screen, with force).
     */
    static synchronized void installSkill(Context context, boolean force) {
        File folder = new File(ClaudedroidSkills.folder(null, false), SKILL), mark = new File(folder, MARK);
        SharedPreferences prefs = context.getSharedPreferences("claudedroid_video", Context.MODE_PRIVATE);
        String version = BuildConfig.VERSION_CODE + " " + installedAt(context);
        if (folder.exists() && !mark.exists()) return;
        boolean known = version.equals(prefs.getString(KEY_SKILL, ""));
        if (known && (folder.exists() ? isWhole(folder) : !force)) return;
        //noinspection ResultOfMethodCallIgnored
        folder.mkdirs();
        try {
            write(mark, new java.io.ByteArrayInputStream(version.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            for (String name : FILES) write(new File(folder, name), context.getAssets().open("video/" + name));
            prefs.edit().putString(KEY_SKILL, version).apply();
        } catch (IOException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not write the video skill", e);
        }
    }

    private static long installedAt(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    private static boolean isWhole(File folder) {
        for (String name : FILES) if (!new File(folder, name).isFile()) return false;
        return true;
    }

    private static void write(File file, InputStream from) throws IOException {
        //noinspection ResultOfMethodCallIgnored
        file.getParentFile().mkdirs();
        try (InputStream in = from; OutputStream out = new FileOutputStream(file)) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }
    }

    // ---------------------------------------------------------------- the packages

    /** @param all also what making one from scratch needs, not only changing one that exists */
    static List<ClaudedroidTools.Tool> missing(boolean all) {
        List<ClaudedroidTools.Tool> missing = new ArrayList<>();
        if (!hasProgram("ffmpeg") || !hasProgram("ffprobe")) missing.add(new ClaudedroidTools.Tool("FFmpeg", "ffmpeg", "ffmpeg", 0, false));
        if (!all) return missing;
        if (!hasProgram("python")) missing.add(new ClaudedroidTools.Tool("Python", "python", "python", 0, false));
        if (!hasModule("numpy")) missing.add(new ClaudedroidTools.Tool("NumPy", "python-numpy", "python", 0, false));
        if (!hasModule("PIL")) missing.add(new ClaudedroidTools.Tool("Pillow", "python-pillow", "python", 0, false));
        return missing;
    }

    private static boolean hasProgram(String name) {
        return new File(TermuxConstants.TERMUX_BIN_PREFIX_DIR_PATH, name).exists();
    }

    private static boolean hasModule(String name) {
        File[] versions = new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH, "lib").listFiles((folder, file) -> file.startsWith("python3."));
        if (versions != null) for (File version : versions) if (new File(version, "site-packages/" + name).isDirectory()) return true;
        return false;
    }

    /** Runs this when everything is there: what is missing is installed first, if the user agrees. */
    static void prepare(Activity activity, boolean all, Runnable onReady) {
        if (!ClaudedroidInstaller.isInstalled()) {
            ClaudedroidInstaller.askInstall(activity);
            return;
        }
        List<ClaudedroidTools.Tool> missing = missing(all);
        if (missing.isEmpty()) {
            onReady.run();
            return;
        }
        StringBuilder names = new StringBuilder();
        for (ClaudedroidTools.Tool tool : missing) names.append(names.length() > 0 ? ", " : "").append(tool.name);
        new AlertDialog.Builder(activity).setTitle(R.string.claudedroid_video_install_title)
            .setMessage(activity.getString(R.string.claudedroid_video_install_text, names))
            .setPositiveButton(R.string.claudedroid_video_install, (d, w) -> install(activity, missing, onReady))
            .setNegativeButton(R.string.claudedroid_chat_cancel, null).show();
    }

    private static void install(Activity activity, List<ClaudedroidTools.Tool> tools, Runnable onReady) {
        Working working = new Working(activity, activity.getString(R.string.claudedroid_video_installing), null);
        ClaudedroidTools.install(activity, tools, new ClaudedroidTools.Listener() {
            @Override
            public void onLine(String line) {
                working.say(line);
            }

            @Override
            public void onFinished(boolean success) {
                working.close();
                if (activity.isDestroyed()) return;
                if (success) onReady.run();
                else Toast.makeText(activity, R.string.claudedroid_video_install_failed, Toast.LENGTH_LONG).show();
            }
        });
    }

    /** A dialog while something long runs, with the screen on. */
    static final class Working {
        private final AlertDialog mDialog;
        private final ProgressBar mBar;
        private final TextView mLine;

        /** @param onCancel null: it cannot be stopped */
        Working(Activity activity, String title, @Nullable Runnable onCancel) {
            LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            int side = ClaudedroidViews.dp(activity, 24);
            content.setPadding(side, side / 2, side, 0);
            mBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            mBar.setIndeterminate(true);
            content.addView(mBar, ClaudedroidViews.matchWidth());
            mLine = new TextView(activity);
            mLine.setMaxLines(2);
            mLine.setMinLines(2);
            mLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
            content.addView(mLine, ClaudedroidViews.matchWidth());
            AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle(title).setView(content).setCancelable(false);
            if (onCancel != null) builder.setNegativeButton(R.string.claudedroid_chat_cancel, (d, w) -> onCancel.run());
            mDialog = builder.show();
            if (mDialog.getWindow() != null) mDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        void say(String line) {
            mLine.setText(line);
        }

        void setProgress(int percent) {
            mBar.setIndeterminate(false);
            mBar.setProgress(percent);
            mLine.setText(percent + " %");
        }

        void close() {
            try {
                mDialog.dismiss();
            } catch (IllegalArgumentException ignored) {} // its screen is gone
        }
    }
}

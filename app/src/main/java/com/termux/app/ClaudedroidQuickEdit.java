package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.media.MediaScannerConnection;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.util.Consumer;

import com.termux.R;
import com.termux.shared.termux.shell.ClaudedroidProot;
import com.termux.shared.logger.Logger;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Claudedroid: the usual changes to a video or a sound, made with FFmpeg on the phone and without
 * Claude: no tokens, no connection. The file stays as it was: the result is another one.
 */
final class ClaudedroidQuickEdit {

    enum Edit { TRIM, VERTICAL, LIGHT, SPEED, FPS, ROTATE, MUTE, SOUND, GIF }

    private static final String LOG_TAG = "ClaudedroidQuickEdit";
    /** Longer ones weigh more than the video. */
    private static final int GIF_MS = 6000;

    private ClaudedroidQuickEdit() {}

    /**
     * @param now where the player is, in ms
     * @param onPreview while the ends are chosen, the player shows them
     */
    static void show(Activity activity, File file, long now, long duration, Consumer<Integer> onPreview, Consumer<File> onDone) {
        boolean video = ClaudedroidMedia.kindOf(file.getName()) == ClaudedroidMedia.Kind.VIDEO;
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_edit_title));
        sheet.option(activity.getString(R.string.claudedroid_edit_trim), activity.getString(R.string.claudedroid_edit_trim_text), false,
            () -> chooseEnds(activity, duration, onPreview, (from, to) -> run(activity, Edit.TRIM, file, from, to, 1, onDone)));
        for (float speed : new float[]{0.5f, 1.5f, 2})
            sheet.option(activity.getString(R.string.claudedroid_edit_speed, ClaudedroidMediaActivity.speedName(speed)), null, false,
                () -> run(activity, Edit.SPEED, file, 0, duration, speed, onDone));
        if (video) {
            for (int fps : new int[]{24, 30, 60})
                sheet.option(activity.getString(R.string.claudedroid_edit_fps, fps), null, false, () -> run(activity, Edit.FPS, file, 0, duration, fps, onDone));
            option(sheet, activity, R.string.claudedroid_edit_vertical, R.string.claudedroid_edit_vertical_text, Edit.VERTICAL, file, 0, duration, onDone);
            option(sheet, activity, R.string.claudedroid_edit_light, R.string.claudedroid_edit_light_text, Edit.LIGHT, file, 0, duration, onDone);
            option(sheet, activity, R.string.claudedroid_edit_rotate, 0, Edit.ROTATE, file, 0, duration, onDone);
            option(sheet, activity, R.string.claudedroid_edit_mute, 0, Edit.MUTE, file, 0, duration, onDone);
            option(sheet, activity, R.string.claudedroid_edit_sound, 0, Edit.SOUND, file, 0, duration, onDone);
            option(sheet, activity, R.string.claudedroid_edit_gif, R.string.claudedroid_edit_gif_text, Edit.GIF, file, gifStart(now, duration), Math.min(duration, gifStart(now, duration) + GIF_MS), onDone);
        }
        sheet.note(activity.getString(R.string.claudedroid_edit_note));
        sheet.show();
    }

    /** From where the player is; when less than that is left (it ended), the last seconds. */
    static long gifStart(long now, long duration) {
        return Math.max(0, Math.min(now, duration - GIF_MS));
    }

    private static void option(ClaudedroidSheet sheet, Activity activity, int name, int text, Edit edit, File file, long from, long to, Consumer<File> onDone) {
        sheet.option(activity.getString(name), text == 0 ? null : activity.getString(text), false, () -> run(activity, edit, file, from, to, 1, onDone));
    }

    interface OnEnds {
        void onEnds(long from, long to);
    }

    /** Two bars at the bottom of the screen; the video above shows the end being moved. */
    private static void chooseEnds(Activity activity, long duration, Consumer<Integer> onPreview, OnEnds onChosen) {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int side = ClaudedroidViews.dp(activity, 20);
        content.setPadding(side, side, side, 0);
        int[] ends = {0, (int) duration};
        int shortest = (int) Math.min(300, duration);
        SeekBar[] bars = new SeekBar[2];
        TextView[] labels = new TextView[2];
        TextView total = new TextView(activity);
        Runnable update = () -> {
            for (int i = 0; i < 2; i++)
                labels[i].setText(activity.getString(i == 0 ? R.string.claudedroid_edit_from : R.string.claudedroid_edit_to, precise(ends[i])));
            total.setText(activity.getString(R.string.claudedroid_edit_length, precise(ends[1] - ends[0])));
        };
        for (int i = 0; i < 2; i++) {
            int which = i;
            labels[i] = new TextView(activity);
            content.addView(labels[i], ClaudedroidViews.matchWidth());
            SeekBar bar = bars[i] = new SeekBar(activity);
            bar.setMax((int) duration);
            bar.setProgress(ends[i]);
            bar.setProgressTintList(ColorStateList.valueOf(ClaudedroidTheme.accent(activity)));
            bar.setThumbTintList(ColorStateList.valueOf(ClaudedroidTheme.accent(activity)));
            bar.setContentDescription(activity.getString(i == 0 ? R.string.claudedroid_edit_start : R.string.claudedroid_edit_end));
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar view, int progress, boolean user) {
                    if (!user) return;
                    ends[which] = which == 0 ? Math.min(progress, ends[1] - shortest) : Math.max(progress, ends[0] + shortest);
                    if (ends[which] != progress) view.setProgress(ends[which]);
                    onPreview.accept(ends[which]);
                    update.run();
                }

                @Override public void onStartTrackingTouch(SeekBar view) {}
                @Override public void onStopTrackingTouch(SeekBar view) {}
            });
            LinearLayout.LayoutParams params = ClaudedroidViews.matchWidth();
            params.bottomMargin = side / 2;
            content.addView(bar, params);
        }
        content.addView(total, ClaudedroidViews.matchWidth());
        update.run();
        AlertDialog dialog = new AlertDialog.Builder(activity).setView(content)
            .setPositiveButton(R.string.claudedroid_edit_trim, (d, w) -> onChosen.onEnds(ends[0], ends[1]))
            .setNegativeButton(R.string.claudedroid_chat_cancel, null).create();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setGravity(Gravity.BOTTOM);
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dialog.show();
    }

    private static String precise(long ms) {
        return ClaudedroidMedia.time(ms) + String.format(Locale.ROOT, ".%d", ms % 1000 / 100);
    }

    // ---------------------------------------------------------------- FFmpeg

    /** What the result ends with: "trip.mp4" → "trip-trim.mp4". */
    static String nameFor(Edit edit, File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        String extension = edit == Edit.GIF ? ".gif" : edit == Edit.SOUND || ClaudedroidMedia.kindOf(name) == ClaudedroidMedia.Kind.AUDIO ? ".m4a" : ".mp4";
        return (dot <= 0 ? name : name.substring(0, dot)) + "-" + edit.name().toLowerCase(Locale.ROOT) + extension;
    }

    /**
     * @param from in ms, as "to": only for the ones that cut
     * @param value the speed, or the frames per second
     */
    static List<String> arguments(Edit edit, String in, String out, long from, long to, float value) {
        List<String> arguments = new ArrayList<>(Arrays.asList("-hide_banner", "-v", "error", "-nostdin", "-y", "-progress", "pipe:1"));
        if (edit == Edit.TRIM || edit == Edit.GIF)
            arguments.addAll(Arrays.asList("-ss", seconds(from), "-t", seconds(to - from)));
        arguments.addAll(Arrays.asList("-i", in));
        boolean sound = out.endsWith(".m4a");
        String filter = null;
        switch (edit) {
            case VERTICAL:
                filter = "split[a][b];[a]scale=136:240:force_original_aspect_ratio=increase,crop=136:240,boxblur=4:2,scale=1080:1920,eq=brightness=-0.12[soft];"
                    + "[b]scale=1080:1920:force_original_aspect_ratio=decrease:force_divisible_by=2[whole];[soft][whole]overlay=(W-w)/2:(H-h)/2";
                break;
            case LIGHT:
                filter = "scale='if(gt(iw,ih),min(1280,iw),min(720,iw))':-2";
                break;
            case SPEED:
                filter = String.format(Locale.ROOT, "setpts=PTS/%.2f", value);
                arguments.addAll(Arrays.asList("-af", String.format(Locale.ROOT, "atempo=%.2f", value)));
                break;
            case FPS:
                filter = "fps=" + Math.round(value);
                break;
            case ROTATE:
                filter = "transpose=1";
                break;
            case GIF:
                filter = "fps=12,scale='min(480,iw)':-2:flags=lanczos,split[a][b];[a]palettegen=max_colors=128[p];[b][p]paletteuse";
                break;
        }
        if (filter != null && !sound) arguments.addAll(Arrays.asList("-vf", filter));
        if (sound) arguments.addAll(Arrays.asList("-vn", "-c:a", "aac", "-b:a", "192k"));
        else if (edit == Edit.MUTE) arguments.addAll(Arrays.asList("-an", "-c:v", "copy"));
        else if (edit != Edit.GIF) {
            boolean light = edit == Edit.LIGHT;
            arguments.addAll(Arrays.asList("-c:v", "libx264", "-preset", "veryfast", "-crf", light ? "28" : "20", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", light ? "96k" : "192k"));
        }
        if (!sound && edit != Edit.GIF) arguments.addAll(Arrays.asList("-movflags", "+faststart"));
        arguments.add(out);
        return arguments;
    }

    private static String seconds(long ms) {
        return String.format(Locale.ROOT, "%.3f", ms / 1000f);
    }

    private static void run(Activity activity, Edit edit, File file, long from, long to, float value, Consumer<File> onDone) {
        ClaudedroidVideo.prepare(activity, false, () -> start(activity, edit, file, from, to, value, onDone));
    }

    private static void start(Activity activity, Edit edit, File file, long from, long to, float value, Consumer<File> onDone) {
        File out = ClaudedroidMedia.unused(ClaudedroidMedia.videosFolder(), nameFor(edit, file));
        File part = new File(out.getParentFile(), "." + out.getName().replaceFirst("(\\.\\w+)$", ".part$1")); // hidden until it is whole
        Process[] running = new Process[1];
        boolean[] cancelled = new boolean[1];
        ClaudedroidVideo.Working working = new ClaudedroidVideo.Working(activity, activity.getString(R.string.claudedroid_edit_working), () -> {
            synchronized (running) {
                cancelled[0] = true;
                if (running[0] != null) ClaudedroidProcess.terminate(running[0], 0);
            }
        });
        long length = Math.max(1, Math.round((to - from) / (edit == Edit.SPEED ? value : 1)));
        new Thread(() -> {
            String problem = null;
            boolean done = false;
            try {
                List<String> command = new ArrayList<>(Arrays.asList("-c", "exec ffmpeg \"$@\"", "ffmpeg"));
                command.addAll(arguments(edit, ClaudedroidProot.toVirtualPath(file.getAbsolutePath()), ClaudedroidProot.toVirtualPath(part.getAbsolutePath()), from, to, value));
                Process process = ClaudedroidProcess.startBash(activity.getApplicationContext(), true, command.toArray(new String[0]));
                process.getOutputStream().close();
                synchronized (running) {
                    running[0] = process;
                    if (cancelled[0]) ClaudedroidProcess.terminate(process, 0);
                }
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        long at = progressOf(line);
                        if (at >= 0) {
                            int percent = (int) Math.min(100, at * 100 / length);
                            activity.runOnUiThread(() -> working.setProgress(percent));
                        } else if (!line.matches("[a-z0-9_]+=.*")) {
                            problem = line;
                        }
                    }
                }
                done = process.waitFor() == 0 && part.length() > 0 && !cancelled[0] && part.renameTo(out);
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "FFmpeg", e);
                problem = e.getMessage();
            }
            if (done) MediaScannerConnection.scanFile(activity.getApplicationContext(), new String[]{out.getPath()}, null, null);
            //noinspection ResultOfMethodCallIgnored
            else part.delete();
            boolean ready = done;
            String why = problem;
            activity.runOnUiThread(() -> {
                working.close();
                if (activity.isDestroyed() || cancelled[0]) return;
                if (ready) onDone.accept(out);
                else fail(activity, why);
            });
        }, "claudedroid-quick-edit").start();
    }

    /** The milliseconds already made, from a line of FFmpeg's progress; -1 for any other. */
    static long progressOf(String line) {
        if (!line.startsWith("out_time_us=")) return -1;
        try {
            return Math.max(0, Long.parseLong(line.substring(12).trim()) / 1000);
        } catch (NumberFormatException e) { // "N/A", before the first frame
            return 0;
        }
    }

    private static void fail(Activity activity, @Nullable String why) {
        new AlertDialog.Builder(activity).setMessage(activity.getString(R.string.claudedroid_edit_failed) + (why == null ? "" : "\n\n" + why))
            .setPositiveButton(R.string.claudedroid_close, null).show();
    }
}

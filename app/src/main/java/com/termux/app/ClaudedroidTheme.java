package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.os.Build;
import android.view.View;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Claudedroid: the theme chosen in the setup screen. The app screens use it through theme
 * attributes (cdBackground, cdText...), and it is also copied to the terminal colors and to
 * Claude Code's own theme setting, so everything matches.
 */
final class ClaudedroidTheme {

    static final String DARK = "dark", BLACK = "black", LIGHT = "light", MIDNIGHT = "midnight";
    static final String[] ALL = {DARK, BLACK, LIGHT, MIDNIGHT};

    private static final String PREFS = "claudedroid";
    private static final String KEY_THEME = "theme";
    private static final String LOG_TAG = "ClaudedroidTheme";
    /** First line of the colors.properties files written by the app (others are left alone). */
    private static final String TERMINAL_MARKER = "# Claudedroid theme";

    private ClaudedroidTheme() {}

    /** The chosen theme, or null if the setup has not been done yet. */
    @Nullable
    static String getChosen(Context context) {
        return prefs(context).getString(KEY_THEME, null);
    }

    static String get(Context context) {
        String theme = getChosen(context);
        return theme == null ? DARK : theme;
    }

    static void set(Context context, String theme) {
        prefs(context).edit().putString(KEY_THEME, theme).apply();
        writeTerminalColors(context, theme);
    }

    static int styleOf(String theme) {
        switch (theme) {
            case BLACK: return R.style.Theme_Claudedroid_Black;
            case LIGHT: return R.style.Theme_Claudedroid_Light;
            case MIDNIGHT: return R.style.Theme_Claudedroid_Midnight;
            default: return R.style.Theme_Claudedroid_Install;
        }
    }

    static int nameOf(String theme) {
        switch (theme) {
            case BLACK: return R.string.claudedroid_theme_black;
            case LIGHT: return R.string.claudedroid_theme_light;
            case MIDNIGHT: return R.string.claudedroid_theme_midnight;
            default: return R.string.claudedroid_theme_dark;
        }
    }

    /** Call before setContentView. */
    static void apply(Activity activity) {
        String theme = get(activity);
        activity.setTheme(styleOf(theme));
        if (LIGHT.equals(theme) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            // Dark status bar (and navigation bar) icons on the light background.
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            View decor = activity.getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility() | flags);
        }
    }

    /** A color of the current theme, e.g. color(context, R.attr.cdText). */
    /** A Claudedroid icon in another color (the drawables are orange). */
    static android.graphics.drawable.Drawable icon(Context context, int drawable, int color) {
        android.graphics.drawable.Drawable icon = context.getDrawable(drawable).mutate();
        icon.setTint(color);
        return icon;
    }

    static int color(Context context, int attr) {
        TypedArray array = context.obtainStyledAttributes(new int[]{attr});
        try {
            return array.getColor(0, 0);
        } finally {
            array.recycle();
        }
    }

    /** A color of any theme, for the previews in the setup screen. */
    static int color(Context context, String theme, int attr) {
        Resources.Theme preview = context.getResources().newTheme();
        preview.applyStyle(styleOf(theme), true);
        TypedArray array = preview.obtainStyledAttributes(new int[]{attr});
        try {
            return array.getColor(0, 0);
        } finally {
            array.recycle();
        }
    }

    /**
     * Terminal colors (~/.termux/colors.properties) matching the theme. A file the user wrote
     * by hand (without the Claudedroid marker) is kept.
     */
    private static void writeTerminalColors(Context context, String theme) {
        File file = new File(TermuxConstants.TERMUX_COLOR_PROPERTIES_FILE_PATH);
        if (file.exists() && !readFile(file).startsWith(TERMINAL_MARKER)) return;
        String content = TERMINAL_MARKER + " (" + theme + "), rewritten when the theme changes.\n"
            + "background=" + hex(color(context, theme, R.attr.cdBackground)) + "\n"
            + "foreground=" + hex(color(context, theme, R.attr.cdText)) + "\n"
            + "cursor=" + hex(androidx.core.content.ContextCompat.getColor(context, R.color.claudedroid_orange)) + "\n";
        writeFile(file, content);
    }

    /**
     * Claude Code's own theme ("light" or "dark") and onboarding flag in ~/.claude.json, so its
     * first start does not ask again for what the setup already did. Call only while Claude Code
     * is not running.
     */
    static void writeClaudeSettings(Context context) {
        File file = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claude.json");
        try {
            JSONObject config = file.exists() ? new JSONObject(readFile(file)) : new JSONObject();
            config.put("theme", LIGHT.equals(get(context)) ? "light" : "dark");
            config.put("hasCompletedOnboarding", true);
            writeFile(file, config.toString(2));
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not update ~/.claude.json", e);
        }
    }

    private static String hex(int color) {
        return String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF);
    }

    static String readFile(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[(int) file.length()];
            int read = 0;
            while (read < bytes.length) {
                int count = in.read(bytes, read, bytes.length - read);
                if (count < 0) break;
                read += count;
            }
            return new String(bytes, 0, read, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    static void writeFile(File file, String content) {
        //noinspection ResultOfMethodCallIgnored
        file.getParentFile().mkdirs();
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not write " + file, e);
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}

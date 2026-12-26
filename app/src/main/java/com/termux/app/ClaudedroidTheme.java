package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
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
    /** Themes with a gradient background instead of a single color (see Backdrop). */
    static final String NEBULA = "nebula", AURORA = "aurora", SUNSET = "sunset", OCEAN = "ocean";
    static final String[] ALL = {DARK, BLACK, LIGHT, MIDNIGHT, NEBULA, AURORA, SUNSET, OCEAN};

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
            case NEBULA: return R.style.Theme_Claudedroid_Nebula;
            case AURORA: return R.style.Theme_Claudedroid_Aurora;
            case SUNSET: return R.style.Theme_Claudedroid_Sunset;
            case OCEAN: return R.style.Theme_Claudedroid_Ocean;
            default: return R.style.Theme_Claudedroid_Install;
        }
    }

    static int nameOf(String theme) {
        switch (theme) {
            case BLACK: return R.string.claudedroid_theme_black;
            case LIGHT: return R.string.claudedroid_theme_light;
            case MIDNIGHT: return R.string.claudedroid_theme_midnight;
            case NEBULA: return R.string.claudedroid_theme_nebula;
            case AURORA: return R.string.claudedroid_theme_aurora;
            case SUNSET: return R.string.claudedroid_theme_sunset;
            case OCEAN: return R.string.claudedroid_theme_ocean;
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
        sApplied.put(activity, ClaudedroidStyle.stamp() + ClaudedroidStyle.isEnabled(activity));
        Drawable styled = ClaudedroidStyle.backdrop(activity, theme);
        if (styled != null) activity.getWindow().setBackgroundDrawable(styled);
        if (isGradient(activity, theme) || ClaudedroidStyle.coversBars(activity)) {
            // The gradient covers the whole window; clear bars let it show behind them too.
            if (styled == null) activity.getWindow().setBackgroundDrawable(backdrop(activity, theme));
            activity.getWindow().setStatusBarColor(Color.TRANSPARENT);
            activity.getWindow().setNavigationBarColor(Color.TRANSPARENT);
        }
    }

    /**
     * Call after setContentView: paints the screen's content with the theme's background too
     * (lined up with the window's, so a gradient has no seam under the status bar). Without an
     * opaque view under the lists, scrolled text left ghosts behind on some phones.
     */
    static void paintContent(Activity activity) {
        View content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        String theme = get(activity);
        Drawable background = ClaudedroidStyle.backdrop(activity, theme);
        if (background == null) background = backdrop(activity, theme);
        if (background instanceof Backdrop) ((Backdrop) background).alignTo(content);
        content.setBackground(background);
        ClaudedroidStyle.attach(activity);
    }

    /** The style file each open screen was drawn with (to redraw it when the file changes). */
    private static final java.util.Map<Activity, String> sApplied = new java.util.WeakHashMap<>();

    /** Call in onResume: redraws the screen when the user's style changed since it was drawn. */
    static boolean recreateIfStyleChanged(Activity activity) {
        String applied = sApplied.get(activity);
        if (applied == null || applied.equals(ClaudedroidStyle.stamp() + ClaudedroidStyle.isEnabled(activity))) return false;
        activity.recreate();
        return true;
    }

    /** True for the themes whose background is a gradient (they set cdGlow). */
    static boolean isGradient(Context context, String theme) {
        return color(context, theme, R.attr.cdGlow) != Color.TRANSPARENT;
    }

    /** The background of a theme: its gradient, or its single color. */
    static Drawable backdrop(Context context, String theme) {
        if (!isGradient(context, theme)) return new ColorDrawable(color(context, theme, R.attr.cdBackground));
        return new Backdrop(color(context, theme, R.attr.cdBackground), color(context, theme, R.attr.cdBackgroundEnd),
            color(context, theme, R.attr.cdGlow), color(context, theme, R.attr.cdGlow2), NEBULA.equals(theme));
    }

    /**
     * A gradient background: a vertical gradient between two colors, two soft glows (one at the
     * top right, one at the bottom left) and, for Nebula, a few faint stars. Drawn with shaders
     * so it fits any screen size without image files.
     */
    static final class Backdrop extends Drawable {
        private final int mTop, mBottom, mGlow, mGlow2;
        private final boolean mStars;
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mClip = new Path();
        private float mCornerRadius;
        /** When set, the gradient spans this view's whole window, not only the view. */
        @Nullable private View mAnchor;
        private final int[] mLocation = new int[2];

        Backdrop(int top, int bottom, int glow, int glow2, boolean stars) {
            mTop = top;
            mBottom = bottom;
            mGlow = glow;
            mGlow2 = glow2;
            mStars = stars;
        }

        /** Rounded corners, for the small previews in the theme list. */
        Backdrop corners(float radius) {
            mCornerRadius = radius;
            return this;
        }

        Backdrop alignTo(View anchor) {
            mAnchor = anchor;
            return this;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) return;
            int save = canvas.save();
            if (mCornerRadius > 0) {
                mClip.reset();
                mClip.addRoundRect(new RectF(bounds), mCornerRadius, mCornerRadius, Path.Direction.CW);
                canvas.clipPath(mClip);
            }
            float w = bounds.width(), h = bounds.height(), l = bounds.left, t = bounds.top;
            View root = mAnchor == null ? null : mAnchor.getRootView();
            if (root != null && root.getWidth() > 0) {
                // In the anchor's coordinates, the window starts at minus its position.
                mAnchor.getLocationInWindow(mLocation);
                l = -mLocation[0];
                t = -mLocation[1];
                w = root.getWidth();
                h = root.getHeight();
            }
            // Fully opaque paint: the stars below leave it translucent, and a translucent
            // background lets the previous frame show through (scrolled text left trails).
            mPaint.setColor(Color.BLACK);
            mPaint.setShader(new LinearGradient(0, t, 0, t + h, mTop, mBottom, Shader.TileMode.CLAMP));
            canvas.drawRect(bounds, mPaint);
            float radius = Math.max(w, h) * 0.55f;
            glow(canvas, l + w * 0.85f, t + h * 0.22f, radius, mGlow);
            glow(canvas, l + w * 0.1f, t + h * 0.78f, radius, mGlow2);
            mPaint.setShader(null);
            if (mStars) {
                // Same seed every time, so the stars do not move between screens.
                java.util.Random random = new java.util.Random(7);
                float density = Math.max(1, w / 360f);
                for (int i = 0; i < 70; i++) {
                    mPaint.setColor(Color.argb(40 + random.nextInt(120), 255, 255, 255));
                    canvas.drawCircle(l + random.nextFloat() * w, t + random.nextFloat() * h,
                        (0.6f + random.nextFloat()) * density, mPaint);
                }
            }
            canvas.restoreToCount(save);
        }

        private void glow(Canvas canvas, float x, float y, float radius, int color) {
            int clear = color & 0x00FFFFFF; // same color, fully transparent: no gray edge
            int half = (Color.alpha(color) / 3 << 24) | clear;
            mPaint.setShader(new RadialGradient(x, y, radius, new int[]{color, half, clear},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(getBounds(), mPaint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /** A Claudedroid icon in another color (the drawables are orange). */
    static android.graphics.drawable.Drawable icon(Context context, int drawable, int color) {
        android.graphics.drawable.Drawable icon = context.getDrawable(drawable).mutate();
        icon.setTint(ClaudedroidStyle.accent(context, color));
        return icon;
    }

    /** The app's accent: its orange (darker in the light theme, to be read), or the user's style color. */
    static int accent(Context context) {
        Integer custom = ClaudedroidStyle.color(context, "accent");
        if (custom != null) return custom;
        int color = themeColor(context, R.attr.cdAccent);
        return color != 0 ? color : androidx.core.content.ContextCompat.getColor(context, R.color.claudedroid_orange); // not a screen: no theme
    }

    /** The text on a button of the accent's color: white, or dark if it reads better. */
    static int onAccent(Context context) {
        int accent = accent(context), dark = androidx.core.content.ContextCompat.getColor(context, R.color.claudedroid_on_orange);
        double white = androidx.core.graphics.ColorUtils.calculateContrast(Color.WHITE, accent | 0xFF000000);
        return white >= 4.5 || white >= androidx.core.graphics.ColorUtils.calculateContrast(dark, accent | 0xFF000000) ? Color.WHITE : dark;
    }

    /** A color of the current theme, e.g. color(context, R.attr.cdText), or the user's style one. */
    static int color(Context context, int attr) {
        Integer custom = ClaudedroidStyle.forAttr(context, attr);
        return custom != null ? custom : themeColor(context, attr);
    }

    /** A color of the current theme as the theme sets it, without the user's style. */
    static int themeColor(Context context, int attr) {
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
        try {
            replaceFile(file, content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not write " + file, e);
        }
    }

    /**
     * Written next to it first and then renamed: if Android closes the app in the middle, or there
     * is no space left, the old file is still there whole, instead of half of the new one.
     */
    static void replaceFile(File file, byte[] content) throws java.io.IOException {
        File target = file.getCanonicalFile(); // a link stays a link
        File directory = target.getParentFile();
        //noinspection ResultOfMethodCallIgnored
        directory.mkdirs();
        File temporary = File.createTempFile("claudedroid-", ".tmp", directory);
        try {
            try (OutputStream out = new FileOutputStream(temporary)) {
                out.write(content);
            }
            //noinspection ResultOfMethodCallIgnored
            if (target.canExecute()) temporary.setExecutable(true); // a script stays one
            if (!temporary.renameTo(target)) throw new java.io.IOException("could not replace it");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            temporary.delete(); // nothing, once it has the other name
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}

package com.termux.app;

import android.app.ActivityManager;
import android.content.Context;

import com.termux.R;

import java.util.Locale;

/**
 * Claudedroid: how much RAM and CPU Claude Code may use (Settings > Work). The limits go on the
 * command that starts it:
 * - RAM: Node's heap (--max-old-space-size), the memory Claude Code itself can fill.
 * - CPU: a lower priority (nice), so the phone stays smooth while Claude works, and in Saver mode
 *   only the first half of the cores (taskset; on most phones those are the efficient ones).
 */
final class ClaudedroidLimits {

    static final String RECOMMENDED = "recommended", SAVER = "saver", NONE = "none";
    static final String[] ALL = {RECOMMENDED, SAVER, NONE};

    private static final String PREFS = "claudedroid_options";
    private static final String KEY = "limits";

    private ClaudedroidLimits() {}

    static String get(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, RECOMMENDED);
    }

    static void set(Context context, String mode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, mode).apply();
    }

    /** RAM limit in MB for a mode, or 0 for none. */
    static int ramMb(Context context, String mode) {
        long total = totalRamMb(context);
        switch (mode) {
            case RECOMMENDED: return (int) Math.max(1024, Math.min(4096, total / 2));
            case SAVER: return (int) Math.max(768, Math.min(2048, total / 4));
            default: return 0;
        }
    }

    /** Cores Claude may use: all, or the first half in Saver mode. */
    static int cores(String mode) {
        int all = Runtime.getRuntime().availableProcessors();
        return SAVER.equals(mode) ? Math.max(1, all / 2) : all;
    }

    private static int niceness(String mode) {
        switch (mode) {
            case RECOMMENDED: return 5;
            case SAVER: return 10;
            default: return 0;
        }
    }

    private static long totalRamMb(Context context) {
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        if (manager != null) manager.getMemoryInfo(info);
        return info.totalMem > 0 ? info.totalMem / (1024 * 1024) : 4096;
    }

    /**
     * Bash that runs {@code command} (with "$@") within the chosen limits. Tools that are missing
     * are skipped, so Claude still starts.
     */
    static String wrap(Context context, String command) {
        String mode = get(context);
        if (NONE.equals(mode)) return "exec " + command;
        StringBuilder script = new StringBuilder();
        int ram = ramMb(context, mode);
        if (ram > 0) script.append("export NODE_OPTIONS=\"--max-old-space-size=").append(ram).append(" ${NODE_OPTIONS:-}\"; ");
        script.append("L=; ");
        int nice = niceness(mode);
        if (nice > 0) script.append("command -v nice >/dev/null 2>&1 && L=\"nice -n ").append(nice).append("\"; ");
        int all = Runtime.getRuntime().availableProcessors();
        int cores = cores(mode);
        if (cores < all)
            script.append("command -v taskset >/dev/null 2>&1 && L=\"$L taskset -c 0-").append(cores - 1).append("\"; ");
        script.append("exec $L ").append(command);
        return script.toString();
    }

    /** "Recommended · 3 GB of RAM, 8 cores, lower priority", for Settings. */
    static String describe(Context context, String mode) {
        String name = ClaudedroidLocale.getString(context, nameOf(mode));
        if (NONE.equals(mode)) return name;
        String ram = String.format(Locale.ROOT, "%.1f GB", ramMb(context, mode) / 1024f).replace(".0 GB", " GB");
        return name + " · " + ClaudedroidLocale.getString(context, R.string.claudedroid_limits_summary,
            ram, cores(mode), Runtime.getRuntime().availableProcessors());
    }

    static int nameOf(String mode) {
        switch (mode) {
            case SAVER: return R.string.claudedroid_limits_saver;
            case NONE: return R.string.claudedroid_limits_none;
            default: return R.string.claudedroid_limits_recommended;
        }
    }

    static int textOf(String mode) {
        switch (mode) {
            case SAVER: return R.string.claudedroid_limits_saver_text;
            case NONE: return R.string.claudedroid_limits_none_text;
            default: return R.string.claudedroid_limits_recommended_text;
        }
    }
}

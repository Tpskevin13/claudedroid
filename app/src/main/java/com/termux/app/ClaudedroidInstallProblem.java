package com.termux.app;

import android.provider.Settings;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Claudedroid: why the installation failed, out of what the installer wrote, in words that say what
 * to do. The first one that matches is the one shown.
 */
enum ClaudedroidInstallProblem {

    SPACE(R.string.claudedroid_problem_space, R.string.claudedroid_problem_space_text, Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
        "no space left|enough free space|enospc|disk quota"),
    OFFLINE(R.string.claudedroid_problem_offline, R.string.claudedroid_problem_offline_text, Settings.ACTION_WIFI_SETTINGS, null),
    CLOCK(R.string.claudedroid_problem_clock, R.string.claudedroid_problem_clock_text, Settings.ACTION_DATE_SETTINGS,
        "certificate (is not yet valid|has expired)|not valid yet|release file .*(expired|not valid)"),
    DAMAGED(R.string.claudedroid_problem_damaged, R.string.claudedroid_problem_damaged_text, null,
        "checksum mismatch|hash sum mismatch"),
    START(R.string.claudedroid_problem_start, R.string.claudedroid_problem_start_text, null,
        "crashed during initialization|did not complete initialization|did not start after"),
    CONNECTION(R.string.claudedroid_problem_connection, R.string.claudedroid_problem_connection_text, Settings.ACTION_WIFI_SETTINGS,
        "timed out|could not resolve|failure resolving|failed to connect|could not connect|connection (reset|refused)|unreachable|failed to fetch"
            + "|curl: \\((6|7|18|28|35|52|56|92)\\)|could not query npm|binary download failed|apt-get (update|install).* failed"),
    OTHER(R.string.claudedroid_problem_other, R.string.claudedroid_problem_other_text, null, null);

    /** Less than this and it was the space, whatever the installer says. */
    private static final long NO_SPACE = 100_000_000L;

    final int title, text;
    /** The Android settings where it is solved, or null. */
    @Nullable final String settings;
    @Nullable private final Pattern mSigns;

    ClaudedroidInstallProblem(int title, int text, @Nullable String settings, @Nullable String signs) {
        this.title = title;
        this.text = text;
        this.settings = settings;
        mSigns = signs == null ? null : Pattern.compile(signs);
    }

    /** @param log what the installer wrote in this try */
    static ClaudedroidInstallProblem of(String log, boolean online, long free) {
        if (free < NO_SPACE) return SPACE;
        String text = log.toLowerCase(Locale.ROOT);
        for (ClaudedroidInstallProblem problem : values()) {
            if (problem == OFFLINE && !online) return OFFLINE;
            if (problem.mSigns != null && problem.mSigns.matcher(text).find()) return problem;
        }
        return OTHER;
    }
}

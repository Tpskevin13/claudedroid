package com.termux.app;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.provider.Settings;
import android.text.format.Formatter;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Claudedroid: whether Claude Code can be installed on this phone, shown before anything is
 * downloaded. It only asks Android: no server is contacted before the user chooses to install.
 */
final class ClaudedroidReady {

    /** What Claude Code and what it needs take up, with some room to work. */
    static final long SPACE_NEEDED = 1_300_000_000L;

    enum State { OK, WARNING, PROBLEM }

    static final class Line {
        final State state;
        final String text;
        /** The Android settings where it is solved, or null. */
        @Nullable final String settings;

        Line(State state, String text, @Nullable String settings) {
            this.state = state;
            this.text = text;
            this.settings = settings;
        }
    }

    private ClaudedroidReady() {}

    static List<Line> check(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo network = manager == null ? null : manager.getActiveNetworkInfo();
        boolean online = network != null && network.isConnected();
        return check(context, Build.VERSION.SDK_INT, Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a"),
            ClaudedroidDiagnostics.freeBytes(), online, online && manager.isActiveNetworkMetered());
    }

    static List<Line> check(Context context, int sdk, boolean arm64, long free, boolean online, boolean metered) {
        List<Line> lines = new ArrayList<>();
        boolean android = sdk >= Build.VERSION_CODES.O;
        lines.add(new Line(android ? State.OK : State.PROBLEM,
            context.getString(android ? R.string.claudedroid_ready_android : R.string.claudedroid_ready_android_bad), null));
        lines.add(new Line(arm64 ? State.OK : State.PROBLEM,
            context.getString(arm64 ? R.string.claudedroid_ready_processor : R.string.claudedroid_ready_processor_bad), null));
        boolean space = free >= SPACE_NEEDED;
        lines.add(new Line(space ? State.OK : State.PROBLEM, context.getString(space ? R.string.claudedroid_ready_space : R.string.claudedroid_ready_space_bad,
            Formatter.formatShortFileSize(context, free), Formatter.formatShortFileSize(context, SPACE_NEEDED)),
            space ? null : Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
        lines.add(new Line(!online || metered ? State.WARNING : State.OK, context.getString(!online ? R.string.claudedroid_ready_internet_bad
            : metered ? R.string.claudedroid_ready_internet_mobile : R.string.claudedroid_ready_internet),
            online ? null : Settings.ACTION_WIFI_SETTINGS));
        return lines;
    }

    /** Something without which the installation cannot end well. */
    static boolean canInstall(List<Line> lines) {
        for (Line line : lines) if (line.state == State.PROBLEM) return false;
        return true;
    }

    static void open(Context context, String settings) {
        for (String action : new String[]{settings, Settings.ACTION_SETTINGS}) { // not every phone has every screen
            try {
                context.startActivity(new Intent(action));
                return;
            } catch (RuntimeException ignored) {}
        }
    }
}

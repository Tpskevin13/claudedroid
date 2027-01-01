package com.termux.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.core.util.Consumer;

import com.termux.shared.logger.Logger;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Claudedroid: what goes away with each installed tool, and how much space that is. apt says it
 * without touching anything (-s); what the app or Claude Code need is never removed.
 */
final class ClaudedroidToolRemoval {

    private static final String LOG_TAG = "ClaudedroidToolRemoval";

    /** What the app's own system brings, and what install-claude.sh adds for Claude Code. */
    private static final Set<String> NEEDED = new HashSet<>(Arrays.asList(("pcre2 libandroid-selinux libandroid-support libc++ libgmp libiconv"
        + " ca-certificates zlib openssl coreutils libbz2 bzip2 diffutils gzip ncurses less liblzma libmd attr libacl libandroid-glob tar xz-utils zstd"
        + " dpkg findutils libgpg-error libassuan libgcrypt libnpth gpgv grep libnettle libunistring libidn2 libevent libnghttp2 libngtcp2 resolv-conf"
        + " libunbound libgnutls liblz4 sed termux-keyring termux-licenses xxhash apt readline libnghttp3 libssh2 libcurl curl dash libmpfr gawk procps"
        + " psmisc termux-am termux-am-socket termux-core termux-exec libandroid-posix-semaphore libcap-ng libsmartcols util-linux dialog termux-tools"
        + " bash command-not-found ed debianutils dos2unix inetutils libtirpc lsof nano net-tools patch unzip"
        + " jq oniguruma which ripgrep proot libtalloc glibc-repo glibc-runner").split(" ")));

    /** Everything that is removed, the tool too. */
    final List<String> packages = new ArrayList<>();
    /** Other programs that do not work without it: they go too. */
    final List<String> dependents = new ArrayList<>();
    long bytes;

    private ClaudedroidToolRemoval() {}

    static boolean isNeeded(String name) {
        return NEEDED.contains(name) || name.endsWith("-glibc");
    }

    /**
     * Lines "S package kilobytes" (installed), "O package" (already of no use to anybody: not this
     * tool's), and for each tool, by its number, "R 3 package" (it and who needs it) and "A 3 package"
     * (those and what only they used).
     */
    private static String script() {
        StringBuilder script = new StringBuilder("dpkg-query -W -f='S ${Package} ${Installed-Size}\\n'; "
            + "apt-get -s autoremove 2>/dev/null | sed -n 's/^Remv \\([^ ]*\\).*/O \\1/p'; "
            + "t() { n=$1; shift; p=$(dpkg-query -W -f='${db:Status-Status} ${Package}\\n' \"$@\" 2>/dev/null | sed -n 's/^installed //p'); "
            + "[ -n \"$p\" ] || return; apt-get -s remove $p 2>/dev/null | sed -n \"s/^Remv \\([^ ]*\\).*/R $n \\1/p\"; "
            + "apt-get -s --auto-remove remove $p 2>/dev/null | sed -n \"s/^Remv \\([^ ]*\\).*/A $n \\1/p\"; }; ");
        for (int i = 0; i < ClaudedroidTools.TOOLS.length; i++) {
            ClaudedroidTools.Tool tool = ClaudedroidTools.TOOLS[i];
            StringBuilder own = new StringBuilder(); // "zip unzip": unzip stays
            for (String name : tool.packages.split(" ")) if (!isNeeded(name)) own.append(' ').append(name);
            if (own.length() > 0 && tool.isInstalled()) script.append("t ").append(i).append(own).append("; ");
        }
        return script.toString();
    }

    /** What can be removed, by tool. A tool that takes something needed with it is not there. */
    static Map<ClaudedroidTools.Tool, ClaudedroidToolRemoval> parse(Iterable<String> lines) {
        Map<String, Long> sizes = new HashMap<>();
        Set<String> orphans = new HashSet<>(), needed = new HashSet<>();
        Map<String, ClaudedroidToolRemoval> found = new LinkedHashMap<>();
        for (String line : lines) {
            String[] parts = line.trim().split(" ");
            try {
                if (parts[0].equals("S") && parts.length == 3) sizes.put(parts[1], Long.parseLong(parts[2]) * 1024);
                else if (parts[0].equals("O") && parts.length == 2) orphans.add(parts[1]);
                else if ((parts[0].equals("R") || parts[0].equals("A")) && parts.length == 3) {
                    if (isNeeded(parts[2])) needed.add(parts[1]);
                    if (!found.containsKey(parts[1])) found.put(parts[1], new ClaudedroidToolRemoval());
                    ClaudedroidToolRemoval removal = found.get(parts[1]);
                    if (parts[0].equals("R")) removal.dependents.add(parts[2]);
                    if (!removal.packages.contains(parts[2]) && !(parts[0].equals("A") && orphans.contains(parts[2]))) removal.packages.add(parts[2]);
                }
            } catch (NumberFormatException ignored) {} // a package without a size
        }
        Map<ClaudedroidTools.Tool, ClaudedroidToolRemoval> removals = new LinkedHashMap<>();
        for (Map.Entry<String, ClaudedroidToolRemoval> entry : found.entrySet()) {
            if (needed.contains(entry.getKey())) continue;
            ClaudedroidTools.Tool tool = ClaudedroidTools.TOOLS[Integer.parseInt(entry.getKey())];
            ClaudedroidToolRemoval removal = entry.getValue();
            removal.dependents.removeAll(Arrays.asList(tool.packages.split(" ")));
            for (String name : removal.packages) if (sizes.containsKey(name)) removal.bytes += sizes.get(name);
            removals.put(tool, removal);
        }
        return removals;
    }

    /** Looks at what is installed, in the background. @param then on the main thread */
    static void look(Context context, Consumer<Map<ClaudedroidTools.Tool, ClaudedroidToolRemoval>> then) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            List<String> lines = new ArrayList<>();
            try {
                Process process = ClaudedroidProcess.startBash(app, false, "-c", script() + "true");
                process.getOutputStream().close();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) lines.add(line);
                }
                if (process.waitFor() != 0) lines.clear(); // half an answer is not safe
            } catch (Exception e) {
                Logger.logDebug(LOG_TAG, "The sizes could not be read: " + e.getMessage());
                lines.clear();
            }
            Map<ClaudedroidTools.Tool, ClaudedroidToolRemoval> removals = parse(lines);
            new Handler(Looper.getMainLooper()).post(() -> then.accept(removals));
        }, "claudedroid-tool-sizes").start();
    }

    /** Removes exactly these: dpkg refuses, and removes nothing else, if something new needs them. */
    void remove(Context context, ClaudedroidTools.Listener listener) {
        StringBuilder script = new StringBuilder("dpkg --remove");
        for (String name : packages) script.append(' ').append(name);
        ClaudedroidTools.run(context, script.toString(), listener);
    }
}

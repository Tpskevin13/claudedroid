package com.termux.app;

import android.net.Uri;
import android.os.Build;

import androidx.annotation.Nullable;

import com.termux.BuildConfig;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Claudedroid: the text of a problem report. It goes to a public GitHub issue, so everything that
 * may be private is taken out ({@link #redact}); when in doubt, it takes out too much. It never
 * includes chats, and the user reads and edits it before GitHub opens.
 */
final class ClaudedroidReport {

    /** GitHub refuses longer links, and the text goes in the link. */
    static final int MAX_URL = 7000;
    private static final int LOG_LINES = 40;
    private static final int LOG_LINE_LENGTH = 300;

    private ClaudedroidReport() {}

    // ---------------------------------------------------------------- private data

    /** Sites whose name says nothing about the user. Only the name is kept, never the rest of the link. */
    private static final List<String> KNOWN_HOSTS = Arrays.asList("github.com", "raw.githubusercontent.com", "api.github.com",
        "claude.ai", "downloads.claude.ai", "api.anthropic.com", "storage.googleapis.com", "packages.termux.dev", "registry.npmjs.org");

    private static final Pattern URL = Pattern.compile("(?i)\\b([a-z][a-z0-9+.-]*)://([^\\s\"'<>)\\]]+)");
    private static final Pattern EMAIL = Pattern.compile("[\\w.%+-]+@[\\w-]+(?:\\.[\\w-]+)+");
    /** Keys with a known start: Anthropic, GitHub, Google, AWS, Slack, GitLab, and JWT. */
    private static final Pattern KEY = Pattern.compile(
        "\\b(?:sk-[\\w-]{8,}|gh[pousr]_\\w{8,}|github_pat_\\w{8,}|AIza[\\w-]{20,}|AKIA\\w{12,}|xox[a-z]-[\\w-]{8,}|glpat-[\\w-]{8,}|eyJ[\\w-]{4,}(?:\\.[\\w-]*)*)");
    private static final Pattern BEARER = Pattern.compile("(?i)\\b(bearer|basic)\\s+[\\w.~+/=-]{6,}");
    /** "password=...", "API_KEY: ...", "\"token\": \"...\"": to the end of the line, it may have spaces. */
    private static final Pattern NAMED_SECRET = Pattern.compile(
        "(?i)([\\w-]*(?:api[_-]?key|token|secret|passw(?:or)?d|passphrase|authorization|cookie|credential)[\\w-]*[\"']?\\s*[=:]\\s*)\\S.*");
    /** Folders with names the user chose, to the end of the path (they may have spaces). */
    private static final Pattern PATH = Pattern.compile(
        "((?:/storage/[\\w-]+(?:/\\d+)?|/sdcard|/mnt/[\\w-]+|(?:~|/home)/(?:projects|storage)))/[^\"'`:\\n]+");
    private static final Pattern IPV4 = Pattern.compile("(?<![\\w.])\\d{1,3}(?:\\.\\d{1,3}){3}(?![\\w.])");
    /** IPv6 and MAC addresses. A time (12:30:45) has only three groups. */
    private static final Pattern IPV6 = Pattern.compile("(?i)(?<![\\w:])(?:[0-9a-f]{0,4}:){3,}[0-9a-f]{0,4}(?![\\w:])");
    private static final Pattern PHONE = Pattern.compile("(?<!\\w)\\+\\d[\\d ()-]{7,}\\d");
    /** Any other long text of letters and digits together. */
    private static final Pattern LONG = Pattern.compile("(?<![\\w-])(?=[\\w-]*\\d)(?=[\\w-]*[A-Za-z])[\\w-]{32,}");

    /** The text without keys, links, emails, addresses, folder names and the given words (user names). */
    static String redact(String text, String... words) {
        text = text.replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", "");
        text = KEY.matcher(text).replaceAll("[key]");
        Matcher url = URL.matcher(text);
        StringBuffer out = new StringBuffer();
        while (url.find()) {
            String host = url.group(2).split("[/?#]", 2)[0].toLowerCase(java.util.Locale.ROOT);
            url.appendReplacement(out, Matcher.quoteReplacement(KNOWN_HOSTS.contains(host) ? "https://" + host + "/[...]" : "[link]"));
        }
        text = url.appendTail(out).toString();
        text = BEARER.matcher(text).replaceAll("$1 [key]");
        text = NAMED_SECRET.matcher(text).replaceAll("$1[key]");
        text = EMAIL.matcher(text).replaceAll("[email]");
        text = PATH.matcher(text).replaceAll("$1/[...]");
        text = IPV4.matcher(text).replaceAll("[address]");
        text = IPV6.matcher(text).replaceAll("[address]");
        text = PHONE.matcher(text).replaceAll("[phone]");
        text = LONG.matcher(text).replaceAll("[key]");
        for (String word : words)
            if (word != null && word.length() > 2)
                text = Pattern.compile("(?i)(?<!\\w)" + Pattern.quote(word) + "(?!\\w)").matcher(text).replaceAll("[user]");
        return text;
    }

    // ---------------------------------------------------------------- the report

    /**
     * The report, short enough for the link. In English, like the repository. Reads files: not on the main thread.
     *
     * @param installedAt when this version was installed: an older crash is from another version.
     */
    static String build(Map<ClaudedroidDiagnostics.Check, ClaudedroidDiagnostics.Result> results,
                        @Nullable ClaudedroidDiagnostics.Cut cut, @Nullable String userName, long installedAt) {
        StringBuilder text = new StringBuilder("**What happened**\n\n\n**What I did before**\n\n\n**Phone**\n")
            .append("- Claudedroid ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
            .append("- ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            .append("- Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            .append("\n**Diagnostics**\n");
        for (Map.Entry<ClaudedroidDiagnostics.Check, ClaudedroidDiagnostics.Result> entry : results.entrySet()) {
            text.append("- ").append(entry.getKey().reportName).append(": ").append(entry.getValue().state);
            // The other texts are in the app's language and only repeat the state.
            if (entry.getValue().state == ClaudedroidDiagnostics.State.OK && entry.getKey() == ClaudedroidDiagnostics.Check.CLAUDE)
                text.append(" · ").append(redact(entry.getValue().text, userName));
            text.append('\n');
        }
        if (cut != null) text.append("- Last answer cut off: ").append(cut).append('\n');

        // The crash first: when it does not all fit, the last ones are shortened.
        List<String> titles = new ArrayList<>(), logs = new ArrayList<>();
        addLog(titles, logs, "Last crash", head(readIfRecent(crashLog(), installedAt)), userName);
        if (isBad(results, ClaudedroidDiagnostics.Check.CLAUDE) || isBad(results, ClaudedroidDiagnostics.Check.SYSTEM))
            addLog(titles, logs, "install.log", tail(readIfRecent(ClaudedroidInstaller.getLogFile())), userName);
        addLog(titles, logs, "tools.log", tail(readIfRecent(new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/tools.log"))), userName);
        for (int i = 0; i < logs.size(); i++) {
            String log = fit(text + "\n**" + titles.get(i) + "**\n```\n", logs.get(i), "\n```\n");
            if (!log.isEmpty()) text.append("\n**").append(titles.get(i)).append("**\n```\n").append(log).append("\n```\n");
        }
        return text.toString();
    }

    private static boolean isBad(Map<ClaudedroidDiagnostics.Check, ClaudedroidDiagnostics.Result> results, ClaudedroidDiagnostics.Check check) {
        ClaudedroidDiagnostics.Result result = results.get(check);
        return result != null && result.state != ClaudedroidDiagnostics.State.OK;
    }

    private static void addLog(List<String> titles, List<String> logs, String title, String log, @Nullable String userName) {
        log = redact(log, userName).replace("```", "'''").trim();
        if (log.isEmpty()) return;
        titles.add(title);
        logs.add(log);
    }

    private static File crashLog() {
        File log = new File(TermuxConstants.TERMUX_CRASH_LOG_FILE_PATH);
        return log.isFile() ? log : new File(TermuxConstants.TERMUX_CRASH_LOG_BACKUP_FILE_PATH);
    }

    /** "" for a file that is missing or older than two weeks: it has nothing to do with the problem. */
    private static String readIfRecent(File file) {
        return readIfRecent(file, 0);
    }

    /** Same, also "" if it was written before since. */
    static String readIfRecent(File file, long since) {
        long oldest = Math.max(since, System.currentTimeMillis() - 14 * 24 * 3600_000L);
        if (!file.isFile() || file.lastModified() < oldest) return "";
        try (java.io.RandomAccessFile in = new java.io.RandomAccessFile(file, "r")) {
            // Never the whole of a huge log: its end (the beginning, if it is small, comes with it).
            int size = (int) Math.min(in.length(), 64 * 1024);
            in.seek(in.length() - size);
            byte[] bytes = new byte[size];
            in.readFully(bytes);
            String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            return size == in.length() ? text : text.substring(text.indexOf('\n') + 1); // the first line is cut
        } catch (Exception e) {
            return "";
        }
    }

    static String head(String log) {
        String[] lines = log.trim().split("\n");
        return join(lines, 0, Math.min(lines.length, LOG_LINES));
    }

    static String tail(String log) {
        String[] lines = log.trim().split("\n");
        return join(lines, Math.max(0, lines.length - LOG_LINES), lines.length);
    }

    private static String join(String[] lines, int from, int to) {
        StringBuilder text = new StringBuilder();
        for (int i = from; i < to; i++) {
            // Cut only at a space: half a key would not be recognized, and so not taken out.
            String line = lines[i];
            if (line.length() > LOG_LINE_LENGTH) {
                int space = line.lastIndexOf(' ', LOG_LINE_LENGTH);
                line = (space > 0 ? line.substring(0, space) : "") + " …";
            }
            text.append(line).append('\n');
        }
        return text.toString();
    }

    /** The last lines of log that still fit in the link, between before and after. */
    static String fit(String before, String log, String after) {
        while (!log.isEmpty() && issueUrl(before + log + after).length() > MAX_URL) {
            int end = log.indexOf('\n');
            log = end < 0 ? "" : log.substring(end + 1);
        }
        return log;
    }

    /** A new issue on GitHub with the text filled in. Nothing is published until the user sends it there. */
    static String issueUrl(String body) {
        return ClaudedroidSettingsActivity.REPO_URL + "/issues/new?body=" + Uri.encode(body);
    }

    /** Same, cutting what does not fit (the user wrote a long text). */
    static String issueUrlThatFits(String body) {
        String url = issueUrl(body);
        while (url.length() > MAX_URL && !body.isEmpty()) {
            int cut = Math.max(0, body.length() - 200);
            if (cut > 0 && Character.isLowSurrogate(body.charAt(cut))) cut--; // not half an emoji
            body = body.substring(0, cut);
            url = issueUrl(body);
        }
        return url;
    }
}

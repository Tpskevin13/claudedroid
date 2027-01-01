package com.termux.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Claudedroid: how much Claude is used: the tokens and their estimated cost, of each day and each
 * project, in ~/.claudedroid/usage.json. {@link ClaudedroidUsageActivity} shows it. When a day goes
 * over the limit that the user chose there is a notification, and when a month gets near its limit
 * and over it; nothing is stopped.
 */
final class ClaudedroidUsage {

    static final String FILE = ".claudedroid/usage.json";
    private static final String LOG_TAG = "ClaudedroidUsage";
    private static final String PREFS = "claudedroid_options", KEY_COST = "limit_cost", KEY_TOKENS = "limit_tokens",
        KEY_MONTH_COST = "limit_month_cost", KEY_MONTH_TOKENS = "limit_month_tokens";
    /** From this part of the month's limit on, it tells. */
    static final double NEAR = 0.8;
    private static final int KEEP_DAYS = 400;

    /** The file is only read and written here, one thing after another. */
    private static final ExecutorService sWorker = Executors.newSingleThreadExecutor();

    private ClaudedroidUsage() {}

    static final class Amount {
        long tokens;
        double cost;

        double get(boolean inCost) {
            return inCost ? cost : tokens;
        }

        void add(Amount other) {
            tokens += other.tokens;
            cost += other.cost;
        }
    }

    /** What the file says. */
    static final class Log {
        /** By day ("2026-12-23"), then by project. */
        final TreeMap<String, Map<String, Amount>> days = new TreeMap<>();
        /** The projects' names: they can be gone. */
        final Map<String, String> names = new HashMap<>();
        /** The last day with a notification for each limit. */
        String toldCost = "", toldTokens = "";
        /** The month and what was told: "2027-01 near", "2027-01 passed". */
        String toldMonthCost = "", toldMonthTokens = "";

        void add(String day, String projectId, String name, long tokens, double cost) {
            Map<String, Amount> projects = days.get(day);
            if (projects == null) days.put(day, projects = new HashMap<>());
            Amount amount = projects.get(projectId);
            if (amount == null) projects.put(projectId, amount = new Amount());
            amount.tokens += tokens;
            amount.cost += cost;
            names.put(projectId, name);
        }

        /** @param projectId null for all of them */
        Amount of(String day, @Nullable String projectId) {
            Amount total = new Amount();
            Map<String, Amount> projects = days.get(day);
            if (projects != null) for (Map.Entry<String, Amount> project : projects.entrySet())
                if (projectId == null || projectId.equals(project.getKey())) total.add(project.getValue());
            return total;
        }

        /** All the projects, in the month of a day. */
        Amount ofMonth(String day) {
            Amount total = new Amount();
            String month = day.substring(0, 7);
            for (String each : days.keySet()) if (each.startsWith(month)) total.add(of(each, null));
            return total;
        }

        JSONObject toJson() throws Exception {
            JSONObject all = new JSONObject();
            for (Map.Entry<String, Map<String, Amount>> day : days.entrySet()) {
                JSONObject projects = new JSONObject();
                for (Map.Entry<String, Amount> project : day.getValue().entrySet())
                    projects.put(project.getKey(), new JSONArray().put(project.getValue().tokens).put(project.getValue().cost));
                all.put(day.getKey(), projects);
            }
            return new JSONObject().put("days", all).put("names", new JSONObject(names)).put("told_cost", toldCost).put("told_tokens", toldTokens)
                .put("told_month_cost", toldMonthCost).put("told_month_tokens", toldMonthTokens);
        }

        static Log fromJson(JSONObject json) {
            Log log = new Log();
            log.toldCost = json.optString("told_cost");
            log.toldTokens = json.optString("told_tokens");
            log.toldMonthCost = json.optString("told_month_cost");
            log.toldMonthTokens = json.optString("told_month_tokens");
            JSONObject names = json.optJSONObject("names"), all = json.optJSONObject("days");
            if (all == null) return log;
            for (Iterator<String> days = all.keys(); days.hasNext(); ) {
                String day = days.next();
                JSONObject projects = all.optJSONObject(day);
                if (projects == null) continue;
                for (Iterator<String> ids = projects.keys(); ids.hasNext(); ) {
                    String id = ids.next();
                    JSONArray amount = projects.optJSONArray(id);
                    if (amount != null) log.add(day, id, names == null ? id : names.optString(id, id), amount.optLong(0), amount.optDouble(1, 0));
                }
            }
            return log;
        }
    }

    // ---------------------------------------------------------------- counting

    /** The first time there is no file: it starts with what the saved chats say, each on the day of its last message. */
    static void prepare(Context context) {
        Context app = context.getApplicationContext();
        sWorker.execute(() -> {
            if (file().exists()) return;
            Log log = new Log();
            for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(app)) {
                addChat(log, project, ClaudedroidProjects.getChatFile(project.id));
                for (File folder : new File[]{ClaudedroidProjects.getHistoryDirectory(project.id), ClaudedroidProjects.getArchiveDirectory(project.id)}) {
                    File[] chats = folder.listFiles((dir, name) -> name.endsWith(".json"));
                    if (chats != null) for (File chat : chats) addChat(log, project, chat);
                }
            }
            if (!log.days.isEmpty()) write(log);
        });
    }

    private static void addChat(Log log, ClaudedroidProjects.Project project, File file) {
        if (!file.isFile()) return;
        try {
            JSONObject chat = new JSONObject(ClaudedroidTheme.readFile(file));
            long tokens = chat.optLong("tokens");
            double cost = chat.optDouble("cost", 0);
            if (tokens > 0 || cost > 0) log.add(day(chat.optLong("date", file.lastModified())), project.id, project.name, tokens, cost);
        } catch (Exception e) {
            Logger.logDebug(LOG_TAG, "Bad saved chat " + file + ": " + e.getMessage());
        }
    }

    /** Claude ended a turn, or a scheduled task. */
    static void add(Context context, ClaudedroidProjects.Project project, long tokens, double cost) {
        if (tokens <= 0 && cost <= 0) return;
        Context app = context.getApplicationContext();
        String today = day(System.currentTimeMillis());
        sWorker.execute(() -> {
            Log log = read();
            log.add(today, project.id, project.name, tokens, cost);
            Calendar oldest = Calendar.getInstance();
            oldest.add(Calendar.DATE, -KEEP_DAYS);
            log.days.headMap(day(oldest.getTimeInMillis())).clear();
            String passed = passed(app, log, today);
            MonthNotice month = month(app, log, today);
            write(log);
            if (passed != null) ClaudedroidNotifications.notifyUsage(app, passed);
            if (month != null) ClaudedroidNotifications.notifyMonth(app, month.title, month.text);
        });
    }

    /** What to say when a limit was just passed: once a day each. Null when there is nothing to say. */
    @Nullable
    static String passed(Context context, Log log, String today) {
        String text = null;
        for (boolean inCost : new boolean[]{false, true}) {
            double limit = getLimit(context, inCost), used = log.of(today, null).get(inCost);
            if (limit <= 0 || used <= limit || today.equals(inCost ? log.toldCost : log.toldTokens)) continue;
            if (inCost) log.toldCost = today;
            else log.toldTokens = today;
            text = ClaudedroidLocale.getString(context, R.string.claudedroid_usage_passed_text, format(used, inCost), format(limit, inCost));
        }
        return text;
    }

    static final class MonthNotice {
        final int title;
        final String text;

        MonthNotice(int title, String text) {
            this.title = title;
            this.text = text;
        }
    }

    /** What to say when the month got near its limit, and when it went over it: once each. */
    @Nullable
    static MonthNotice month(Context context, Log log, String today) {
        MonthNotice notice = null;
        for (boolean inCost : new boolean[]{false, true}) {
            double limit = getMonthLimit(context, inCost), used = log.ofMonth(today).get(inCost);
            if (limit <= 0 || used < limit * NEAR) continue;
            boolean passed = used > limit;
            String month = today.substring(0, 7), told = inCost ? log.toldMonthCost : log.toldMonthTokens, now = month + (passed ? " passed" : " near");
            if (told.equals(now) || told.equals(month + " passed")) continue;
            if (inCost) log.toldMonthCost = now;
            else log.toldMonthTokens = now;
            notice = new MonthNotice(passed ? R.string.claudedroid_usage_month_passed : R.string.claudedroid_usage_month_near,
                ClaudedroidLocale.getString(context, R.string.claudedroid_usage_month_told, format(used, inCost), format(limit, inCost)));
        }
        return notice;
    }

    /** Reads it in the background. @param then on the main thread */
    static void load(androidx.core.util.Consumer<Log> then) {
        sWorker.execute(() -> {
            Log log = read();
            new Handler(Looper.getMainLooper()).post(() -> then.accept(log));
        });
    }

    private static File file() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, FILE);
    }

    private static Log read() {
        String text = file().isFile() ? ClaudedroidTheme.readFile(file()) : null;
        if (text == null || text.isEmpty()) return new Log();
        try {
            return Log.fromJson(new JSONObject(text));
        } catch (Exception e) {
            Logger.logError(LOG_TAG, "The usage could not be read: " + e.getMessage());
            return new Log();
        }
    }

    private static void write(Log log) {
        try {
            ClaudedroidTheme.writeFile(file(), log.toJson().toString());
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "The usage could not be saved", e);
        }
    }

    // ---------------------------------------------------------------- limits

    /** The most for a day, or 0: no limit. */
    static double getLimit(Context context, boolean inCost) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return inCost ? prefs.getFloat(KEY_COST, 0) : prefs.getLong(KEY_TOKENS, 0);
    }

    static void setLimit(Context context, boolean inCost, double limit) {
        SharedPreferences.Editor prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (limit <= 0) prefs.remove(inCost ? KEY_COST : KEY_TOKENS).apply();
        else if (inCost) prefs.putFloat(KEY_COST, (float) limit).apply();
        else prefs.putLong(KEY_TOKENS, Math.round(limit)).apply();
        sWorker.execute(() -> { // the new one counts today too
            if (!file().exists()) return;
            Log log = read();
            if (inCost) log.toldCost = "";
            else log.toldTokens = "";
            write(log);
        });
    }

    /** The most for a month, or 0: no limit. */
    static double getMonthLimit(Context context, boolean inCost) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return inCost ? prefs.getFloat(KEY_MONTH_COST, 0) : prefs.getLong(KEY_MONTH_TOKENS, 0);
    }

    static void setMonthLimit(Context context, boolean inCost, double limit) {
        SharedPreferences.Editor prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (limit <= 0) prefs.remove(inCost ? KEY_MONTH_COST : KEY_MONTH_TOKENS).apply();
        else if (inCost) prefs.putFloat(KEY_MONTH_COST, (float) limit).apply();
        else prefs.putLong(KEY_MONTH_TOKENS, Math.round(limit)).apply();
        sWorker.execute(() -> { // the new one counts what this month already used
            if (!file().exists()) return;
            Log log = read();
            if (inCost) log.toldMonthCost = "";
            else log.toldMonthTokens = "";
            write(log);
        });
    }

    // ---------------------------------------------------------------- texts

    /** A day as the file names it, in the phone's time zone. */
    static String day(long time) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date(time));
    }

    static String format(double amount, boolean inCost) {
        return !inCost ? formatTokens(Math.round(amount)) : amount == 0 ? "$0" : formatCost(amount);
    }

    /** 1234 → "1.2k", 2000 → "2k". */
    static String formatTokens(long tokens) {
        if (tokens < 1000) return String.valueOf(tokens);
        boolean millions = tokens >= 999_950; // "1M", not "1000k"
        return String.format(Locale.US, "%.1f", tokens / (millions ? 1_000_000.0 : 1000.0)).replace(".0", "") + (millions ? "M" : "k");
    }

    static String formatCost(double cost) {
        return String.format(Locale.US, cost < 0.01 ? "$%.4f" : "$%.2f", cost);
    }
}

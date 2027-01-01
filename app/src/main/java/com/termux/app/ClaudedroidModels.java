package com.termux.app;

import android.content.Context;

import androidx.annotation.Nullable;

import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Claudedroid: the models, effort levels and slash commands Claude Code offers. It sends them when
 * it starts; they are kept in ~/.claudedroid, so the lists open at once the next time.
 */
final class ClaudedroidModels {

    private static final String KEY_MODEL = "model";
    private static final String KEY_EFFORT = "effort";

    private ClaudedroidModels() {}

    private static android.content.SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(ClaudedroidChat.PREFS, Context.MODE_PRIVATE);
    }

    /** A model Claude Code offers (the same list as /model in the terminal). */
    static final class Model {
        /** What to pass to --model / set_model: "default", "opus", "claude-opus-5"... */
        final String value;
        /** "Opus 5.5", "Default (recommended)"... */
        final String name;
        final String description;
        /** Older models, shown under "More models". */
        final boolean more;

        Model(String value, String name, String description, boolean more) {
            this.value = value;
            this.name = name;
            this.description = description;
            this.more = more;
        }
    }

    /** A slash command Claude Code offers (built in, from a plugin or the user's own). */
    static final class Command {
        final String name;
        final String description;

        Command(String name, String description) {
            this.name = name;
            this.description = description;
        }
    }

    /** Until Claude Code has sent its list: the aliases every version knows. */
    private static final String[][] FALLBACK_MODELS = {
        {"default", "Default"}, {"opus", "Opus"}, {"sonnet", "Sonnet"}, {"haiku", "Haiku"}};

    /** The model new chats start with ("default", "opus", "claude-opus-5"...). */
    static String getDefault(Context context) {
        String model = prefs(context).getString(KEY_MODEL, "");
        return model.isEmpty() ? "default" : model;
    }

    static void setDefault(Context context, String model) {
        prefs(context).edit().putString(KEY_MODEL, model).apply();
    }

    private static File getModelsFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/models.json");
    }

    /** The models' file, read once: it changes only when Claude Code sends another list. */
    @Nullable private static JSONArray sList;

    private static JSONArray modelList() {
        if (sList == null) {
            try {
                sList = new JSONArray(ClaudedroidTheme.readFile(getModelsFile()));
            } catch (JSONException e) {
                sList = new JSONArray();
            }
        }
        return sList;
    }

    /** Claude Code sent its lists: kept for the next times. */
    static void save(JSONArray models) {
        ClaudedroidTheme.writeFile(getModelsFile(), models.toString());
        sList = models;
    }

    static void saveCommands(JSONArray commands) {
        ClaudedroidTheme.writeFile(getCommandsFile(), commands.toString());
    }

    /** The files were replaced (a backup): they are read again. */
    static void forget() {
        sList = null;
    }

    /** The models Claude Code offers (saved from its last start), or the basic aliases. */
    static List<Model> list() {
        List<Model> models = new ArrayList<>();
        JSONArray array = modelList();
        for (int i = 0; i < array.length(); i++) {
            JSONObject model = array.optJSONObject(i);
            String value = model == null ? "" : model.optString("value");
            if (value.isEmpty()) continue;
            models.add(new Model(value, model.optString("displayName", value),
                plain(model.optString("description")), model.optBoolean("overflow")));
        }
        if (models.isEmpty())
            for (String[] model : FALLBACK_MODELS) models.add(new Model(model[0], model[1], "", false));
        return models;
    }

    /** "Use the default model (currently Opus 5.5) · $5/$25 per Mtok", of an account that pays for what it uses: only the model's name and the rest. */
    static String plain(String description) {
        int dot = description.indexOf(" · ");
        String first = dot > 0 ? description.substring(0, dot) : description;
        java.util.regex.Matcher current = java.util.regex.Pattern.compile("^Use the default model \\(currently (.+)\\)$").matcher(first);
        return current.matches() ? current.group(1) + description.substring(first.length()) : description;
    }

    static boolean isKnown() {
        return getModelsFile().length() > 0;
    }

    /** A model's name ("Opus 5.5"); "Default" shows the model it stands for. */
    static String getName(String chosen) {
        for (Model model : list())
            if (model.value.equals(chosen)) {
                if (!"default".equals(chosen)) return model.name;
                // "Opus 5.5 · For complex work…": the name is before the dot.
                int dot = model.description.indexOf(" · ");
                return dot > 0 ? model.description.substring(0, dot) : model.name;
            }
        return chosen.isEmpty() ? chosen : Character.toUpperCase(chosen.charAt(0)) + chosen.substring(1);
    }

    /** The effort new chats start with ("low"... "max"), or "" for the model's own. */
    static String getDefaultEffort(Context context) {
        return prefs(context).getString(KEY_EFFORT, "");
    }

    /** The effort levels of a model, as Claude Code lists them (empty: it has none). */
    static List<String> getEffortLevels(String chosen) {
        List<String> levels = new ArrayList<>();
        JSONArray array = modelList();
        for (int i = 0; i < array.length(); i++) {
            JSONObject model = array.optJSONObject(i);
            if (model == null || !chosen.equals(model.optString("value")) || !model.optBoolean("supportsEffort")) continue;
            JSONArray supported = model.optJSONArray("supportedEffortLevels");
            for (int j = 0; supported != null && j < supported.length(); j++) levels.add(supported.optString(j));
        }
        return levels;
    }

    static void setDefaultEffort(Context context, String effort) {
        prefs(context).edit().putString(KEY_EFFORT, effort).apply();
    }

    /** Whether a model can work with Ultracode: the ones with the "xhigh" effort, as Claude Code decides it. */
    static boolean hasUltracode(String model) {
        return getEffortLevels(model).contains("xhigh");
    }

    /** For "claude": a model, and an effort if that model has it. */
    static List<String> claudeArguments(String model, String effort) {
        List<String> arguments = new ArrayList<>();
        if (!"default".equals(model)) java.util.Collections.addAll(arguments, "--model", model);
        if (!effort.isEmpty() && getEffortLevels(model).contains(effort)) java.util.Collections.addAll(arguments, "--effort", effort);
        return arguments;
    }

    private static File getCommandsFile() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/commands.json");
    }

    static boolean hasCommands() {
        return getCommandsFile().isFile();
    }

    /** The slash commands of Claude Code's last start. */
    static List<Command> getCommands() {
        List<Command> commands = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(ClaudedroidTheme.readFile(getCommandsFile()));
            for (int i = 0; i < array.length(); i++) {
                JSONObject command = array.getJSONObject(i);
                String name = command.optString("name");
                if (!name.isEmpty()) commands.add(new Command(name, command.optString("description")));
            }
        } catch (Exception ignored) {}
        return commands;
    }
}

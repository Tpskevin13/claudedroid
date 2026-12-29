package com.termux.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.ClaudedroidProot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Claudedroid: MCP servers the user adds in the chat's session panel (a name, its address and,
 * if it asks for one, a token). Claude Code connects to the enabled ones, together with the
 * phone's own server ({@link ClaudedroidPhone}), through one --mcp-config file.
 */
final class ClaudedroidMcp {

    private static final String LOG_TAG = "ClaudedroidMcp";
    private static final String PREFS = "claudedroid_mcp";
    private static final String KEY_SERVERS = "servers";

    static final class Server {
        String name;
        String url;
        String token;
        boolean enabled;

        Server(String name, String url, String token, boolean enabled) {
            this.name = name;
            this.url = url;
            this.token = token;
            this.enabled = enabled;
        }
    }

    /** What Claude Code said of each server when the chat started ("connected", "failed"...). */
    private static final Map<String, String> sStatus = new HashMap<>();

    private ClaudedroidMcp() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static List<Server> list(Context context) {
        List<Server> servers = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs(context).getString(KEY_SERVERS, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                servers.add(new Server(item.optString("name"), item.optString("url"), item.optString("token"), item.optBoolean("enabled", true)));
            }
        } catch (JSONException e) {
            Logger.logError(LOG_TAG, "Bad MCP server list: " + e.getMessage());
        }
        return servers;
    }

    private static void save(Context context, List<Server> servers) {
        JSONArray array = new JSONArray();
        try {
            for (Server server : servers)
                array.put(new JSONObject().put("name", server.name).put("url", server.url)
                    .put("token", server.token).put("enabled", server.enabled));
        } catch (JSONException ignored) {}
        prefs(context).edit().putString(KEY_SERVERS, array.toString()).apply();
        ClaudedroidChat.restart(); // the next message connects to the new list
    }

    static int countEnabled(Context context) {
        int count = 0;
        for (Server server : list(context)) if (server.enabled) count++;
        return count;
    }

    /** From the chat's "init" message: how each server connected. */
    static void onInit(@Nullable JSONArray servers) {
        synchronized (sStatus) {
            sStatus.clear();
            for (int i = 0; servers != null && i < servers.length(); i++) {
                JSONObject server = servers.optJSONObject(i);
                if (server != null) sStatus.put(server.optString("name"), server.optString("status"));
            }
        }
    }

    @Nullable
    private static String status(String name) {
        synchronized (sStatus) {
            return sStatus.get(name);
        }
    }

    // ---------------------------------------------------------------- Claude Code

    /**
     * --mcp-config with the phone's server (if on) and the enabled servers, and the phone's allowed tools.
     * @param chat which chat starts it: two cannot use the phone's screen at once
     */
    static List<String> claudeArguments(Context context, int chat) {
        List<String> arguments = new ArrayList<>();
        try {
            JSONObject servers = new JSONObject();
            for (Server server : list(context)) {
                if (!server.enabled) continue;
                JSONObject config = new JSONObject().put("type", "http").put("url", server.url);
                if (!server.token.isEmpty())
                    config.put("headers", new JSONObject().put("Authorization", "Bearer " + server.token));
                servers.put(server.name, config);
            }
            JSONObject phone = ClaudedroidPhone.serverConfig(context, chat);
            if (phone != null) servers.put(ClaudedroidPhone.SERVER, phone);
            JSONObject power = ClaudedroidPower.serverConfig(context); // never in --allowedTools: every command asks, unless the user allowed everything
            if (power != null) servers.put(ClaudedroidPower.SERVER, power);
            JSONObject media = ClaudedroidPhone.configFor(ClaudedroidMediaTools.PATH);
            if (media != null) servers.put(ClaudedroidMediaTools.SERVER, media);
            if (servers.length() == 0) return arguments;

            File file = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".claudedroid/mcp.json");
            //noinspection ResultOfMethodCallIgnored
            file.getParentFile().mkdirs();
            ClaudedroidTheme.writeFile(file, new JSONObject().put("mcpServers", servers).toString());
            // Tokens inside: readable by this app only.
            //noinspection ResultOfMethodCallIgnored
            file.setReadable(false, false);
            //noinspection ResultOfMethodCallIgnored
            file.setReadable(true, true);
            arguments.add("--mcp-config");
            arguments.add(ClaudedroidProot.toVirtualPath(file.getAbsolutePath()));
            List<String> allowed = new ArrayList<>();
            if (phone != null) allowed.add(ClaudedroidPhone.allowedTools(context));
            if (media != null) allowed.add(ClaudedroidMediaTools.allowedTools());
            if (!allowed.isEmpty()) {
                arguments.add("--allowedTools");
                arguments.add(android.text.TextUtils.join(",", allowed));
            }
        } catch (JSONException e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not write the MCP config", e);
        }
        return arguments;
    }

    // ---------------------------------------------------------------- screens

    /** The list: each server (tap for its options) and "Add a server". */
    static void show(Activity activity, Runnable onChange) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_mcp_title));
        List<Server> servers = list(activity);
        for (Server server : servers) {
            sheet.option(server.name, describe(activity, server), false, () -> showServer(activity, server, onChange))
                .icon(R.drawable.claudedroid_ic_plug, server.enabled ? 0 : R.attr.cdTextSecondary);
        }
        sheet.option(activity.getString(R.string.claudedroid_mcp_add), activity.getString(R.string.claudedroid_mcp_add_text), false,
            () -> edit(activity, null, onChange)).icon(R.drawable.claudedroid_ic_plus);
        sheet.note(activity.getString(R.string.claudedroid_mcp_note));
        sheet.show();
    }

    private static String describe(Context context, Server server) {
        String host = server.url.replaceFirst("^https?://", "");
        if (host.length() > 40) host = host.substring(0, 40) + "…";
        if (!server.enabled) return context.getString(R.string.claudedroid_mcp_off) + " · " + host;
        String status = status(server.name);
        if ("connected".equals(status)) return context.getString(R.string.claudedroid_mcp_connected) + " · " + host;
        if (status != null && !status.isEmpty() && !"pending".equals(status))
            return context.getString(R.string.claudedroid_mcp_failed) + " · " + host;
        return host;
    }

    private static void showServer(Activity activity, Server server, Runnable onChange) {
        new ClaudedroidSheet(activity, server.name)
            .option(activity.getString(server.enabled ? R.string.claudedroid_mcp_disable : R.string.claudedroid_mcp_enable), null, false, () -> {
                List<Server> servers = list(activity);
                for (Server item : servers) if (item.name.equals(server.name)) item.enabled = !server.enabled;
                save(activity, servers);
                onChange.run();
            }).icon(R.drawable.claudedroid_ic_plug)
            .option(activity.getString(R.string.claudedroid_mcp_edit), null, false, () -> edit(activity, server, onChange))
            .icon(R.drawable.claudedroid_ic_edit)
            .option(activity.getString(R.string.claudedroid_mcp_delete), null, false, () ->
                new AlertDialog.Builder(activity)
                    .setTitle(activity.getString(R.string.claudedroid_mcp_delete_confirm, server.name))
                    .setPositiveButton(R.string.claudedroid_mcp_delete, (d, w) -> {
                        List<Server> servers = list(activity);
                        servers.removeIf(item -> item.name.equals(server.name));
                        save(activity, servers);
                        onChange.run();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show())
            .icon(R.drawable.claudedroid_ic_delete)
            .show();
    }

    /** Add (server null) or change a server: name, address, token. */
    private static void edit(Activity activity, @Nullable Server server, Runnable onChange) {
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad / 2, pad, 0);
        EditText name = field(activity, form, R.string.claudedroid_mcp_name, "github", InputType.TYPE_CLASS_TEXT);
        EditText url = field(activity, form, R.string.claudedroid_mcp_url, "https://api.githubcopilot.com/mcp/", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText token = field(activity, form, R.string.claudedroid_mcp_token, activity.getString(R.string.claudedroid_mcp_token_hint),
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (server != null) {
            name.setText(server.name);
            url.setText(server.url);
            token.setText(server.token);
        }
        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle(server == null ? R.string.claudedroid_mcp_add : R.string.claudedroid_mcp_edit)
            .setView(form)
            .setPositiveButton(R.string.claudedroid_mcp_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String newName = name.getText().toString().trim();
            String newUrl = url.getText().toString().trim();
            List<Server> servers = list(activity);
            // Claude Code names its tools mcp__<name>__<tool>: letters, digits, - and _ only.
            if (!newName.matches("[A-Za-z0-9_-]{1,40}") || ClaudedroidPhone.SERVER.equals(newName) || ClaudedroidPower.SERVER.equals(newName)) {
                name.setError(activity.getString(R.string.claudedroid_mcp_bad_name));
                return;
            }
            for (Server item : servers)
                if (item.name.equals(newName) && (server == null || !server.name.equals(newName))) {
                    name.setError(activity.getString(R.string.claudedroid_mcp_name_taken));
                    return;
                }
            if (!newUrl.matches("https?://\\S+")) {
                url.setError(activity.getString(R.string.claudedroid_mcp_bad_url));
                return;
            }
            if (server == null) {
                servers.add(new Server(newName, newUrl, token.getText().toString().trim(), true));
            } else {
                for (Server item : servers)
                    if (item.name.equals(server.name)) {
                        item.name = newName;
                        item.url = newUrl;
                        item.token = token.getText().toString().trim();
                    }
            }
            save(activity, servers);
            dialog.dismiss();
            Toast.makeText(activity, R.string.claudedroid_mcp_saved, Toast.LENGTH_LONG).show();
            onChange.run();
        }));
        dialog.show();
    }

    private static EditText field(Activity activity, LinearLayout form, int label, String hint, int type) {
        TextView title = new TextView(activity);
        title.setText(label);
        title.setTextSize(13);
        title.setPadding(0, form.getChildCount() == 0 ? 0 : (int) (12 * activity.getResources().getDisplayMetrics().density), 0, 0);
        form.addView(title);
        EditText input = new EditText(activity);
        input.setHint(hint);
        input.setHintTextColor(ClaudedroidTheme.color(activity, R.attr.cdTextSecondary));
        input.setSingleLine(true);
        input.setInputType(type);
        form.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return input;
    }
}

package com.termux.app;

import android.content.Context;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/** Claudedroid: a chat as a Markdown document, to share it or keep it. */
final class ClaudedroidChatExport {

    private ClaudedroidChatExport() {}

    /** "# Title", then each message under "**You:**" / "**Claude:**"; tools as one line each. */
    static String markdown(Context context, JSONObject chat) {
        StringBuilder out = new StringBuilder();
        String title = chat.optString("title");
        out.append("# ").append(title.isEmpty() ? "Claudedroid" : title).append("\n\n");
        out.append("_").append(ClaudedroidLocale.getString(context, R.string.claudedroid_export_from,
            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                .format(new java.util.Date(chat.optLong("date", System.currentTimeMillis()))))).append("_\n\n");
        String you = ClaudedroidLocale.getString(context, R.string.claudedroid_export_you);
        JSONArray items = chat.optJSONArray("items");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String text = item.optString("text").trim();
            switch (item.optString("type")) {
                case "USER": {
                    out.append("**").append(you).append(":** ").append(text);
                    JSONArray files = item.optJSONArray("files");
                    for (int j = 0; files != null && j < files.length(); j++)
                        out.append("\n📎 ").append(new File(files.optString(j)).getName());
                    JSONArray images = item.optJSONArray("images");
                    if (images != null && images.length() > 0)
                        out.append("\n🖼 ").append(images.length()).append(' ')
                            .append(ClaudedroidLocale.getString(context, R.string.claudedroid_export_pictures));
                    out.append("\n\n");
                    break;
                }
                case "ASSISTANT":
                    if (!text.isEmpty()) out.append("**Claude:**\n\n").append(text).append("\n\n");
                    break;
                case "TOOL":
                    out.append("> 🔧 ").append(item.optString("tool")).append(text.isEmpty() ? "" : " · `" + text.replace("`", "'") + "`").append("\n\n");
                    break;
                case "ERROR":
                    if (!text.isEmpty()) out.append("> ⚠️ ").append(text.replace("\n", " ")).append("\n\n");
                    break;
            }
        }
        return out.toString().trim() + "\n";
    }
}

package com.termux.app;

import android.content.Context;
import android.content.res.AssetManager;
import android.text.TextUtils;

import com.termux.R;
import com.termux.shared.logger.Logger;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Claudedroid: projects that start with their first files (Projects > New project): a web page, a
 * Python script, a Telegram bot or an API. The files are in assets/templates, one folder each;
 * the README is written in the app's language.
 */
final class ClaudedroidTemplates {

    static final class Template {
        /** Its folder in assets/templates. */
        final String id;
        final int name, text, readme, icon;

        Template(String id, int name, int text, int readme, int icon) {
            this.id = id;
            this.name = name;
            this.text = text;
            this.readme = readme;
            this.icon = icon;
        }
    }

    static final Template[] ALL = {
        new Template("web", R.string.claudedroid_template_web, R.string.claudedroid_template_web_text,
            R.string.claudedroid_template_web_readme, R.drawable.claudedroid_ic_globe),
        new Template("python", R.string.claudedroid_template_python, R.string.claudedroid_template_python_text,
            R.string.claudedroid_template_python_readme, R.drawable.claudedroid_ic_code),
        new Template("bot", R.string.claudedroid_template_bot, R.string.claudedroid_template_bot_text,
            R.string.claudedroid_template_bot_readme, R.drawable.claudedroid_ic_remote),
        new Template("api", R.string.claudedroid_template_api, R.string.claudedroid_template_api_text,
            R.string.claudedroid_template_api_readme, R.drawable.claudedroid_ic_plug),
    };

    private static final String LOG_TAG = "ClaudedroidTemplates";

    private ClaudedroidTemplates() {}

    /** Writes the template's files in the folder of a new project. False when one could not be written. */
    static boolean write(Context context, Template template, ClaudedroidProjects.Project project) {
        File directory = project.getDirectory();
        try {
            AssetManager assets = context.getAssets();
            String folder = "templates/" + template.id;
            for (String asset : assets.list(folder)) {
                // Android's tools leave out of the app the files that start with a dot.
                String name = asset.startsWith("dot.") ? asset.substring("dot".length()) : asset;
                write(new File(directory, name), fill(read(assets.open(folder + "/" + asset)), name, project.name));
            }
            write(new File(directory, "README.md"), context.getString(template.readme, project.name) + "\n");
            return true;
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not write the template", e);
            return false;
        }
    }

    /** Puts the project's name in a file, as that kind of file can have it. */
    static String fill(String text, String file, String name) {
        String value = file.endsWith(".html") ? TextUtils.htmlEncode(name) : file.endsWith(".py") ? name.replaceAll("[\"\\\\]", "") : name;
        return text.replace("{{name}}", value);
    }

    private static String read(InputStream in) throws java.io.IOException {
        try (InputStream input = in) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) > 0; ) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    private static void write(File file, String text) throws java.io.IOException {
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(file)) {
            output.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}

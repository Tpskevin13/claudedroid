package com.termux.app;

import android.app.Activity;
import android.content.Context;

import androidx.annotation.Nullable;
import androidx.core.util.Consumer;

import com.termux.R;

import java.util.List;

/**
 * Claudedroid: the panels to choose a model and an effort, for a chat (its two buttons) and for the
 * new ones (Settings > Claude).
 */
final class ClaudedroidModelSheets {

    private ClaudedroidModelSheets() {}

    /** The models Claude Code offers (as /model in the terminal); older ones under "More models". */
    static ClaudedroidSheet models(Activity activity, String chosen, Consumer<String> choose) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_model_title));
        boolean more = false;
        for (ClaudedroidModels.Model model : ClaudedroidModels.list()) {
            if (model.more && !more) {
                more = true;
                sheet.note(activity.getString(R.string.claudedroid_model_more));
            }
            String name = "default".equals(model.value) && model.description.isEmpty()
                ? activity.getString(R.string.claudedroid_model_default) : model.name;
            sheet.option(name, model.description, model.value.equals(chosen), () -> choose.accept(model.value));
        }
        if (!ClaudedroidModels.isKnown()) sheet.note(activity.getString(R.string.claudedroid_model_loading));
        return sheet;
    }

    /** How much Claude thinks before answering (as /effort in the terminal). */
    static ClaudedroidSheet efforts(Activity activity, List<String> levels, String chosen, Consumer<String> choose) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_effort_title));
        sheet.option(activity.getString(R.string.claudedroid_effort_auto), activity.getString(R.string.claudedroid_effort_auto_text),
            chosen.isEmpty(), () -> choose.accept(""));
        for (String level : levels)
            sheet.option(effortName(activity, level), effortText(activity, level), level.equals(chosen), () -> choose.accept(level));
        return sheet;
    }

    static String effortName(Context context, String level) {
        switch (level) {
            case "": return context.getString(R.string.claudedroid_effort_auto);
            case "low": return context.getString(R.string.claudedroid_effort_low);
            case "medium": return context.getString(R.string.claudedroid_effort_medium);
            case "high": return context.getString(R.string.claudedroid_effort_high);
            case "xhigh": return context.getString(R.string.claudedroid_effort_xhigh);
            case "max": return context.getString(R.string.claudedroid_effort_max);
            default: return level; // one this version does not know
        }
    }

    @Nullable
    private static String effortText(Context context, String level) {
        switch (level) {
            case "low": return context.getString(R.string.claudedroid_effort_low_text);
            case "high": return context.getString(R.string.claudedroid_effort_high_text);
            case "max": return context.getString(R.string.claudedroid_effort_max_text);
            default: return null;
        }
    }
}

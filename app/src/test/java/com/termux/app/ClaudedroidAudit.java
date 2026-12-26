package com.termux.app;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import com.termux.R;

import java.util.Set;

/**
 * v3.9: what a screen lacks for who uses TalkBack, or sees little: a button without a name, too
 * small to be found with a finger, or a text that can hardly be told from what is behind it.
 */
final class ClaudedroidAudit {

    /** Android asks for 48; the rows of small buttons of this app have 40. */
    private static final int MIN_DP = 40;

    private ClaudedroidAudit() {}

    /** Once measured and laid out. */
    static void look(View view, String where, Set<String> found) {
        look(view, where, ClaudedroidTheme.color(view.getContext(), R.attr.cdBackground) | 0xFF000000, found);
    }

    /** @param behind null when it is a picture: nothing can be said of its contrast. */
    private static void look(View view, String where, Integer behind, Set<String> found) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0) return;
        Integer own = view.getBackgroundTintList() != null ? (Integer) view.getBackgroundTintList().getDefaultColor() : color(view.getBackground());
        if (own != null && (behind != null || Color.alpha(own) == 255)) behind = behind == null ? own : (Integer) androidx.core.graphics.ColorUtils.compositeColors(own, behind);
        else if (isPicture(view.getBackground()) && view.getId() != android.R.id.content) behind = null;
        if (view.isClickable() && view.isEnabled() && !(view instanceof EditText)) {
            String name = name(view);
            boolean cover = view.getWidth() >= 300 && view.getHeight() >= 300; // what catches the taps around a panel
            if (name.isEmpty() && !cover) found.add(where + ": no name: " + describe(view));
            float density = view.getResources().getDisplayMetrics().density;
            int width = Math.round(view.getWidth() / density), height = Math.round(view.getHeight() / density);
            if (view instanceof TextView) width = MIN_DP; // here a letter is a pixel wide
            if (view.getWidth() > 0 && (width < MIN_DP || height < MIN_DP))
                found.add(where + ": " + width + "x" + height + ": " + describe(view) + " " + name);
        }
        if (behind != null && view instanceof TextView && !TextUtils.isEmpty(((TextView) view).getText()) && view.isEnabled()) {
            TextView text = (TextView) view;
            double contrast = androidx.core.graphics.ColorUtils.calculateContrast(
                androidx.core.graphics.ColorUtils.compositeColors(text.getCurrentTextColor(), behind), behind);
            if (contrast < 4.5) found.add(String.format(java.util.Locale.US, "%s: contrast %.1f (#%06X on #%06X): %s", where, contrast,
                text.getCurrentTextColor() & 0xFFFFFF, behind & 0xFFFFFF, short_(text.getText())));
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) look(((ViewGroup) view).getChildAt(i), where, behind, found);
    }

    /** What TalkBack says of it: its description, its text, or the texts in it. */
    private static String name(View view) {
        if (!TextUtils.isEmpty(view.getContentDescription())) return view.getContentDescription().toString();
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            return short_(TextUtils.isEmpty(text.getText()) ? text.getHint() == null ? "" : text.getHint() : text.getText());
        }
        StringBuilder name = new StringBuilder();
        if (view instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
                View child = ((ViewGroup) view).getChildAt(i);
                if (child.getVisibility() == View.VISIBLE && !child.isClickable()) name.append(name(child));
            }
        return name.toString();
    }

    private static String describe(View view) {
        String id = "";
        try {
            if (view.getId() > 0) id = "#" + view.getResources().getResourceEntryName(view.getId());
        } catch (android.content.res.Resources.NotFoundException ignored) {}
        return view.getClass().getSimpleName() + id;
    }

    private static String short_(CharSequence text) {
        String line = text.toString().replace('\n', ' ');
        return line.length() > 40 ? line.substring(0, 40) : line;
    }

    /** A theme's sky, in its preview. */
    private static boolean isPicture(Drawable drawable) {
        if (drawable instanceof LayerDrawable)
            for (int i = 0; i < ((LayerDrawable) drawable).getNumberOfLayers(); i++) if (isPicture(((LayerDrawable) drawable).getDrawable(i))) return true;
        return drawable instanceof ClaudedroidTheme.Backdrop;
    }

    /** The color a background fills with, or null. */
    private static Integer color(Drawable drawable) {
        if (drawable instanceof ColorDrawable) return ((ColorDrawable) drawable).getColor();
        if (drawable instanceof GradientDrawable) {
            ColorStateList color = ((GradientDrawable) drawable).getColor();
            return color == null ? null : color.getColorForState(drawable.getState(), color.getDefaultColor());
        }
        if (drawable instanceof InsetDrawable) return color(((InsetDrawable) drawable).getDrawable());
        if (drawable instanceof StateListDrawable) return color(drawable.getCurrent());
        if (drawable instanceof LayerDrawable) { // a ripple too
            LayerDrawable layers = (LayerDrawable) drawable;
            Integer color = null;
            for (int i = 0; i < layers.getNumberOfLayers(); i++) {
                if (layers.getId(i) == android.R.id.mask) continue;
                Integer layer = color(layers.getDrawable(i));
                if (layer != null && Color.alpha(layer) > 0) color = layer;
            }
            return color;
        }
        return null;
    }
}

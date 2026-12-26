package com.termux.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import org.json.JSONObject;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Claudedroid: "code injection", the user's own style on top of the chosen theme. It is a JSON
 * file, ~/.claudedroid/style.json, that the user (or Claude, asked from Settings) writes:
 *
 * <pre>
 * {
 *   "background": "#101820", "backgroundEnd": "#203040",
 *   "surface": "#1C2A36", "track": "#2A3A48",
 *   "text": "#F0F0F0", "textSecondary": "#9AA8B4",
 *   "accent": "#4FC3F7", "error": "#FF6B6B",
 *   "userBubble": "#2A3A48", "claudeBubble": "#1C2A36",
 *   "backgroundImage": "/path/to/picture.jpg", "backgroundDim": 40
 * }
 * </pre>
 *
 * Every key is optional. The file only holds values (colors, a picture, a number): the app reads
 * them, it never runs code from it. The theme's colors are swapped for these ones: through
 * ClaudedroidTheme.color() for what the code paints, and by walking the screen's views for
 * what the layouts paint (text colors, plain and rounded backgrounds).
 */
final class ClaudedroidStyle {

    static final String FILE = ".claudedroid/style.json";
    static final String[] COLOR_KEYS = {"background", "backgroundEnd", "surface", "track", "text",
        "textSecondary", "accent", "error", "userBubble", "claudeBubble"};

    private static final String PREFS = "claudedroid_options";
    private static final String KEY_ENABLED = "custom_style";

    /** The parsed file, and the file stamp (time and size) it was read at. */
    @Nullable private static Map<String, Object> sValues;
    private static String sStamp = "";
    @Nullable private static String sError;

    /** Drawables this class already recolored (each is mutated, so it belongs to one view). */
    private static final Set<Drawable> sDone = Collections.newSetFromMap(new WeakHashMap<>());

    private ClaudedroidStyle() {}

    static File file() {
        return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, FILE);
    }

    static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true);
    }

    static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    /** What makes the file different when it changes, "" when there is none. */
    static String stamp() {
        File file = file();
        return file.isFile() ? file.lastModified() + ":" + file.length() : "";
    }

    /** The values of the file, or null when it is off, missing, empty or broken. */
    @Nullable
    static synchronized Map<String, Object> values(Context context) {
        if (!isEnabled(context)) return null;
        String stamp = stamp();
        if (!stamp.equals(sStamp)) {
            sStamp = stamp;
            sValues = null;
            sError = null;
            if (!stamp.isEmpty()) load();
        }
        return sValues;
    }

    /** Why the file could not be used, or null. */
    @Nullable
    static synchronized String error(Context context) {
        values(context);
        return sError;
    }

    private static void load() {
        String text = ClaudedroidTheme.readFile(file()).trim();
        if (text.isEmpty()) return;
        try {
            JSONObject json = new JSONObject(text);
            Map<String, Object> values = new HashMap<>();
            for (String key : COLOR_KEYS) {
                if (!json.has(key)) continue;
                try {
                    values.put(key, Color.parseColor(json.getString(key).trim()));
                } catch (IllegalArgumentException e) {
                    sError = key + ": \"" + json.optString(key) + "\"";
                    return;
                }
            }
            String image = json.optString("backgroundImage", "").trim();
            if (!image.isEmpty()) {
                if (image.startsWith("~/")) image = TermuxConstants.TERMUX_HOME_DIR_PATH + image.substring(1);
                values.put("backgroundImage", image);
            }
            if (json.has("backgroundDim")) values.put("backgroundDim", Math.max(0, Math.min(90, json.optInt("backgroundDim"))));
            java.util.List<String> known = new java.util.ArrayList<>(java.util.Arrays.asList(COLOR_KEYS));
            known.add("backgroundImage");
            known.add("backgroundDim");
            for (Iterator<String> keys = json.keys(); keys.hasNext(); ) {
                String key = keys.next();
                // Keys starting with "_" are notes; any other unknown key is a typo worth showing.
                if (!known.contains(key) && !key.startsWith("_")) {
                    sError = key + "?";
                    return;
                }
            }
            sValues = values;
        } catch (Exception e) {
            sError = e.getMessage();
        }
    }

    @Nullable
    static Integer color(Context context, String key) {
        Map<String, Object> values = values(context);
        Object value = values == null ? null : values.get(key);
        return value instanceof Integer ? (Integer) value : null;
    }

    /** The user's color for a theme attribute, or null to keep the theme's. */
    @Nullable
    static Integer forAttr(Context context, int attr) {
        if (attr == R.attr.cdBackground) return color(context, "background");
        if (attr == R.attr.cdBackgroundEnd) return color(context, "backgroundEnd");
        if (attr == R.attr.cdSurface) return color(context, "surface");
        if (attr == R.attr.cdTrack) return color(context, "track");
        if (attr == R.attr.cdText) return color(context, "text");
        if (attr == R.attr.cdTextSecondary) return color(context, "textSecondary");
        if (attr == R.attr.cdError) return color(context, "error");
        return null;
    }

    /** A color with the user's accent instead of the app's orange. */
    static int accent(Context context, int color) {
        if (color != ContextCompat.getColor(context, R.color.claudedroid_orange)) return color;
        Integer accent = color(context, "accent");
        return accent == null ? color : accent;
    }

    // ---------------------------------------------------------------- background

    /** The screen's background when the style changes it, or null for the theme's own. */
    @Nullable
    static Drawable backdrop(Context context, String theme) {
        Map<String, Object> values = values(context);
        if (values == null) return null;
        Object image = values.get("backgroundImage");
        if (image instanceof String) {
            Bitmap bitmap = decode(context, (String) image);
            if (bitmap != null) {
                Object dim = values.get("backgroundDim");
                return new Picture(bitmap, dim instanceof Integer ? (Integer) dim : 30);
            }
        }
        if (!values.containsKey("background") && !values.containsKey("backgroundEnd")) return null;
        int top = ClaudedroidTheme.color(context, theme, R.attr.cdBackground);
        Integer custom = color(context, "background");
        if (custom != null) top = custom;
        Integer end = color(context, "backgroundEnd");
        if (end == null) {
            if (ClaudedroidTheme.isGradient(context, theme) && custom == null) return null;
            return new ColorDrawable(top);
        }
        return new ClaudedroidTheme.Backdrop(top, end, Color.TRANSPARENT, Color.TRANSPARENT, false);
    }

    /** True when the style's background covers the bars too (a picture or a gradient). */
    static boolean coversBars(Context context) {
        Map<String, Object> values = values(context);
        return values != null && (values.containsKey("backgroundImage") || values.containsKey("backgroundEnd"));
    }

    /** The last background read, while there is memory for it: every screen shows the same one. */
    private static java.lang.ref.SoftReference<Bitmap> sPicture = new java.lang.ref.SoftReference<>(null);
    private static String sPictureStamp = "";

    @Nullable
    private static synchronized Bitmap decode(Context context, String path) {
        File file = new File(path);
        if (!file.isFile()) return null;
        android.util.DisplayMetrics screen = context.getResources().getDisplayMetrics();
        int shortSide = Math.min(screen.widthPixels, screen.heightPixels), longSide = Math.max(screen.widthPixels, screen.heightPixels);
        String stamp = path + ":" + file.lastModified() + ":" + file.length() + ":" + longSide;
        Bitmap known = sPicture.get();
        if (known != null && stamp.equals(sPictureStamp)) return known;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int rotation = ClaudedroidImages.rotationOf(context, android.net.Uri.fromFile(file)); // a camera photo
            int width = rotation % 180 == 0 ? bounds.outWidth : bounds.outHeight;
            int height = rotation % 180 == 0 ? bounds.outHeight : bounds.outWidth;
            // Not much bigger than what fills the screen: a camera photo would use too much memory.
            int sample = 1;
            while (width / (sample * 2) >= shortSide * 0.6f && height / (sample * 2) >= longSide * 0.6f) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            Bitmap bitmap = BitmapFactory.decodeFile(path, options);
            if (bitmap != null && rotation != 0) {
                android.graphics.Matrix matrix = new android.graphics.Matrix();
                matrix.postRotate(rotation);
                bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            }
            sPicture = new java.lang.ref.SoftReference<>(bitmap);
            sPictureStamp = stamp;
            return bitmap;
        } catch (Throwable e) {
            return null;
        }
    }

    /** A picture that fills the screen (cropped, not stretched), darkened so text stays readable. */
    static final class Picture extends Drawable {
        private final Bitmap mBitmap;
        private final int mDim;
        private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Rect mSource = new Rect();

        Picture(Bitmap bitmap, int dim) {
            mBitmap = bitmap;
            mDim = dim;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) return;
            float scale = Math.max(bounds.width() / (float) mBitmap.getWidth(), bounds.height() / (float) mBitmap.getHeight());
            int w = Math.round(bounds.width() / scale), h = Math.round(bounds.height() / scale);
            int x = (mBitmap.getWidth() - w) / 2, y = (mBitmap.getHeight() - h) / 2;
            mSource.set(x, y, x + w, y + h);
            canvas.drawColor(Color.BLACK);
            canvas.drawBitmap(mBitmap, mSource, bounds, mPaint);
            if (mDim > 0) canvas.drawColor(Color.argb(mDim * 255 / 100, 0, 0, 0));
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter filter) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    // ---------------------------------------------------------------- recoloring the views

    /**
     * Keeps the screen in the user's colors: recolors it now and after each layout (new chat
     * messages, rows...), at most a few times a second. Does nothing without a style.
     */
    static void attach(Activity activity) {
        if (values(activity) == null) return;
        View root = activity.getWindow().getDecorView();
        if (root.getTag(R.id.claudedroid_style_attached) != null) {
            recolor(activity, root); // the screen was built again: only recolor it
            return;
        }
        root.setTag(R.id.claudedroid_style_attached, Boolean.TRUE);
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable pass = new Runnable() {
            @Override
            public void run() {
                root.setTag(R.id.claudedroid_style_pending, null);
                recolor(activity, root);
            }
        };
        ViewTreeObserver.OnGlobalLayoutListener listener = () -> {
            if (root.getTag(R.id.claudedroid_style_pending) != null) return;
            root.setTag(R.id.claudedroid_style_pending, Boolean.TRUE);
            handler.postDelayed(pass, 150);
        };
        root.getViewTreeObserver().addOnGlobalLayoutListener(listener);
        recolor(activity, root);
    }

    /** The theme's colors (as painted) and the user's ones that replace them. */
    private static Map<Integer, Integer> swaps(Context context) {
        Map<Integer, Integer> swaps = new HashMap<>();
        int[] attrs = {R.attr.cdBackground, R.attr.cdSurface, R.attr.cdTrack, R.attr.cdText, R.attr.cdTextSecondary, R.attr.cdError};
        for (int attr : attrs) {
            Integer custom = forAttr(context, attr);
            if (custom != null) swaps.put(ClaudedroidTheme.themeColor(context, attr), custom);
        }
        Integer accent = color(context, "accent");
        if (accent != null) {
            swaps.put(ContextCompat.getColor(context, R.color.claudedroid_orange), accent);
            swaps.put(ClaudedroidTheme.themeColor(context, R.attr.cdAccent), accent);
        }
        return swaps;
    }

    static void recolor(Context context, View root) {
        Map<Integer, Integer> swaps = swaps(context);
        if (!swaps.isEmpty()) recolor(root, swaps, color(context, "accent"), ContextCompat.getColor(context, R.color.claudedroid_orange));
    }

    /**
     * The user's color for a color painted by the theme, or null. A theme color with another
     * transparency (the soft orange circles: 15% of the orange) gets the user's color with that
     * same transparency.
     */
    @Nullable
    private static Integer swap(Map<Integer, Integer> swaps, int color) {
        Integer exact = swaps.get(color);
        if (exact != null) return exact;
        for (Map.Entry<Integer, Integer> entry : swaps.entrySet())
            if ((entry.getKey() & 0xFFFFFF) == (color & 0xFFFFFF))
                return (color & 0xFF000000) | (entry.getValue() & 0xFFFFFF);
        return null;
    }

    private static void recolor(View view, Map<Integer, Integer> swaps, @Nullable Integer accent, int orange) {
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            Integer swap = swap(swaps, text.getCurrentTextColor());
            if (swap != null && !swap.equals(view.getTag(R.id.claudedroid_style_text))) {
                view.setTag(R.id.claudedroid_style_text, swap);
                text.setTextColor(swap);
            }
            Integer hint = swap(swaps, text.getCurrentHintTextColor());
            if (hint != null) text.setHintTextColor(hint);
            Integer link = swap(swaps, text.getLinkTextColors() == null ? 0 : text.getLinkTextColors().getDefaultColor());
            if (link != null) text.setLinkTextColor(link);
        }
        if (view instanceof ImageView) {
            ImageView image = (ImageView) view;
            ColorStateList tint = image.getImageTintList();
            Integer swap = tint == null ? null : swap(swaps, tint.getDefaultColor());
            if (swap != null) image.setImageTintList(ColorStateList.valueOf(swap));
            else if (tint == null && accent != null && image.getDrawable() != null
                && !Boolean.TRUE.equals(view.getTag(R.id.claudedroid_style_text)) && isOrange(image.getDrawable(), orange)) {
                // The app's icons are drawn in orange (in their files): painted in the accent instead.
                view.setTag(R.id.claudedroid_style_text, Boolean.TRUE);
                image.setColorFilter(accent, android.graphics.PorterDuff.Mode.SRC_IN);
            }
        }
        recolor(view.getBackground(), swaps);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) recolor(group.getChildAt(i), swaps, accent, orange);
        }
    }

    /** Whether each drawable (by its shared state) is a single-color orange icon. */
    private static final Map<Object, Boolean> sOrange = new WeakHashMap<>();

    /** True for an icon drawn only in the app's orange: draws it small and looks at its pixels. */
    private static boolean isOrange(Drawable drawable, int orange) {
        Object key = drawable.getConstantState() != null ? drawable.getConstantState() : drawable;
        Boolean known = sOrange.get(key);
        if (known != null) return known;
        boolean result = false;
        int w = drawable.getIntrinsicWidth(), h = drawable.getIntrinsicHeight();
        if (w > 0 && h > 0 && w <= 512 && h <= 512) {
            Bitmap bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            Rect bounds = new Rect(drawable.getBounds());
            drawable.setBounds(0, 0, 24, 24);
            drawable.draw(canvas);
            drawable.setBounds(bounds);
            int solid = 0, other = 0;
            for (int y = 0; y < 24; y++)
                for (int x = 0; x < 24; x++) {
                    int pixel = bitmap.getPixel(x, y);
                    if (Color.alpha(pixel) < 200) continue; // edges and empty space
                    if (close(pixel, orange)) solid++;
                    else other++;
                }
            bitmap.recycle();
            result = solid > 0 && other == 0;
        }
        sOrange.put(key, result);
        return result;
    }

    private static boolean close(int a, int b) {
        return Math.abs(Color.red(a) - Color.red(b)) < 24 && Math.abs(Color.green(a) - Color.green(b)) < 24
            && Math.abs(Color.blue(a) - Color.blue(b)) < 24;
    }

    private static void recolor(@Nullable Drawable drawable, Map<Integer, Integer> swaps) {
        if (drawable == null || sDone.contains(drawable)) return;
        if (drawable instanceof ColorDrawable) {
            Integer swap = swap(swaps, ((ColorDrawable) drawable).getColor());
            if (swap != null) {
                drawable.mutate();
                ((ColorDrawable) drawable).setColor(swap);
                sDone.add(drawable);
            }
        } else if (drawable instanceof GradientDrawable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            ColorStateList color = ((GradientDrawable) drawable).getColor();
            Integer swap = color == null ? null : swap(swaps, color.getDefaultColor());
            if (swap != null) {
                drawable.mutate();
                ((GradientDrawable) drawable).setColor(swap);
                sDone.add(drawable);
            }
        } else if (drawable instanceof LayerDrawable) {
            LayerDrawable layers = (LayerDrawable) drawable;
            for (int i = 0; i < layers.getNumberOfLayers(); i++) recolor(layers.getDrawable(i), swaps);
        } else if (drawable instanceof InsetDrawable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            recolor(((InsetDrawable) drawable).getDrawable(), swaps);
        } else if (drawable.getCurrent() != drawable) {
            recolor(drawable.getCurrent(), swaps);
        }
    }

    /** A chat bubble in the user's bubble color, when the style sets one. */
    static void bubble(View view, boolean user) {
        Integer color = color(view.getContext(), user ? "userBubble" : "claudeBubble");
        Drawable background = view.getBackground();
        if (color == null || !(background instanceof GradientDrawable)) return;
        background.mutate();
        ((GradientDrawable) background).setColor(color);
        sDone.add(background);
    }

    // ---------------------------------------------------------------- asking Claude

    /** The message that asks Claude in the chat to write the style file; the user adds their wish. */
    static String prompt(Context context) {
        return context.getString(R.string.claudedroid_style_prompt, "~/" + FILE);
    }

    /** An example file, written when the user asks to edit it and there is none yet. */
    static String example() {
        return "{\n"
            + "  \"_help\": \"Claudedroid style. Colors as #RRGGBB or #AARRGGBB; remove a line to keep the theme's color.\",\n"
            + "  \"accent\": \"#D97757\",\n"
            + "  \"userBubble\": \"#3A3632\"\n"
            + "}\n";
    }
}

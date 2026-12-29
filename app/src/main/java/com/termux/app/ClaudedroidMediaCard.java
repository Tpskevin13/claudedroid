package com.termux.app;

import android.app.Activity;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.termux.R;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Claudedroid: a video, a sound or a picture inside a chat: how it looks, how long it lasts, and a
 * tap to the player ({@link ClaudedroidMediaActivity}).
 */
final class ClaudedroidMediaCard {

    /** The ones shown under a message; the others are still links in its text. */
    private static final int MAX = 4;

    private ClaudedroidMediaCard() {}

    /** The videos, sounds and pictures a message of Claude names, once its files are links. */
    static List<File> in(CharSequence text, File project) {
        List<File> files = new ArrayList<>();
        if (!(text instanceof Spanned)) return files;
        Spanned spanned = (Spanned) text;
        for (ClickableSpan span : spanned.getSpans(0, text.length(), ClickableSpan.class)) {
            File file = span instanceof ClaudedroidFileLinks.FileSpan ? ((ClaudedroidFileLinks.FileSpan) span).file
                : span instanceof URLSpan ? ClaudedroidFileLinks.resolveLink(((URLSpan) span).getURL(), project) : null;
            if (file != null && !files.contains(file) && ClaudedroidMedia.isMedia(file)) files.add(file);
            if (files.size() == MAX) break;
        }
        return files;
    }

    /** @param side the longest one, in pixels */
    static View create(Activity activity, File file, int side) {
        return ClaudedroidMedia.kindOf(file.getName()) == ClaudedroidMedia.Kind.AUDIO ? sound(activity, file) : picture(activity, file, side);
    }

    private static View sound(Activity activity, File file) {
        TextView chip = ClaudedroidViews.newText(activity, 14, R.attr.cdText);
        chip.setText(file.getName());
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setMinHeight(dp(activity, 48));
        chip.setMaxWidth(dp(activity, 280));
        chip.setCompoundDrawablePadding(dp(activity, 10));
        chip.setCompoundDrawablesRelative(ClaudedroidViews.small(activity, R.drawable.claudedroid_ic_play, 0), null, null, null);
        chip.setBackgroundResource(R.drawable.claudedroid_chip);
        chip.setPadding(dp(activity, 14), 0, dp(activity, 16), 0);
        chip.setOnClickListener(v -> ClaudedroidMediaActivity.open(activity, file));
        ClaudedroidMedia.preview(activity, file, dp(activity, 64), preview -> {
            if (preview.info != null && preview.info.duration > 0) chip.setText(file.getName() + "  ·  " + ClaudedroidMedia.time(preview.info.duration));
        });
        return chip;
    }

    private static View picture(Activity activity, File file, int side) {
        boolean video = ClaudedroidMedia.kindOf(file.getName()) == ClaudedroidMedia.Kind.VIDEO;
        FrameLayout card = new FrameLayout(activity);
        card.setBackgroundColor(ClaudedroidTheme.color(activity, R.attr.cdSurface));
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(activity, 14));
            }
        });
        card.setClipToOutline(true);
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(image, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView time = badge(activity);
        time.setVisibility(View.GONE);
        if (video) card.addView(playBadge(activity, 52), new FrameLayout.LayoutParams(dp(activity, 52), dp(activity, 52), Gravity.CENTER));
        FrameLayout.LayoutParams timeParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        timeParams.setMargins(0, 0, dp(activity, 8), dp(activity, 8));
        card.addView(time, timeParams);
        card.setContentDescription(activity.getString(video ? R.string.claudedroid_media_card_video : R.string.claudedroid_media_card_picture, file.getName()));
        card.setOnClickListener(v -> ClaudedroidMediaActivity.open(activity, file));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(side, side * 9 / 16);
        card.setLayoutParams(params);
        ClaudedroidMedia.preview(activity, file, side, preview -> {
            if (preview.info == null) return; // it is still being written, or this phone cannot: the player says so
            if (preview.picture != null) image.setImageBitmap(preview.picture);
            if (preview.info.duration > 0) {
                time.setText(ClaudedroidMedia.time(preview.info.duration));
                time.setVisibility(View.VISIBLE);
            }
            int width = preview.picture != null ? preview.picture.getWidth() : preview.info.width;
            int height = preview.picture != null ? preview.picture.getHeight() : preview.info.height;
            if (width <= 0 || height <= 0) return;
            if (card.getLayoutParams() != params) return; // its place has its own size
            float shape = Math.max(0.5f, Math.min(2.4f, width / (float) height));
            params.width = shape >= 1 ? side : Math.round(side * shape);
            params.height = shape >= 1 ? Math.round(side / shape) : side;
            card.setLayoutParams(params);
        });
        return card;
    }

    /** The round "play" over a video. */
    static ImageView playBadge(Activity activity, int size) {
        ImageView play = new ImageView(activity);
        play.setImageDrawable(ClaudedroidTheme.icon(activity, R.drawable.claudedroid_ic_play, 0xFFFFFFFF));
        play.setPadding(dp(activity, size / 4), dp(activity, size / 4), dp(activity, size / 4), dp(activity, size / 4));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0x99000000);
        play.setBackground(circle);
        return play;
    }

    /** White letters over a picture: how long it lasts. */
    static TextView badge(Activity activity) {
        TextView time = new TextView(activity);
        time.setTextSize(12);
        time.setTextColor(0xFFFFFFFF);
        time.setPadding(dp(activity, 6), dp(activity, 2), dp(activity, 6), dp(activity, 2));
        GradientDrawable back = new GradientDrawable();
        back.setCornerRadius(dp(activity, 6));
        back.setColor(0x99000000);
        time.setBackground(back);
        return time;
    }

    private static int dp(Activity activity, int value) {
        return ClaudedroidViews.dp(activity, value);
    }
}

package com.termux.app;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.noties.markwon.AbstractMarkwonPlugin;
import io.noties.markwon.Markwon;
import io.noties.markwon.MarkwonConfiguration;
import io.noties.markwon.core.MarkwonTheme;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;
import io.noties.markwon.linkify.LinkifyPlugin;

/**
 * Claudedroid: the messages of the chat screen: yours, Claude's as Markdown, the tools' lines, the
 * permission and question cards, and the menu of each message.
 */
final class ClaudedroidChatMessages extends ClaudedroidChatPart {

    /** How often streamed text is re-rendered as Markdown (less often once the answer is long). */
    private static final long RENDER_DELAY_MS = 120;
    /** How long the last one took. */
    private long mRenderTime;

    private final Markwon mMarkwon;
    private final ScrollView mScroll;
    private final LinearLayout mList;
    /** Messages' text size in sp (Settings > Appearance). */
    private final int mTextSize;
    /** Thinking blocks the user opened. */
    private final Set<ClaudedroidChat.Item> mOpenThinking = new HashSet<>();
    private final Map<ClaudedroidChat.Item, View> mViews = new HashMap<>();
    private final Set<ClaudedroidChat.Item> mPendingRender = new HashSet<>();
    /** The messages are drawn. */
    private boolean mBuilt;
    /** The chat's width: a bubble takes most of it. */
    private int mWidth;

    ClaudedroidChatMessages(ClaudedroidChatActivity activity, ClaudedroidChat chat) {
        super(activity, chat);
        mScroll = activity.findViewById(R.id.claudedroid_chat_scroll);
        mList = activity.findViewById(R.id.claudedroid_chat_list);
        mTextSize = ClaudedroidOptions.getTextSize(activity);
        int orange = ClaudedroidTheme.accent(activity);
        int surface = ClaudedroidTheme.color(activity, R.attr.cdSurface);
        int track = ClaudedroidTheme.color(activity, R.attr.cdTrack);
        mMarkwon = Markwon.builder(activity)
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(LinkifyPlugin.create())
            .usePlugin(ClaudedroidFileLinks.plugin(activity, () -> mChat.getProject().getDirectory()))
            // Code, quotes and links in the theme's colors, like the Claude app.
            .usePlugin(new AbstractMarkwonPlugin() {
                @Override
                public void configureConfiguration(@NonNull MarkwonConfiguration.Builder builder) {
                    // Code blocks in colors, by language, with the same palette as the file editor.
                    int[] colors = ClaudedroidCode.colors(ClaudedroidTheme.LIGHT.equals(ClaudedroidTheme.get(activity)));
                    builder.syntaxHighlight((info, code) -> ClaudedroidCode.highlight(info, code, colors));
                }

                @Override
                public void configureTheme(@NonNull MarkwonTheme.Builder builder) {
                    builder.codeTypeface(Typeface.MONOSPACE)
                        .codeTextColor(orange)
                        .codeBackgroundColor(surface)
                        .codeBlockTypeface(Typeface.MONOSPACE)
                        // What ClaudedroidCode does not color: as text. Without this it takes the orange of inline code.
                        .codeBlockTextColor(ClaudedroidTheme.color(activity, R.attr.cdText))
                        .codeBlockBackgroundColor(surface)
                        .codeBlockMargin(dp(14))
                        .blockQuoteColor(orange)
                        .blockQuoteWidth(dp(3))
                        .blockMargin(dp(18))
                        .bulletWidth(dp(6))
                        .listItemColor(orange)
                        .headingBreakHeight(0)
                        .thematicBreakColor(track)
                        .linkColor(orange);
                }
            })
            .build();
    }

    boolean isBuilt() {
        return mBuilt;
    }

    /** The chat has another width: the bubbles that are there keep their part of it. */
    void fitWidth(int width) {
        if (mWidth != 0 && mWidth != width) fitBubbles(mList, width);
        mWidth = width;
    }

    private void fitBubbles(ViewGroup views, int width) {
        for (int i = 0; i < views.getChildCount(); i++) {
            View view = views.getChildAt(i);
            Object tenths = view.getTag(R.id.claudedroid_chat_list);
            if (tenths != null && view instanceof TextView) ((TextView) view).setMaxWidth(width * (int) tenths / 10);
            else if (tenths != null) { // what a command answered
                view.getLayoutParams().width = width * (int) tenths / 10;
                view.requestLayout();
            }
            else if (view instanceof ViewGroup) fitBubbles((ViewGroup) view, width);
        }
    }

    /** At most these tenths of the chat's width. */
    private void setBubbleWidth(TextView bubble, int tenths) {
        bubble.setMaxWidth(mWidth * tenths / 10);
        bubble.setTag(R.id.claudedroid_chat_list, tenths);
    }

    void added(ClaudedroidChat.Item item) {
        if (item.type == ClaudedroidChat.Type.USER && mChat.getItems().size() - mFirst > 3 * PAGE) {
            rebuild(); // a long session: the oldest messages leave the screen
            return;
        }
        boolean atBottom = isAtBottom();
        // The answer starts where the "typing" bubble was, and grows from its size.
        boolean fromTyping = item.type == ClaudedroidChat.Type.ASSISTANT && mTyping != null && mTyping.getParent() == mList;
        int typingWidth = fromTyping ? mTyping.getWidth() : 0;
        int typingHeight = fromTyping ? mTyping.getHeight() : 0;
        if (fromTyping) mList.removeView(mTyping);
        addView(item);
        if (fromTyping && typingWidth > 0) expand(((ViewGroup) mViews.get(item)).getChildAt(0), typingWidth, typingHeight);
        updateTyping();
        if (atBottom || item.type == ClaudedroidChat.Type.USER || item.type == ClaudedroidChat.Type.PERMISSION)
            scrollToBottom();
    }

    void changed(ClaudedroidChat.Item item) {
        if (item.type == ClaudedroidChat.Type.ASSISTANT) {
            // Streaming text: render at most every RENDER_DELAY_MS, and a quarter of the time.
            if (mPendingRender.add(item)) {
                mList.postDelayed(() -> {
                    mPendingRender.remove(item);
                    boolean atBottom = isAtBottom();
                    View view = mViews.get(item);
                    long start = android.os.SystemClock.uptimeMillis();
                    if (view != null) bindAssistant((ViewGroup) view, item);
                    mRenderTime = android.os.SystemClock.uptimeMillis() - start;
                    if (atBottom) scrollToBottom();
                }, Math.max(RENDER_DELAY_MS, 4 * mRenderTime));
            }
        } else if (item.type == ClaudedroidChat.Type.THINKING) {
            View view = mViews.get(item);
            TextView body = view == null ? null : view.findViewWithTag("body");
            if (body != null && mOpenThinking.contains(item)) body.setText(item.text);
        } else if (item.type == ClaudedroidChat.Type.PERMISSION || item.type == ClaudedroidChat.Type.TOOL) {
            refreshView(item);
            updateTyping(); // answered: Claude goes on
        }
    }

    /** What {@link ClaudedroidChatSearch} found, marked over its message. */
    @Nullable private View mMarked;
    @Nullable private android.graphics.drawable.Drawable mMark;

    void clearMark() {
        if (mMarked != null && mMark != null) mMarked.getOverlay().remove(mMark);
        mMarked = null;
        mMark = null;
    }

    /** Scrolls to a message, and marks it for a moment. */
    void reveal(ClaudedroidChat.Item item) {
        reveal(item, "", 0);
    }

    /** Scrolls to these words in a message, and marks them. @param number which time, of the ones they are in it */
    void reveal(ClaudedroidChat.Item item, String words, int number) {
        int index = mChat.getItems().indexOf(item);
        if (index < 0) return;
        boolean drawn = index >= mFirst;
        if (!drawn) showFrom(Math.max(0, index - 3)); // it is before the messages on screen
        View view = mViews.get(item);
        if (view == null) return;
        // A list that was just drawn is laid out first.
        Runnable go = () -> mark(view, item, words, number);
        if (drawn && view.isLaidOut() && !mList.isLayoutRequested()) go.run();
        else mScroll.postDelayed(go, 150);
    }

    private void mark(View message, ClaudedroidChat.Item item, String words, int number) {
        clearMark();
        boolean whole = words.isEmpty();
        if (mViews.get(item) != message || !whole && !mActivity.mSearch.isOpen()) return;
        View marked = message;
        android.graphics.Path shape = new android.graphics.Path();
        int line = 0;
        // A tool's line can be cut: all of it is marked.
        TextView text = whole || item.type == ClaudedroidChat.Type.TOOL ? null : textWith(message, words);
        int at = text == null || text.getLayout() == null ? -1 : ClaudedroidText.indexOf(ClaudedroidText.spaced(text.getText().toString()), words, number);
        if (at >= 0) {
            marked = text;
            text.getLayout().getSelectionPath(at, at + words.length(), shape);
            shape.offset(text.getTotalPaddingLeft(), text.getTotalPaddingTop());
            line = text.getTotalPaddingTop() + text.getLayout().getLineTop(text.getLayout().getLineForOffset(at));
        } else {
            shape.addRoundRect(0, 0, message.getWidth(), message.getHeight(), dp(16), dp(16), android.graphics.Path.Direction.CW);
        }
        android.graphics.drawable.ShapeDrawable mark = new android.graphics.drawable.ShapeDrawable(
            new android.graphics.drawable.shapes.PathShape(shape, marked.getWidth(), marked.getHeight()));
        mark.getPaint().setColor(ClaudedroidTheme.accent(mActivity));
        mark.setAlpha(90);
        mark.setBounds(0, 0, marked.getWidth(), marked.getHeight());
        marked.getOverlay().add(mark);
        mMarked = marked;
        mMark = mark;
        if (whole) mScroll.postDelayed(() -> {
            if (mMark == mark) clearMark();
        }, 1500);
        int top = line; // inside the scrolled content
        for (View v = marked; v != null && v != mScroll; v = v.getParent() instanceof View ? (View) v.getParent() : null) top += v.getTop();
        mScroll.smoothScrollTo(0, Math.max(0, top - mScroll.getHeight() / 3));
    }

    /** The text with these words, of a message that can have several. */
    @Nullable
    private static TextView textWith(View view, String words) {
        if (view instanceof TextView)
            return ClaudedroidText.spaced(((TextView) view).getText().toString()).contains(words) ? (TextView) view : null;
        for (int i = 0; view instanceof ViewGroup && i < ((ViewGroup) view).getChildCount(); i++) {
            TextView text = textWith(((ViewGroup) view).getChildAt(i), words);
            if (text != null) return text;
        }
        return null;
    }

    /** Long press on a message: copy, share or select part of it. */
    private static boolean canStar(ClaudedroidChat.Item item) {
        return (item.type == ClaudedroidChat.Type.USER || item.type == ClaudedroidChat.Type.ASSISTANT) && !item.text.toString().trim().isEmpty();
    }

    /** A star next to the bubble, in the room it leaves in its line. */
    private void showStar(ViewGroup message, TextView bubble, ClaudedroidChat.Item item) {
        if (item.starred == 0) return;
        boolean mine = item.type == ClaudedroidChat.Type.USER;
        android.graphics.drawable.Drawable star = mActivity.getDrawable(R.drawable.claudedroid_ic_star_on);
        int size = dp(16), apart = dp(5);
        bubble.addOnLayoutChangeListener((v, left, top, right, bottom, a, b, c, d) -> {
            int x = mine ? left - apart - size : right + apart;
            star.setBounds(x, top + dp(4), x + size, top + dp(4) + size);
            message.invalidate();
        });
        message.getOverlay().add(star);
        ClaudedroidViews.say(bubble, (mine ? getString(R.string.claudedroid_talkback_you) : "Claude") + ", " + getString(R.string.claudedroid_star_one),
            getString(R.string.claudedroid_chat_more));
    }

    private void showMessageMenu(ClaudedroidChat.Item item) {
        String text = item.text.toString();
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, null);
        if (item.type == ClaudedroidChat.Type.USER)
            // Your message back in the box, with its pictures and files, to change it and send it again.
            sheet.option(getString(R.string.claudedroid_message_edit), getString(R.string.claudedroid_message_edit_text), false,
                () -> mActivity.editMessage(text, item.images, item.files)).icon(R.drawable.claudedroid_ic_edit);
        if (item.type == ClaudedroidChat.Type.USER && item.uuid != null)
            sheet.option(getString(R.string.claudedroid_rewind_title), getString(R.string.claudedroid_rewind_text), false, () -> confirmRewind(item))
                .icon(R.drawable.claudedroid_ic_undo);
        if (item.type == ClaudedroidChat.Type.USER || item.type == ClaudedroidChat.Type.ASSISTANT)
            sheet.option(getString(R.string.claudedroid_fork_title), getString(item.type == ClaudedroidChat.Type.USER
                ? R.string.claudedroid_fork_before : R.string.claudedroid_fork_after), false, () -> duplicate(item)).icon(R.drawable.claudedroid_ic_branch);
        if (item.type == ClaudedroidChat.Type.USER && !text.trim().isEmpty())
            sheet.option(getString(R.string.claudedroid_snippets_save_message), getString(R.string.claudedroid_snippets_save_message_text), false, () -> {
                ClaudedroidSnippets.add(mActivity, text);
                Toast.makeText(mActivity, R.string.claudedroid_snippets_saved, Toast.LENGTH_SHORT).show();
            }).icon(R.drawable.claudedroid_ic_bookmark);
        if (canStar(item))
            sheet.option(getString(item.starred > 0 ? R.string.claudedroid_star_remove : R.string.claudedroid_star_add),
                item.starred > 0 ? null : getString(R.string.claudedroid_star_add_text), false, () -> {
                    boolean starred = item.starred == 0;
                    mChat.setStarred(item, starred);
                    refreshView(item);
                    mActivity.mMenu.update();
                    if (starred) Toast.makeText(mActivity, R.string.claudedroid_star_added, Toast.LENGTH_LONG).show();
                }).icon(item.starred > 0 ? R.drawable.claudedroid_ic_star_on : R.drawable.claudedroid_ic_star);
        if (item.type == ClaudedroidChat.Type.ASSISTANT) {
            boolean speaking = ClaudedroidSpeech.isSpeaking();
            sheet.option(getString(speaking ? R.string.claudedroid_message_stop_reading : R.string.claudedroid_message_read), null, false, () -> {
                if (speaking) ClaudedroidSpeech.stop();
                else ClaudedroidSpeech.speak(mActivity, text);
            }).icon(R.drawable.claudedroid_ic_speak);
        }
        if (text.trim().isEmpty()) { // only pictures or files: nothing to copy
            sheet.show();
            return;
        }
        sheet
            .option(getString(R.string.claudedroid_message_copy), null, false, () -> {
                ClipboardManager clipboard = (ClipboardManager) mActivity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Claudedroid", text));
                Toast.makeText(mActivity, R.string.claudedroid_message_copied, Toast.LENGTH_SHORT).show();
            })
            .icon(R.drawable.claudedroid_ic_copy)
            .option(getString(R.string.claudedroid_message_share), null, false, () ->
                mActivity.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, text), getString(R.string.claudedroid_message_share))))
            .icon(R.drawable.claudedroid_ic_share)
            .option(getString(R.string.claudedroid_message_select), null, false, () -> {
                TextView view = newText(15, R.attr.cdText);
                view.setText(text);
                view.setTextIsSelectable(true);
                view.setPadding(dp(24), dp(16), dp(24), dp(8));
                ScrollView scroll = new ScrollView(mActivity);
                scroll.addView(view);
                new AlertDialog.Builder(mActivity).setView(scroll).setPositiveButton(R.string.claudedroid_close, null).show();
            })
            .icon(R.drawable.claudedroid_ic_text)
            .show();
    }

    /** "Another chat from here": the copy opens, and a message of the user's goes in its box, to change it. */
    private void duplicate(ClaudedroidChat.Item item) {
        if (!mChat.duplicate(item)) {
            Toast.makeText(mActivity, R.string.claudedroid_chat_busy, Toast.LENGTH_SHORT).show();
            return;
        }
        if (item.type == ClaudedroidChat.Type.USER) mActivity.editMessage(item.text.toString(), item.images, item.files);
        Toast.makeText(mActivity, R.string.claudedroid_fork_done, Toast.LENGTH_LONG).show();
    }

    /** "Undo changes from here": what would change, then the files go back to before this message. */
    private void confirmRewind(ClaudedroidChat.Item item) {
        if (mActivity.needsInstall()) return;
        boolean started = mChat.rewind(item, true, (response, error) -> {
            if (mActivity.isFinishing()) return;
            if (response == null || !response.optBoolean("canRewind")) {
                String reason = response != null ? response.optString("error") : error;
                new AlertDialog.Builder(mActivity).setTitle(R.string.claudedroid_rewind_title)
                    .setMessage(getString(R.string.claudedroid_rewind_cannot) + (reason == null || reason.isEmpty() || "closed".equals(reason) ? "" : "\n\n" + reason))
                    .setPositiveButton(R.string.claudedroid_close, null).show();
                return;
            }
            JSONArray files = response.optJSONArray("filesChanged");
            int count = files == null ? 0 : files.length();
            if (count == 0) {
                Toast.makeText(mActivity, R.string.claudedroid_rewind_nothing, Toast.LENGTH_SHORT).show();
                return;
            }
            StringBuilder list = new StringBuilder(mActivity.getResources().getQuantityString(R.plurals.claudedroid_rewind_files, count, count,
                response.optInt("insertions"), response.optInt("deletions")));
            for (int i = 0; i < Math.min(count, 12); i++)
                list.append("\n• ").append(ClaudedroidToolText.shortenPath(files.optString(i)));
            if (count > 12) list.append("\n…");
            new AlertDialog.Builder(mActivity).setTitle(R.string.claudedroid_rewind_title)
                .setMessage(list)
                .setPositiveButton(R.string.claudedroid_rewind_do, (d, w) -> mChat.rewind(item, false, (done, failed) -> {
                    if (mActivity.isFinishing()) return;
                    Toast.makeText(mActivity, done != null ? R.string.claudedroid_rewind_done : R.string.claudedroid_rewind_failed, Toast.LENGTH_LONG).show();
                }))
                .setNegativeButton(R.string.claudedroid_chat_cancel, null).show();
        });
        if (!started) Toast.makeText(mActivity, mChat.isBusy() ? R.string.claudedroid_chat_busy : R.string.claudedroid_rewind_cannot, Toast.LENGTH_SHORT).show();
    }

    /** A long chat shows its end: the earlier messages come a page at a time. */
    private static final int PAGE = 80;
    /** The first item on screen. */
    private int mFirst;
    /** "Show earlier messages", above it, or null. */
    @Nullable private View mEarlier;

    void rebuild() {
        List<ClaudedroidChat.Item> items = mChat.getItems();
        mBuilt = true;
        clearMark();
        mList.removeAllViews();
        mViews.clear();
        mTyping = null;
        mEarlier = null;
        mFirst = Math.max(0, items.size() - PAGE);
        for (int i = mFirst; i < items.size(); i++) addView(items.get(i));
        updateEarlier();
        mActivity.refresh();
        scrollToBottom();
    }

    private void updateEarlier() {
        if (mEarlier != null) mList.removeView(mEarlier);
        mEarlier = null;
        if (mFirst == 0) return;
        TextView more = newText(14, R.color.claudedroid_orange);
        more.setText(R.string.claudedroid_chat_earlier);
        more.setGravity(Gravity.CENTER);
        more.setPadding(dp(16), dp(14), dp(16), dp(14));
        more.setOnClickListener(v -> showFrom(Math.max(0, mFirst - PAGE)));
        mEarlier = more;
        mList.addView(more, 0, matchWidth());
    }

    /** Draws the messages from this one on, above the ones on screen, which do not move. */
    private void showFrom(int first) {
        if (first >= mFirst) return;
        List<ClaudedroidChat.Item> items = mChat.getItems();
        int position = mList.getHeight() - mScroll.getScrollY();
        int index = mEarlier == null ? 0 : 1;
        for (int i = first; i < mFirst; i++) {
            View view = createView(items.get(i));
            mViews.put(items.get(i), view);
            mList.addView(view, index++);
        }
        mFirst = first;
        updateEarlier();
        mList.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                mList.getViewTreeObserver().removeOnPreDrawListener(this);
                mScroll.scrollTo(0, mList.getHeight() - position);
                return true;
            }
        });
    }

    /** Three dots in a bubble at the left while Claude works and is not writing. */
    @Nullable private View mTyping;

    void updateTyping() {
        if (mChat.isBusy() && !mChat.isWriting() && !mChat.isWaitingForUser()) {
            if (mTyping == null) mTyping = createTyping();
            // What takes so long, when it is not an answer: compacting, no connection...
            TextView activity = mTyping.findViewWithTag("activity");
            activity.setText(mChat.getActivity());
            activity.setVisibility(mChat.getActivity() == null ? View.GONE : View.VISIBLE);
            if (mTyping.getParent() == mList && mList.indexOfChild(mTyping) == mList.getChildCount() - 1) return;
            boolean atBottom = isAtBottom();
            if (mTyping.getParent() != null) mList.removeView(mTyping);
            mList.addView(mTyping);
            if (atBottom) scrollToBottom();
        } else if (mTyping != null && mTyping.getParent() != null) {
            mList.removeView(mTyping);
        }
    }

    private View createTyping() {
        LinearLayout bubble = new LinearLayout(mActivity);
        bubble.setGravity(Gravity.CENTER_VERTICAL);
        bubble.setBackgroundResource(R.drawable.claudedroid_bubble_assistant);
        ClaudedroidStyle.bubble(bubble, false);
        bubble.setPadding(dp(16), dp(13), dp(16), dp(13));
        bubble.addView(new ClaudedroidDots(mActivity, ClaudedroidTheme.color(mActivity, R.attr.cdTextSecondary)), wrap());
        TextView activity = newText(13, R.attr.cdTextSecondary);
        activity.setTag("activity");
        activity.setPadding(dp(12), 0, 0, 0);
        bubble.addView(activity, wrap());
        LinearLayout.LayoutParams params = wrap();
        params.topMargin = dp(8);
        params.bottomMargin = dp(4);
        bubble.setLayoutParams(params);
        return bubble;
    }

    /** The answer's bubble grows from the "typing" bubble's size to its own. */
    private void expand(@Nullable View view, int fromWidth, int fromHeight) {
        if (view == null) return;
        view.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                view.getViewTreeObserver().removeOnPreDrawListener(this);
                int toWidth = view.getWidth();
                int toHeight = view.getHeight();
                boolean follow = isAtBottom(); // keep the end of the chat in sight while it grows
                ViewGroup.LayoutParams params = view.getLayoutParams();
                android.animation.ValueAnimator animator = android.animation.ValueAnimator.ofFloat(0, 1);
                animator.setDuration(280);
                animator.setInterpolator(new android.view.animation.DecelerateInterpolator());
                animator.addUpdateListener(animation -> {
                    float f = (float) animation.getAnimatedValue();
                    params.width = Math.round(fromWidth + (toWidth - fromWidth) * f);
                    params.height = Math.round(fromHeight + (toHeight - fromHeight) * f);
                    view.setLayoutParams(params);
                    if (follow) scrollToBottom();
                });
                animator.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(android.animation.Animator animation) {
                        // Back to its own size: it keeps growing while the answer streams in.
                        params.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                        params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        view.setLayoutParams(params);
                        if (follow) scrollToBottom();
                    }
                });
                params.width = fromWidth;
                params.height = fromHeight;
                view.setLayoutParams(params);
                animator.start();
                return false;
            }
        });
    }

    private void addView(ClaudedroidChat.Item item) {
        View view = createView(item);
        mViews.put(item, view);
        mList.addView(view);
    }

    private View createView(ClaudedroidChat.Item item) {
        switch (item.type) {
            case USER: {
                LinearLayout message = new LinearLayout(mActivity);
                message.setOrientation(LinearLayout.VERTICAL);
                message.setGravity(Gravity.END);
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = dp(16);
                params.bottomMargin = dp(4);
                message.setLayoutParams(params);
                View.OnLongClickListener menu = v -> {
                    showMessageMenu(item);
                    return true;
                };
                for (String path : item.images) {
                    ImageView image = new ImageView(mActivity);
                    image.setAdjustViewBounds(true);
                    image.setMaxWidth(dp(220));
                    image.setMaxHeight(dp(220));
                    image.setImageBitmap(ClaudedroidImages.thumbnail(path, dp(220)));
                    LinearLayout.LayoutParams imageParams = wrap();
                    imageParams.bottomMargin = dp(6);
                    image.setOnClickListener(v -> ClaudedroidFiles.openAny(mActivity, new File(path)));
                    image.setOnLongClickListener(menu);
                    message.addView(image, imageParams);
                }
                for (String path : item.files) {
                    if (ClaudedroidMedia.isMedia(new File(path))) {
                        View card = ClaudedroidMediaCard.create(mActivity, new File(path), dp(220));
                        LinearLayout.LayoutParams cardParams = card.getLayoutParams() == null ? wrap() : (LinearLayout.LayoutParams) card.getLayoutParams();
                        cardParams.bottomMargin = dp(6);
                        card.setOnLongClickListener(menu);
                        message.addView(card, cardParams);
                        continue;
                    }
                    TextView file = newText(14, R.attr.cdText);
                    file.setText(new File(path).getName());
                    file.setCompoundDrawablePadding(dp(8));
                    file.setCompoundDrawablesRelative(small(R.drawable.claudedroid_ic_file, 0), null, null, null);
                    file.setSingleLine(true);
                    file.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                    setBubbleWidth(file, 8);
                    file.setBackgroundResource(R.drawable.claudedroid_chip);
                    file.setPadding(dp(12), dp(8), dp(12), dp(8));
                    file.setOnClickListener(v -> ClaudedroidFiles.openAny(mActivity, new File(path)));
                    file.setOnLongClickListener(menu);
                    LinearLayout.LayoutParams fileParams = wrap();
                    fileParams.bottomMargin = dp(6);
                    message.addView(file, fileParams);
                }
                if (item.text.length() > 0) {
                    TextView text = newText(mTextSize, R.attr.cdText);
                    text.setText(item.text);
                    text.setBackgroundResource(R.drawable.claudedroid_bubble_user);
                    ClaudedroidStyle.bubble(text, true);
                    text.setPadding(dp(14), dp(10), dp(14), dp(10));
                    setBubbleWidth(text, 8);
                    text.setOnLongClickListener(menu);
                    ClaudedroidViews.say(text, getString(R.string.claudedroid_talkback_you), getString(R.string.claudedroid_chat_more));
                    message.addView(text, wrap());
                    showStar(message, text, item);
                }
                return message;
            }
            case ASSISTANT: {
                // In a bubble at the left, the size of its text (the "typing" bubble grows into it).
                TextView text = newText(mTextSize, R.attr.cdText);
                text.setBackgroundResource(R.drawable.claudedroid_bubble_assistant);
                ClaudedroidStyle.bubble(text, false);
                text.setPadding(dp(14), dp(10), dp(14), dp(10));
                setBubbleWidth(text, item.starred > 0 ? 8 : 9); // the star goes next to it
                ClaudedroidViews.say(text, "Claude", getString(R.string.claudedroid_chat_more));
                text.setLineSpacing(0, 1.15f);
                text.setMovementMethod(ClaudedroidFileLinks.TapMovement.get());
                text.setOnLongClickListener(v -> {
                    showMessageMenu(item);
                    return true;
                });
                text.setLinkTextColor(ClaudedroidTheme.accent(mActivity));
                // Under it, the videos, sounds and pictures it names.
                LinearLayout message = new LinearLayout(mActivity);
                message.setOrientation(LinearLayout.VERTICAL);
                message.addView(text, wrap());
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = dp(8);
                params.bottomMargin = dp(4);
                message.setLayoutParams(params);
                bindAssistant(message, item);
                showStar(message, text, item);
                return message;
            }
            case TOOL:
                return createToolRow(item);
            case THINKING:
                return createThinking(item);
            case PERMISSION:
                return createPermissionCard(item);
            case USAGE: {
                // Tokens and cost of chats saved before v1.4: no longer shown.
                View hidden = new View(mActivity);
                hidden.setVisibility(View.GONE);
                return hidden;
            }
            case NOTICE: {
                TextView text = newText(13, R.attr.cdTextSecondary);
                text.setText(item.text);
                text.setGravity(Gravity.CENTER);
                text.setPadding(dp(24), 0, dp(24), 0);
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = dp(10);
                params.bottomMargin = dp(10);
                text.setLayoutParams(params);
                return text;
            }
            case ERROR:
            default: {
                TextView text = newText(mTextSize - 2, R.attr.cdError);
                text.setText(ClaudedroidChat.errorText(mActivity, item.text.toString()));
                text.setOnLongClickListener(v -> {
                    showMessageMenu(item);
                    return true;
                });
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = dp(8);
                params.bottomMargin = dp(8);
                if (!ClaudedroidChat.isCreditError(item.text.toString())) {
                    text.setLayoutParams(params);
                    return text;
                }
                LinearLayout box = new LinearLayout(mActivity);
                box.setOrientation(LinearLayout.VERTICAL);
                box.addView(text, matchWidth());
                TextView add = codeChip(getString(R.string.claudedroid_credit_add));
                add.setOnClickListener(v -> ClaudedroidViews.openUrl(mActivity, ClaudedroidChat.ADD_CREDIT_URL));
                LinearLayout.LayoutParams below = wrap();
                below.topMargin = dp(8);
                box.addView(add, below);
                box.setLayoutParams(params);
                return box;
            }
        }
    }

    /**
     * A tool call: a rounded row with its state (◌ working, ✓ done, ✕ failed), the tool and
     * what it works on. Tap: what it changed (diff) or returned.
     */
    private View createToolRow(ClaudedroidChat.Item item) {
        LinearLayout row = new LinearLayout(mActivity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.claudedroid_chip);
        row.setPadding(dp(12), dp(8), dp(14), dp(8));
        row.setOnClickListener(v -> ClaudedroidToolDetail.show(mActivity, item));

        boolean running = item.output == null;
        // State: a small spinner while it works, then ✓ or ✗.
        View state;
        if (running) {
            android.widget.ProgressBar spinner = new android.widget.ProgressBar(mActivity);
            spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ClaudedroidTheme.accent(mActivity)));
            state = spinner;
        } else {
            ImageView icon = new ImageView(mActivity);
            icon.setImageDrawable(ClaudedroidTheme.icon(mActivity, item.toolError ? R.drawable.claudedroid_ic_close : R.drawable.claudedroid_ic_check,
                ClaudedroidTheme.color(mActivity, item.toolError ? R.attr.cdError : R.attr.cdTextSecondary)));
            state = icon;
        }
        row.addView(state, new LinearLayout.LayoutParams(dp(16), dp(16)));

        TextView name = newText(13, R.attr.cdText);
        name.setText(item.tool);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setPadding(dp(8), 0, dp(8), 0);
        row.addView(name);

        TextView detail = newText(13, R.attr.cdTextSecondary);
        // A subagent at work: what it is doing now.
        detail.setText((running && item.progress != null && !item.progress.isEmpty() ? item.progress : item.text.toString()).replace('\n', ' '));
        detail.setTypeface(Typeface.MONOSPACE);
        detail.setSingleLine(true);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(detail, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        File file = ClaudedroidToolDetail.changedFile(item, mChat.getProject().getDirectory());
        if (file != null) {
            TextView open = newText(13, R.color.claudedroid_orange);
            open.setText(R.string.claudedroid_files_open);
            open.setTypeface(Typeface.DEFAULT_BOLD);
            open.setPadding(dp(14), dp(8), dp(14), dp(8));
            open.setOnClickListener(v -> ClaudedroidFiles.openAny(mActivity, file));
            row.setPadding(dp(12), 0, 0, 0);
            row.addView(open);
        }

        LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = dp(3);
        params.bottomMargin = dp(3);
        row.setLayoutParams(params);
        return row;
    }

    /** Claude's reasoning: a folded "Thinking" line; a tap shows it. */
    private View createThinking(ClaudedroidChat.Item item) {
        LinearLayout box = new LinearLayout(mActivity);
        box.setOrientation(LinearLayout.VERTICAL);
        boolean open = mOpenThinking.contains(item);
        TextView header = newText(13, R.attr.cdTextSecondary);
        header.setText(R.string.claudedroid_thinking);
        header.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
        header.setCompoundDrawablePadding(dp(4));
        android.graphics.drawable.Drawable chevron = small(open ? R.drawable.claudedroid_ic_chevron_up : R.drawable.claudedroid_ic_chevron_down, R.attr.cdTextSecondary);
        chevron.setBounds(0, 0, dp(14), dp(14));
        header.setCompoundDrawablesRelative(null, null, chevron, null);
        header.setPadding(dp(4), dp(4), dp(4), dp(4));
        box.addView(header, wrap());
        if (open) {
            TextView body = newText(13, R.attr.cdTextSecondary);
            body.setTag("body");
            body.setText(item.text);
            body.setTextIsSelectable(true);
            body.setLineSpacing(0, 1.15f);
            body.setPadding(dp(10), dp(2), dp(4), dp(6));
            box.addView(body, matchWidth());
        }
        header.setOnClickListener(v -> {
            if (!mOpenThinking.remove(item)) mOpenThinking.add(item);
            refreshView(item);
        });
        LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = dp(6);
        box.setLayoutParams(params);
        return box;
    }

    /** Draws an item again (a tool that finished, an answered permission). */
    private void refreshView(ClaudedroidChat.Item item) {
        View old = mViews.get(item);
        if (old == null) return;
        int index = mList.indexOfChild(old);
        mList.removeView(old);
        View view = createView(item);
        mViews.put(item, view);
        mList.addView(view, index);
    }

    /** Whether some of a text is left out of its lines. */
    private static boolean isCut(TextView view) {
        android.text.Layout layout = view.getLayout();
        if (layout == null || layout.getLineCount() == 0) return false;
        int last = layout.getLineCount() - 1;
        return last >= view.getMaxLines() || layout.getEllipsisCount(last) > 0 || layout.getLineEnd(last) < view.length();
    }

    private void readAll(ClaudedroidChat.Item item) {
        item.read = true;
        ClaudedroidToolDetail.showRequest(mActivity, item);
    }

    /** A command that does not fit in its card is shown before it is allowed: its end can be the worst part. */
    private boolean readFirst(ClaudedroidChat.Item item, View more) {
        if (item.read || item.hasMore() || more.getParent() == null || more.getVisibility() != View.VISIBLE) return false;
        readAll(item);
        return true;
    }

    private View createPermissionCard(ClaudedroidChat.Item item) {
        LinearLayout card = new LinearLayout(mActivity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.claudedroid_card);
        card.setPadding(dp(14), dp(12), dp(14), dp(8));
        LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = dp(8);
        params.bottomMargin = dp(8);
        card.setLayoutParams(params);

        TextView title = newText(15, R.attr.cdText);
        title.setText(item.isQuestion() ? getString(R.string.claudedroid_chat_question)
            : item.isPlan() ? getString(R.string.claudedroid_chat_plan_title)
            : getString(R.string.claudedroid_chat_permission, item.tool));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title, matchWidth());

        if (item.isQuestion()) {
            addQuestions(card, item);
            return card;
        }

        TextView detail = null;
        if (item.text.length() > 0) {
            detail = newText(13, R.attr.cdTextSecondary);
            detail.setText(item.text);
            detail.setTypeface(Typeface.MONOSPACE);
            detail.setTextIsSelectable(true);
            if (!item.isPower()) { // a root command is never approved half read
                detail.setMaxLines(ClaudedroidToolText.SHOWN_LINES);
                detail.setEllipsize(TextUtils.TruncateAt.END);
            }
            LinearLayout.LayoutParams detailParams = matchWidth();
            detailParams.topMargin = dp(6);
            card.addView(detail, detailParams);
        }
        // A long command, or what goes into a file: to read it before allowing it.
        TextView more = newText(13, R.color.claudedroid_orange);
        if (!item.isPower() && item.input != null) {
            more.setText(R.string.claudedroid_chat_permission_more);
            more.setPadding(0, dp(8), dp(16), dp(8));
            more.setOnClickListener(v -> readAll(item));
            card.addView(more, wrap());
            if (!item.hasMore() && ClaudedroidToolText.isShownWhole(item.text)) {
                more.setVisibility(View.GONE);
                TextView shown = detail;
                // With big letters less fits: what counts is what is on the screen.
                if (shown != null) shown.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
                    if (more.getVisibility() != View.VISIBLE && isCut(shown)) more.post(() -> more.setVisibility(View.VISIBLE));
                });
            }
        }

        if (item.permission == ClaudedroidChat.PENDING) {
            LinearLayout buttons = new LinearLayout(mActivity);
            buttons.setGravity(Gravity.END);
            Button deny = newButton(item.isPlan() ? R.string.claudedroid_chat_plan_keep : R.string.claudedroid_chat_deny, R.attr.cdTextSecondary);
            deny.setOnClickListener(v -> mChat.answerPermission(item, false));
            Button allow = newButton(item.isPlan() ? R.string.claudedroid_chat_plan_approve : R.string.claudedroid_chat_allow, R.color.claudedroid_orange);
            allow.setOnClickListener(v -> {
                if (!readFirst(item, more)) mChat.answerPermission(item, true);
            });
            if (item.suggestions != null) {
                Button always = newButton(R.string.claudedroid_chat_allow_always, R.attr.cdText);
                always.setOnClickListener(v -> {
                    if (!readFirst(item, more)) mChat.allowAlways(item);
                });
                buttons.addView(always);
            }
            buttons.addView(deny);
            buttons.addView(allow);
            card.addView(buttons, matchWidth());
        } else {
            boolean allowed = item.permission == ClaudedroidChat.ALLOWED;
            TextView status = newText(13, allowed ? R.color.claudedroid_orange : R.attr.cdTextSecondary);
            status.setText(item.isPlan() ? (allowed ? R.string.claudedroid_chat_plan_approved : R.string.claudedroid_chat_plan_rejected)
                : allowed ? R.string.claudedroid_chat_allowed : R.string.claudedroid_chat_denied);
            status.setGravity(Gravity.END);
            status.setPadding(0, dp(6), 0, dp(4));
            card.addView(status, matchWidth());
        }
        return card;
    }

    /** AskUserQuestion: each question with its options as buttons; the chosen ones in orange. */
    private void addQuestions(LinearLayout card, ClaudedroidChat.Item item) {
        JSONArray questions = item.input == null ? null : item.input.optJSONArray("questions");
        if (questions == null) return;
        boolean pending = item.permission == ClaudedroidChat.PENDING;
        boolean anyMultiple = false;
        List<String> summary = new ArrayList<>();
        for (int i = 0; i < questions.length(); i++) {
            JSONObject question = questions.optJSONObject(i);
            if (question == null) continue;
            final int index = i;
            boolean multiple = question.optBoolean("multiSelect");
            anyMultiple |= multiple;
            Set<String> chosen = item.choices.get(i);
            if (chosen != null && !chosen.isEmpty()) summary.add(TextUtils.join(", ", chosen));

            TextView text = newText(15, R.attr.cdText);
            text.setText(question.optString("question"));
            LinearLayout.LayoutParams textParams = matchWidth();
            textParams.topMargin = dp(10);
            card.addView(text, textParams);
            if (!pending) continue;

            JSONArray options = question.optJSONArray("options");
            List<String> own = new ArrayList<>(); // what the user wrote instead of an option
            if (chosen != null) own.addAll(chosen);
            for (int j = 0; options != null && j < options.length(); j++) {
                JSONObject option = options.optJSONObject(j);
                if (option == null) continue;
                String label = option.optString("label");
                own.remove(label);
                String description = option.optString("description");
                Button button = optionButton(label + (description.isEmpty() ? "" : "\n" + description), multiple,
                    chosen != null && chosen.contains(label));
                button.setOnClickListener(v -> mChat.chooseOption(item, index, label));
                card.addView(button, matchWidth());
            }
            String written = own.isEmpty() ? null : own.get(0);
            Button other = optionButton(written == null ? getString(R.string.claudedroid_chat_question_other) : written, multiple, written != null);
            other.setOnClickListener(v -> writeAnswer(item, index, question.optString("question"), written, multiple));
            card.addView(other, matchWidth());
        }

        if (pending) {
            LinearLayout buttons = new LinearLayout(mActivity);
            buttons.setGravity(Gravity.END);
            Button skip = newButton(R.string.claudedroid_chat_question_skip, R.attr.cdTextSecondary);
            skip.setOnClickListener(v -> mChat.answerPermission(item, false));
            buttons.addView(skip);
            if (anyMultiple) {
                Button send = newButton(R.string.claudedroid_chat_question_send, R.color.claudedroid_orange);
                send.setEnabled(ClaudedroidChat.allAnswered(item));
                send.setOnClickListener(v -> mChat.sendAnswers(item));
                buttons.addView(send);
            }
            card.addView(buttons, matchWidth());
        } else {
            boolean answered = item.permission == ClaudedroidChat.ALLOWED;
            TextView status = newText(13, answered ? R.color.claudedroid_orange : R.attr.cdTextSecondary);
            status.setText(answered ? getString(R.string.claudedroid_chat_question_answered, TextUtils.join("  ·  ", summary))
                : getString(R.string.claudedroid_chat_question_skipped));
            status.setPadding(0, dp(8), 0, dp(4));
            card.addView(status, matchWidth());
        }
    }

    private Button optionButton(String text, boolean multiple, boolean selected) {
        Button button = newButton(0, selected ? R.color.claudedroid_orange : R.attr.cdText);
        button.setText(text);
        button.setCompoundDrawablePadding(dp(12));
        button.setCompoundDrawablesRelative(small(multiple
            ? (selected ? R.drawable.claudedroid_ic_checkbox_on : R.drawable.claudedroid_ic_checkbox_off)
            : (selected ? R.drawable.claudedroid_ic_radio_on : R.drawable.claudedroid_ic_radio_off),
            selected ? 0 : R.attr.cdTextSecondary), null, null, null);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        return button;
    }

    /** "Other…": an answer in the user's own words. @param before the one written earlier, or null */
    private void writeAnswer(ClaudedroidChat.Item item, int question, String title, @Nullable String before, boolean multiple) {
        EditText input = new EditText(mActivity);
        input.setText(before);
        input.setSelection(input.length());
        input.setMaxLines(6);
        FrameLayout frame = new FrameLayout(mActivity);
        frame.setPadding(dp(20), dp(8), dp(20), 0);
        frame.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(mActivity)
            .setTitle(title)
            .setView(frame)
            .setPositiveButton(android.R.string.ok, (d, w) -> {
                String answer = input.getText().toString().trim();
                if (answer.equals(before)) return;
                if (before != null && multiple) mChat.chooseOption(item, question, before); // takes it out
                if (!answer.isEmpty()) mChat.chooseOption(item, question, answer);
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .create();
        if (dialog.getWindow() != null)
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    private void bindAssistant(ViewGroup message, ClaudedroidChat.Item item) {
        TextView view = (TextView) message.getChildAt(0);
        File project = mChat.getProject().getDirectory();
        // The home folder as "~", as in the terminal (shorter, and nobody needs the real path).
        ClaudedroidFileLinks.show(mActivity, mMarkwon, view, ClaudedroidToolText.shortenPath(item.text.toString()), project);
        List<File> media = ClaudedroidMediaCard.in(view.getText(), project);
        List<ClaudedroidCodeBlock> blocks = ClaudedroidCodeBlock.in(item.text);
        Object tag = java.util.Arrays.asList(media, blocks);
        if (tag.equals(message.getTag())) return; // while it writes, the buttons and media it named stay
        message.setTag(tag);
        message.removeViews(1, message.getChildCount() - 1);
        for (ClaudedroidCodeBlock block : blocks) {
            LinearLayout.LayoutParams params = wrap();
            params.topMargin = dp(8);
            message.addView(codeButtons(item, block), params);
        }
        for (File file : media) {
            View card = ClaudedroidMediaCard.create(mActivity, file, Math.min(dp(300), Math.max(dp(200), mWidth * 8 / 10)));
            LinearLayout.LayoutParams params = card.getLayoutParams() == null ? wrap() : (LinearLayout.LayoutParams) card.getLayoutParams();
            params.topMargin = dp(8);
            message.addView(card, params);
        }
    }

    /** Under a message, for each of its code blocks: run it in the terminal (when it is a command) and copy it. */
    private View codeButtons(ClaudedroidChat.Item item, ClaudedroidCodeBlock block) {
        LinearLayout row = new LinearLayout(mActivity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        String command = block.command();
        TextView first = codeChip(command != null ? "▶ " + block.title() : block.title());
        row.addView(first, wrap());
        if (command == null) {
            first.setCompoundDrawablePadding(dp(8));
            first.setCompoundDrawablesRelative(small(R.drawable.claudedroid_ic_copy, 0), null, null, null);
            first.setOnClickListener(v -> copyCode(block.code));
            ClaudedroidViews.say(first, getString(R.string.claudedroid_message_copy), null);
            return row;
        }
        LinearLayout all = new LinearLayout(mActivity);
        all.setOrientation(LinearLayout.VERTICAL);
        String key = mChat.getProject().id + "\n" + item.text + "\n" + command;
        first.setOnClickListener(v -> {
            ClaudedroidRun run = ClaudedroidRun.get(key);
            if (run == null || !run.isRunning()) confirmRun(command, all, key);
        });
        ClaudedroidViews.say(first, getString(R.string.claudedroid_run), null);
        android.widget.ImageButton copy = new android.widget.ImageButton(mActivity);
        copy.setImageDrawable(small(R.drawable.claudedroid_ic_copy, 0));
        copy.setBackgroundResource(R.drawable.claudedroid_chip);
        copy.setContentDescription(getString(R.string.claudedroid_message_copy));
        copy.setOnClickListener(v -> copyCode(command));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(40));
        params.setMarginStart(dp(8));
        row.addView(copy, params);
        all.addView(row);
        ClaudedroidRun run = ClaudedroidRun.get(key);
        if (run != null) showRun(all, run);
        return all;
    }

    private TextView codeChip(String text) {
        TextView chip = newText(14, R.color.claudedroid_orange);
        chip.setText(text);
        chip.setSingleLine();
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setMaxWidth(Math.max(dp(160), mWidth * 7 / 10));
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setMinHeight(dp(40));
        chip.setBackgroundResource(R.drawable.claudedroid_chip);
        chip.setPadding(dp(12), dp(7), dp(12), dp(7));
        return chip;
    }

    private void copyCode(String code) {
        ClaudedroidViews.copy(mActivity, "Claudedroid", code);
        Toast.makeText(mActivity, R.string.claudedroid_message_copied, Toast.LENGTH_SHORT).show();
    }

    /** Claude wrote the command, not the user: all of it is shown before it runs. */
    private void confirmRun(String command, LinearLayout all, String key) {
        boolean needsTerminal = ClaudedroidCodeBlock.needsTerminal(command);
        LinearLayout content = new LinearLayout(mActivity);
        content.setOrientation(LinearLayout.VERTICAL);
        TextView text = newText(14, R.attr.cdText);
        text.setTypeface(Typeface.MONOSPACE);
        text.setText(command);
        text.setTextIsSelectable(true);
        text.setPadding(dp(24), dp(12), dp(24), dp(4));
        content.addView(text);
        TextView where = newText(13, R.attr.cdTextSecondary);
        where.setText(needsTerminal ? R.string.claudedroid_run_needs_terminal : R.string.claudedroid_run_where);
        where.setPadding(dp(24), dp(8), dp(24), dp(4));
        content.addView(where);
        ScrollView scroll = new ScrollView(mActivity);
        scroll.addView(content);
        AlertDialog.Builder dialog = new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_run_title)
            .setView(scroll)
            .setNegativeButton(R.string.claudedroid_chat_cancel, null);
        if (needsTerminal) dialog.setPositiveButton(R.string.claudedroid_run_terminal, (d, w) -> mActivity.runInTerminal(command));
        else dialog.setPositiveButton(R.string.claudedroid_run, (d, w) -> showRun(all, ClaudedroidRun.start(mActivity, key, mChat.getProject().getDirectory(), command)))
            .setNeutralButton(R.string.claudedroid_run_terminal, (d, w) -> mActivity.runInTerminal(command));
        dialog.show();
    }

    /** What a command answers, under its button; it grows while it runs. */
    private void showRun(LinearLayout all, ClaudedroidRun run) {
        while (all.getChildCount() > 1) all.removeViewAt(1);
        LinearLayout result = new LinearLayout(mActivity);
        result.setOrientation(LinearLayout.VERTICAL);
        result.setBackgroundResource(R.drawable.claudedroid_settings_card);
        result.setPadding(dp(14), dp(8), dp(14), dp(8));
        TextView status = newText(13, R.attr.cdTextSecondary);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setPadding(0, dp(4), 0, dp(4));
        LinearLayout top = new LinearLayout(mActivity); // Stop is here and not under what it writes, which moves
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView stop = codeChip(getString(R.string.claudedroid_run_stop));
        stop.setBackgroundResource(R.drawable.claudedroid_chip_outline);
        stop.setPadding(dp(14), dp(7), dp(14), dp(7));
        stop.setMinHeight(dp(48));
        stop.setOnClickListener(v -> run.stop());
        top.addView(stop, wrap());
        result.addView(top, matchWidth());
        TextView output = newText(12, R.attr.cdText);
        output.setTypeface(Typeface.MONOSPACE);
        output.setPadding(0, dp(4), 0, dp(8));
        output.setOnClickListener(v -> showOutput(run));
        ClaudedroidViews.say(output, getString(R.string.claudedroid_run_see_all), null);
        result.addView(output, matchWidth());
        TextView action = codeChip("");
        action.setBackgroundResource(R.drawable.claudedroid_chip_outline);
        action.setPadding(dp(14), dp(7), dp(14), dp(7));
        action.setGravity(Gravity.CENTER);
        action.setMinHeight(dp(48));
        result.addView(action, wrap());

        Runnable update = () -> {
            boolean bottom = isAtBottom();
            String text = run.getOutput();
            status.setText(run.isRunning() ? getString(run.wasStopped() ? R.string.claudedroid_run_stopping : R.string.claudedroid_run_running)
                : run.wasStopped() ? getString(R.string.claudedroid_run_stopped)
                : run.failed() ? getString(R.string.claudedroid_run_failed, run.getExitCode()) : getString(R.string.claudedroid_run_done));
            output.setVisibility(run.isRunning() && text.isEmpty() ? View.GONE : View.VISIBLE);
            output.setText(text.isEmpty() ? getString(R.string.claudedroid_run_nothing) : ClaudedroidRun.end(text, 12, 1200));
            stop.setVisibility(run.isRunning() && !run.wasStopped() ? View.VISIBLE : View.GONE);
            action.setVisibility(run.isRunning() ? View.GONE : View.VISIBLE);
            action.setText(run.failed() ? R.string.claudedroid_run_fix : R.string.claudedroid_run_send);
            if (bottom) scrollToBottom();
        };
        action.setOnClickListener(v -> mActivity.sendText(aboutRun(run)));
        result.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                run.setListener(update);
                update.run();
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                run.removeListener(update);
            }
        });
        update.run();
        // A width of its own: inside one that wraps, the text was cut.
        result.setTag(R.id.claudedroid_chat_list, 9);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Math.max(dp(200), mWidth * 9 / 10), ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        all.addView(result, params);
    }

    /** The message that tells Claude what a command answered. */
    private String aboutRun(ClaudedroidRun run) {
        String output = run.getOutput(), command = "$ " + run.command.replace("\n", "\n$ ");
        String shown = output.isEmpty() ? getString(R.string.claudedroid_run_nothing) : ClaudedroidRun.end(output, 60, 4000);
        return run.failed() ? getString(R.string.claudedroid_run_ask_fix, run.getExitCode(), command, shown)
            : getString(run.wasStopped() ? R.string.claudedroid_run_ask_stopped : R.string.claudedroid_run_ask_done, command, shown);
    }

    /** All that it answered, to read it and copy it. */
    private void showOutput(ClaudedroidRun run) {
        String output = run.getOutput();
        if (output.isEmpty()) return;
        TextView text = newText(12, R.attr.cdText);
        text.setTypeface(Typeface.MONOSPACE);
        text.setText(output);
        text.setTextIsSelectable(true);
        text.setPadding(dp(24), dp(12), dp(24), dp(4));
        ScrollView scroll = new ScrollView(mActivity);
        scroll.addView(text);
        new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_run_result)
            .setView(scroll)
            .setPositiveButton(R.string.claudedroid_message_copy, (d, w) -> copyCode(output))
            .setNegativeButton(R.string.claudedroid_close, null)
            .show();
    }

    private boolean isAtBottom() {
        int bottom = mList.getHeight() - mScroll.getHeight() - mScroll.getScrollY();
        return bottom < dp(120);
    }

    void scrollToBottom() {
        mScroll.post(() -> mScroll.scrollTo(0, mList.getHeight()));
    }
}

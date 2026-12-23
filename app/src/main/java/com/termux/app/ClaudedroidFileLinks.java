package com.termux.app;

import android.app.Activity;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.R;

import java.io.File;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.noties.markwon.AbstractMarkwonPlugin;
import io.noties.markwon.LinkResolverDef;
import io.noties.markwon.Markwon;
import io.noties.markwon.MarkwonConfiguration;
import io.noties.markwon.core.spans.CodeSpan;

/**
 * Claudedroid: the files Claude names in its messages open with a tap, written as a Markdown link,
 * as code or as plain text. Only those that exist: the rest stays as text.
 */
final class ClaudedroidFileLinks {

    /** Something that may be a path: no spaces, quotes or brackets. */
    private static final Pattern WORD = Pattern.compile("[^\\s\\u00a0\"'`<>()\\[\\]{}|*?,;:=]+");
    /** Without a folder, only names with an extension are looked for ("notes.md", not "notes"). */
    private static final Pattern EXTENSION = Pattern.compile(".*[^./]\\.[A-Za-z0-9]{1,8}");
    /** "main.py:42" or "main.py#L42": the line is not part of the name. */
    private static final Pattern LINE = Pattern.compile("(:\\d+(:\\d+|-\\d+)?|#L?\\d+(-L?\\d+)?)$");

    private ClaudedroidFileLinks() {}

    /** For Markwon: links to a file open it; the others go to the browser as always. */
    static AbstractMarkwonPlugin plugin(Activity activity, Supplier<File> project) {
        return new AbstractMarkwonPlugin() {
            @Override
            public void configureConfiguration(@NonNull MarkwonConfiguration.Builder builder) {
                LinkResolverDef browser = new LinkResolverDef();
                builder.linkResolver((view, link) -> {
                    File file = resolveLink(link, project.get());
                    if (file != null) ClaudedroidFiles.openAny(activity, file);
                    else if (isPath(link)) Toast.makeText(activity, R.string.claudedroid_files_missing, Toast.LENGTH_LONG).show();
                    else browser.resolve(view, link);
                });
            }
        };
    }

    /** Shows a message with its files as links. */
    static void show(Activity activity, Markwon markwon, TextView view, String markdown, File project) {
        SpannableStringBuilder text = new SpannableStringBuilder(markwon.toMarkdown(markdown));
        mark(text, project, file -> ClaudedroidFiles.openAny(activity, file));
        markwon.setParsedMarkdown(view, text);
    }

    interface OnFile {
        void onFile(File file);
    }

    /** Makes the files named in a text tappable. */
    static void mark(Spannable text, File project, OnFile onFile) {
        // Inline code first: a name in it may have spaces.
        for (CodeSpan code : text.getSpans(0, text.length(), CodeSpan.class)) {
            int start = text.getSpanStart(code), end = text.getSpanEnd(code);
            // Markwon puts a hard space at each side of the code.
            while (start < end && text.charAt(start) == '\u00a0') start++;
            while (end > start && text.charAt(end - 1) == '\u00a0') end--;
            link(text, start, end, project, onFile);
        }
        Matcher words = WORD.matcher(text);
        while (words.find()) {
            int start = words.start(), end = words.end();
            while (end > start && text.charAt(end - 1) == '.') end--; // the end of the sentence
            link(text, start, end, project, onFile);
        }
    }

    private static void link(Spannable text, int start, int end, File project, OnFile onFile) {
        if (end <= start) return;
        File file = resolve(text.subSequence(start, end).toString(), project);
        if (file == null) return;
        for (ClickableSpan other : text.getSpans(start, end, ClickableSpan.class)) {
            // "README.md" looks like a web address (.md is a country's): that link is replaced.
            int from = text.getSpanStart(other), to = text.getSpanEnd(other);
            boolean guessed = other instanceof URLSpan && from >= start && to <= end
                && ((URLSpan) other).getURL().equals("http://" + text.subSequence(from, to));
            if (!guessed) return; // written as a link by Claude, or already marked
            text.removeSpan(other);
        }
        text.setSpan(new FileSpan(file, onFile), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static final class FileSpan extends ClickableSpan {
        final File file;
        private final OnFile mOnFile;

        FileSpan(File file, OnFile onFile) {
            this.file = file;
            mOnFile = onFile;
        }

        @Override
        public void onClick(@NonNull View view) {
            mOnFile.onFile(file);
        }
    }

    /** The file or folder a piece of text names, or null if it is not one that exists. */
    @Nullable
    static File resolve(String name, File project) {
        name = LINE.matcher(name.trim()).replaceFirst("");
        if (name.length() < 3 || name.length() > 1000 || name.indexOf('\n') >= 0) return null;
        boolean folder = name.indexOf('/') >= 0;
        if (!folder && !EXTENSION.matcher(name).matches()) return null;
        File file = name.startsWith("/") || name.startsWith("~/") ? ClaudedroidPc.toPhone(name) : new File(project, name);
        return file.isFile() || folder && file.isDirectory() ? file : null;
    }

    /** The file a Markdown link goes to, or null for a web address. */
    @Nullable
    static File resolveLink(String link, File project) {
        String path = link;
        if (path.startsWith("file://")) path = path.substring(7);
        else if (path.startsWith("http://")) path = path.substring(7); // added to "README.md"
        else if (path.contains("://")) return null;
        File file = resolve(path, project);
        // "my%20file.txt". Not URLDecoder: it would turn "+" into a space.
        return file != null || path.indexOf('%') < 0 ? file : resolve(android.net.Uri.decode(path), project);
    }

    /** Whether a link was meant for a file (a browser could do nothing with it). */
    static boolean isPath(String link) {
        return link.startsWith("file:") || link.startsWith("/") || link.startsWith("~") || link.startsWith("./") || link.startsWith("../")
            || !link.matches("(?s)[A-Za-z][A-Za-z0-9+.-]*:.*") && !link.startsWith("#") && !link.startsWith("www.");
    }

    /** Taps on links, but not when a long press (the message's menu) ends over one. */
    static final class TapMovement extends LinkMovementMethod {
        private static TapMovement sInstance;

        static TapMovement get() {
            if (sInstance == null) sInstance = new TapMovement();
            return sInstance;
        }

        @Override
        public boolean onTouchEvent(TextView view, Spannable text, MotionEvent event) {
            if (event.getAction() == MotionEvent.ACTION_UP
                && event.getEventTime() - event.getDownTime() >= ViewConfiguration.getLongPressTimeout()) {
                if (!view.isTextSelectable()) Selection.removeSelection(text);
                return true;
            }
            return super.onTouchEvent(view, text, event);
        }
    }
}

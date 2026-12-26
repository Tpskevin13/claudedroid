package com.termux.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Layout;
import android.text.Selection;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.style.CharacterStyle;
import android.text.style.UpdateAppearance;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;
import com.termux.shared.logger.Logger;

import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.CRC32;

/**
 * Claudedroid: an editor for the project's files (Files > a file > Edit), with the numbers of the
 * lines, the colors of the code ({@link ClaudedroidCode}) and a button that takes what is selected
 * to the chat. Claude can be changing the same file: nothing is overwritten without asking.
 */
public final class ClaudedroidEditorActivity extends ClaudedroidScreen {

    private static final String EXTRA_FILE = "file";
    private static final String LOG_TAG = "ClaudedroidEditor";
    /** A text box gets slow with more than this, or with a line longer than this. */
    private static final int MAX_BYTES = 256 * 1024, MAX_LINE = 5000;
    /** A longer selection goes to the chat only as the numbers of its lines: Claude reads the file. */
    private static final int MAX_ASK = 4000;
    /** The colors wait for a pause in the typing. */
    private static final long COLORS_DELAY_MS = 120;
    private static final String TAB = "⇥", UNTAB = "⇤";
    /** What is slow to find in a phone's keyboard. */
    private static final String[] KEYS = {TAB, UNTAB, "{", "}", "(", ")", "[", "]", "<", ">", "\"", "'", "`", "=", ":", ";", "/", "\\", "_", "-", "+", "*", "$", "#", "&", "|", "!", "?", "%", "@"};

    private static final ExecutorService sWorker = Executors.newSingleThreadExecutor();

    private File mFile;
    private EditText mText;
    private Numbers mNumbers;
    private ScrollView mScroll;
    private HorizontalScrollView mAcross;
    /** What is in the file, as it was read or saved. */
    private String mSaved = "";
    /** Of its bytes, to notice that someone else changed it. */
    private long mChecksum;
    private boolean mCrLf;
    private boolean mWrap;
    /** The width there is for the text, and that of a character. */
    private int mViewport;
    private float mCharWidth;

    private ClaudedroidCode.Marks mMarks = new ClaudedroidCode.Marks();
    private int[] mColors;
    /** The part of the text that has its colors now. */
    private int mPaintedFrom, mPaintedTo;
    /** Goes up with every change, to ignore the colors of an older text. */
    private int mVersion;
    /** While Android undoes or repeats a change, a new line comes back as it was. */
    private boolean mUndoing;
    private final Runnable mChanged = this::onChanged;

    private LinearLayout mFindBar;
    private EditText mFind;
    private TextView mFindCount;
    private final Found mFound = new Found();

    static boolean canEdit(File file) {
        return file.length() <= MAX_BYTES && decode(read(file)) != null;
    }

    static void open(Context context, File file) {
        context.startActivity(new Intent(context, ClaudedroidEditorActivity.class).putExtra(EXTRA_FILE, file.getAbsolutePath()));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(null); // the text is in the draft: it would be too much for the saved state
        mFile = new File(getIntent().getStringExtra(EXTRA_FILE));
        mWrap = ClaudedroidOptions.isWrapLines(this);
        mColors = ClaudedroidTheme.LIGHT.equals(ClaudedroidTheme.get(this)) // comment, string, keyword, number, name
            ? new int[]{0xFF6E7781, 0xFF0A3069, 0xFFCF222E, 0xFF0550AE, 0xFF8250DF}
            : new int[]{0xFF8B949E, 0xFFA5D6FF, 0xFFFF7B72, 0xFF79C0FF, 0xFFD2A8FF};
        createViews();
        if (!recover() && !load()) {
            Toast.makeText(this, R.string.claudedroid_editor_cannot, Toast.LENGTH_LONG).show();
            finish();
        }
    }

    // ---------------------------------------------------------------- the file

    @Nullable
    private static byte[] read(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] bytes = new byte[(int) Math.min(file.length(), MAX_BYTES + 1)];
            int read = 0;
            for (int count; read < bytes.length && (count = in.read(bytes, read, bytes.length - read)) > 0; ) read += count;
            return read == bytes.length ? bytes : java.util.Arrays.copyOf(bytes, read);
        } catch (Exception e) {
            return null;
        }
    }

    /** Null when it is not text, or not one for a text box: it would be saved different, or be too slow. */
    @Nullable
    static String decode(@Nullable byte[] bytes) {
        if (bytes == null || bytes.length > MAX_BYTES) return null;
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(); // fails if it is not UTF-8
        } catch (CharacterCodingException e) {
            return null;
        }
        return text.indexOf('\0') >= 0 || longestLine(text, 0) > MAX_LINE ? null : text;
    }

    /** Windows lines (\r\n), all of them: they are edited as \n and saved as they were. */
    static boolean isCrLf(String text) {
        int lines = 0;
        for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1), lines++) if (i == 0 || text.charAt(i - 1) != '\r') return false;
        return lines > 0;
    }

    private static long checksum(@Nullable byte[] bytes) {
        if (bytes == null) return -1;
        CRC32 crc = new CRC32();
        crc.update(bytes);
        return crc.getValue() << 20 | bytes.length;
    }

    private boolean load() {
        byte[] bytes = read(mFile);
        String text = decode(bytes);
        if (text == null) return false;
        mCrLf = isCrLf(text);
        mSaved = mCrLf ? text.replace("\r\n", "\n") : text;
        mChecksum = checksum(bytes);
        mText.setText(mSaved);
        onChanged();
        return true;
    }

    /** The text as it was before Android closed the app without saving it. */
    private boolean recover() {
        String draft = ClaudedroidTheme.readFile(draft());
        int line = draft.indexOf('\n');
        if (line < 0) return false;
        if (!load()) {
            if (mFile.exists()) return false; // not a text any more
            mSaved = ""; // deleted meanwhile: what was being written is all there is, and saving it makes the file again
        }
        try {
            mChecksum = Long.parseLong(draft.substring(0, line)); // of the file it was written over
        } catch (NumberFormatException e) {
            return true;
        }
        mText.setText(draft.substring(line + 1));
        onChanged();
        Toast.makeText(this, R.string.claudedroid_editor_recovered, Toast.LENGTH_LONG).show();
        return true;
    }

    private File draft() {
        return new File(getCacheDir(), "editor/" + Long.toHexString(checksum(mFile.getAbsolutePath().getBytes(StandardCharsets.UTF_8))));
    }

    private boolean isModified() {
        return !mSaved.contentEquals(mText.getText());
    }

    /** Saves, asking first if the file is not the one that was opened. */
    private void save(Runnable then) {
        if (!isModified()) {
            then.run();
            return;
        }
        if (checksum(read(mFile)) == mChecksum) {
            write(then);
            return;
        }
        new AlertDialog.Builder(this)
            .setTitle(R.string.claudedroid_editor_changed)
            .setMessage(R.string.claudedroid_editor_changed_text)
            .setPositiveButton(R.string.claudedroid_editor_mine, (d, w) -> write(then))
            .setNegativeButton(R.string.claudedroid_editor_theirs, (d, w) -> reload())
            .setNeutralButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private void write(Runnable then) {
        String text = mText.getText().toString();
        byte[] bytes = (mCrLf ? text.replace("\n", "\r\n") : text).getBytes(StandardCharsets.UTF_8);
        try {
            ClaudedroidTheme.replaceFile(mFile, bytes);
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG, "Could not save the file", e);
            new AlertDialog.Builder(this).setTitle(R.string.claudedroid_editor_failed).setMessage(String.valueOf(e.getMessage()))
                .setPositiveButton(R.string.claudedroid_close, null).show();
            return;
        }
        mSaved = text;
        mChecksum = checksum(bytes);
        //noinspection ResultOfMethodCallIgnored
        draft().delete();
        onChanged();
        then.run();
    }

    /** What is in the file now, at the same place of the screen. */
    private void reload() {
        int cursor = mText.getSelectionStart(), scroll = mScroll.getScrollY();
        if (!load()) {
            finish(); // deleted, or not a text any more
            return;
        }
        mText.setSelection(Math.max(0, Math.min(cursor, mText.length())));
        mText.post(() -> mScroll.scrollTo(0, scroll));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing() || isModified() || checksum(read(mFile)) == mChecksum) return;
        reload(); // Claude changed it meanwhile
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isFinishing()) return; // saved, or thrown away
        if (isModified()) ClaudedroidTheme.writeFile(draft(), mChecksum + "\n" + mText.getText());
        else //noinspection ResultOfMethodCallIgnored
            draft().delete();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (mText != null) mText.removeCallbacks(mChanged);
    }

    @Override
    public void onBackPressed() {
        if (mFindBar.getVisibility() == View.VISIBLE) {
            find(false);
        } else if (!isModified()) {
            leave();
        } else {
            new AlertDialog.Builder(this)
                .setMessage(getString(R.string.claudedroid_editor_leave, mFile.getName()))
                .setPositiveButton(R.string.claudedroid_editor_save, (d, w) -> save(this::leave))
                .setNegativeButton(R.string.claudedroid_editor_leave_without, (d, w) -> leave())
                .setNeutralButton(R.string.claudedroid_chat_cancel, null)
                .show();
        }
    }

    private void leave() {
        //noinspection ResultOfMethodCallIgnored
        draft().delete();
        finish();
    }

    // ---------------------------------------------------------------- the screen

    private void createViews() {
        LinearLayout root = createScreen(mFile.getName());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) // Android's own, since that version
            addButton(R.drawable.claudedroid_ic_undo, R.string.claudedroid_editor_undo, () -> mText.onTextContextMenuItem(android.R.id.undo));
        addButton(R.drawable.claudedroid_ic_claudedroid, R.string.claudedroid_editor_ask, this::ask);
        addButton(R.drawable.claudedroid_ic_check, R.string.claudedroid_editor_save, () ->
            save(() -> Toast.makeText(this, R.string.claudedroid_editor_saved, Toast.LENGTH_SHORT).show()));
        addButton(R.drawable.claudedroid_ic_more, R.string.claudedroid_editor_more, this::showMore);

        createFindBar(root);

        mText = new EditText(this) {
            @Override
            protected void onSelectionChanged(int start, int end) {
                super.onSelectionChanged(start, end);
                if (mNumbers != null) mNumbers.invalidate();
            }

            @Override
            public boolean onTextContextMenuItem(int id) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return super.onTextContextMenuItem(id);
                mUndoing = id == android.R.id.undo || id == android.R.id.redo;
                try { // a paste is without the colors or links it was copied with
                    return super.onTextContextMenuItem(id == android.R.id.paste ? android.R.id.pasteAsPlainText : id);
                } finally {
                    mUndoing = false;
                }
            }
        };
        mText.setTypeface(Typeface.MONOSPACE);
        mText.setTextSize(13);
        mText.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        mText.setBackground(null);
        mText.setGravity(Gravity.TOP | Gravity.START);
        mText.setPadding(dp(8), dp(8), dp(16), dp(48));
        boolean prose = mFile.getName().matches("(?i).*\\.(md|markdown|txt)");
        mText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | (prose ? InputType.TYPE_TEXT_FLAG_CAP_SENTENCES : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        mText.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        mText.setFilters(new InputFilter[]{(source, start, end, dest, from, to) ->
            !mUndoing && end - start == 1 && source.charAt(start) == '\n' ? "\n" + indentAfter(dest, from) : null});
        mText.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) {
                mVersion++;
                mText.removeCallbacks(mChanged);
                mText.postDelayed(mChanged, COLORS_DELAY_MS);
            }
        });
        mText.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                menu.add(Menu.NONE, R.string.claudedroid_editor_ask, 0, R.string.claudedroid_editor_ask);
                return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) { return false; }
            @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                if (item.getItemId() != R.string.claudedroid_editor_ask) return false;
                ask();
                return true;
            }
            @Override public void onDestroyActionMode(ActionMode mode) {}
        });
        mCharWidth = mText.getPaint().measureText("m");

        // The numbers stay in place while the text goes sideways.
        FrameLayout holder = new FrameLayout(this); // gives the text its exact width: measuring all its lines is slow
        holder.addView(mText, new FrameLayout.LayoutParams(getResources().getDisplayMetrics().widthPixels, ViewGroup.LayoutParams.MATCH_PARENT));
        mAcross = new HorizontalScrollView(this);
        mAcross.setFillViewport(true);
        mAcross.addView(holder);
        mAcross.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l == mViewport) return;
            mViewport = r - l;
            mText.post(this::fitWidth);
        });
        mNumbers = new Numbers(this);
        LinearLayout content = new LinearLayout(this);
        content.setBaselineAligned(false);
        content.addView(mNumbers, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(mAcross, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        mScroll = new ScrollView(this);
        mScroll.setFillViewport(true);
        mScroll.addView(content);
        mScroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
            mNumbers.invalidate();
            paint(false);
        });
        mScroll.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            // The keyboard came up: the cursor must not be under it.
            if (b - t < oldB - oldT && mText.isFocused()) mText.post(() -> mText.bringPointIntoView(mText.getSelectionEnd()));
        });
        root.addView(mScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(createKeys(), ClaudedroidViews.matchWidth());
    }

    private View createKeys() {
        LinearLayout row = new LinearLayout(this);
        for (String key : KEYS) {
            TextView button = ClaudedroidViews.newText(this, 17, R.attr.cdText);
            button.setText(key);
            button.setTypeface(Typeface.MONOSPACE);
            button.setGravity(Gravity.CENTER);
            button.setBackgroundResource(R.drawable.claudedroid_chip_outline);
            if (key.equals(TAB)) button.setContentDescription(getString(R.string.claudedroid_editor_indent));
            else if (key.equals(UNTAB)) button.setContentDescription(getString(R.string.claudedroid_editor_unindent));
            button.setOnClickListener(v -> {
                if (key.equals(TAB)) indent(true);
                else if (key.equals(UNTAB)) indent(false);
                else insert(key);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(44), dp(40));
            params.setMargins(dp(2), dp(4), dp(2), dp(4));
            row.addView(button, params);
        }
        row.setPadding(dp(4), 0, dp(4), 0);
        HorizontalScrollView keys = new HorizontalScrollView(this);
        keys.setHorizontalScrollBarEnabled(false);
        keys.addView(row);
        return keys;
    }

    private void showMore() {
        ClaudedroidSheet sheet = new ClaudedroidSheet(this, mFile.getName());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            sheet.option(getString(R.string.claudedroid_editor_redo), null, false, () -> mText.onTextContextMenuItem(android.R.id.redo))
                .icon(R.drawable.claudedroid_ic_refresh);
        sheet.option(getString(R.string.claudedroid_editor_find), null, false, () -> find(true)).icon(R.drawable.claudedroid_ic_search)
            .option(getString(R.string.claudedroid_editor_wrap), getString(R.string.claudedroid_editor_wrap_text), mWrap, () -> {
                mWrap = !mWrap;
                ClaudedroidOptions.setWrapLines(this, mWrap);
                fitWidth();
            }).icon(R.drawable.claudedroid_ic_text);
        if (ClaudedroidWebActivity.canPreview(mFile))
            sheet.option(getString(R.string.claudedroid_files_preview), null, false, () -> save(() -> ClaudedroidWebActivity.open(this, mFile)))
                .icon(R.drawable.claudedroid_ic_screen);
        sheet.option(getString(R.string.claudedroid_message_share), null, false,
                () -> save(() -> ClaudedroidFiles.open(this, mFile, Intent.ACTION_SEND))).icon(R.drawable.claudedroid_ic_share)
            .show();
    }

    // ---------------------------------------------------------------- writing

    private void insert(String text) {
        int start = Math.max(0, Math.min(mText.getSelectionStart(), mText.getSelectionEnd())), end = Math.max(0, Math.max(mText.getSelectionStart(), mText.getSelectionEnd()));
        mText.getText().replace(start, end, text);
        mText.setSelection(start + text.length());
        mText.requestFocus();
    }

    /** One step to the right or to the left: the cursor's line, or all the selected ones. */
    private void indent(boolean more) {
        Editable text = mText.getText();
        int start = Math.max(0, Math.min(mText.getSelectionStart(), mText.getSelectionEnd())), end = Math.max(0, Math.max(mText.getSelectionStart(), mText.getSelectionEnd()));
        String step = step(text.toString(), mFile.getName());
        if (more && start == end) {
            insert(step);
            return;
        }
        mText.beginBatchEdit(); // one change, to undo
        // From the last line to the first one: the places of those that are left do not move.
        for (int line = lineStart(text, end > start && text.charAt(end - 1) == '\n' ? end - 1 : end); ; line = lineStart(text, line - 1)) {
            if (more) {
                if (line < text.length() && text.charAt(line) != '\n') text.insert(line, step);
            } else {
                int spaces = line;
                while (spaces < text.length() && spaces - line < step.length() && (text.charAt(spaces) == ' ' || spaces == line && text.charAt(spaces) == '\t')) spaces++;
                text.delete(line, spaces);
            }
            if (line == 0 || line <= start) break;
        }
        mText.endBatchEdit();
    }

    private static int lineStart(CharSequence text, int position) {
        while (position > 0 && text.charAt(position - 1) != '\n') position--;
        return position;
    }

    /** What the file uses to indent: tabs, or its smallest number of spaces. */
    static String step(String text, String file) {
        int smallest = 0;
        for (int line = 0; line >= 0 && line < text.length(); line = text.indexOf('\n', line) + 1) {
            int end = line;
            while (end < text.length() && text.charAt(end) == ' ') end++;
            if (end == line && text.charAt(line) == '\t') return "\t";
            int spaces = end - line;
            if (spaces > 1 && end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '*' && (smallest == 0 || spaces < smallest)) smallest = spaces;
            if (text.indexOf('\n', line) < 0) break;
        }
        if (smallest == 0) smallest = file.matches("(?i).*\\.(jsx?|tsx?|json|html?|css|scss|ya?ml|vue|dart|rb|xml|sh)") ? 2 : 4;
        return "        ".substring(0, Math.min(smallest, 8));
    }

    /** What a new line starts with: the same as the one before, and a step more after an opening bracket. */
    private String indentAfter(CharSequence text, int position) {
        int start = lineStart(text, position), end = start;
        while (end < position && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) end++;
        String indent = text.subSequence(start, end).toString();
        char last = position > start ? text.charAt(position - 1) : ' ';
        boolean opens = last == '{' || last == '(' || last == '[' || last == ':' && mFile.getName().matches("(?i).*\\.(py|ya?ml)");
        return opens ? indent + step(text.toString(), mFile.getName()) : indent;
    }

    // ---------------------------------------------------------------- colors and width

    /** After a pause in the typing. */
    private void onChanged() {
        mText.removeCallbacks(mChanged);
        String text = mText.getText().toString();
        setTitles((text.equals(mSaved) ? "" : "● ") + mFile.getName(), ClaudedroidToolText.shortenPath(String.valueOf(mFile.getParent())));
        fitWidth();
        mNumbers.setCount(text);
        if (mFindBar.getVisibility() == View.VISIBLE) countFound();
        int version = mVersion;
        String name = mFile.getName();
        sWorker.execute(() -> {
            ClaudedroidCode.Marks marks = ClaudedroidCode.scan(name, text);
            mText.post(() -> {
                if (version != mVersion || isDestroyed()) return; // more was typed: there will be others
                mMarks = marks;
                paint(true);
            });
        });
    }

    private static final class Color extends CharacterStyle implements UpdateAppearance { // not a ForegroundColorSpan: that one is copied with the text
        final int color;

        Color(int color) {
            this.color = color;
        }

        @Override
        public void updateDrawState(TextPaint paint) {
            paint.setColor(color);
        }
    }

    /** Colors what is on the screen, and a screen more on each side: with all the text, typing would be slow. */
    private void paint(boolean changed) {
        Layout layout = mText.getLayout();
        if (layout == null) {
            if (changed) mText.post(() -> paint(true));
            return;
        }
        int height = Math.max(mScroll.getHeight(), 1), top = mScroll.getScrollY();
        if (!changed && layout.getLineStart(layout.getLineForVertical(top)) >= mPaintedFrom
            && layout.getLineEnd(layout.getLineForVertical(top + height)) <= mPaintedTo) return;
        mPaintedFrom = layout.getLineStart(layout.getLineForVertical(top - height));
        mPaintedTo = layout.getLineEnd(layout.getLineForVertical(top + 2 * height));

        Editable text = mText.getText();
        Map<Long, Color> old = new HashMap<>();
        for (Color color : text.getSpans(0, text.length(), Color.class))
            old.put((long) text.getSpanStart(color) << 32 | text.getSpanEnd(color), color);
        for (int i = mMarks.firstAfter(mPaintedFrom); i < mMarks.count && mMarks.start[i] < mPaintedTo; i++) {
            int start = mMarks.start[i], end = Math.min(mMarks.end[i], text.length()), color = mColors[mMarks.kind[i]];
            if (start >= end) continue;
            Color same = old.get((long) start << 32 | end);
            if (same != null && same.color == color) old.remove((long) start << 32 | end); // it stays: each change draws the text again
            else text.setSpan(new Color(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        for (Color color : old.values()) text.removeSpan(color);
    }

    /** As wide as the screen (the long lines go on below), or as the longest line. */
    private void fitWidth() {
        if (mViewport == 0) return; // not yet on the screen
        int width = mViewport;
        if (!mWrap) width = Math.max(width, mText.getPaddingLeft() + mText.getPaddingRight() + (int) ((longestLine(mText.getText(), 4) + 8) * mCharWidth));
        ViewGroup.LayoutParams params = mText.getLayoutParams();
        if (params.width == width) return;
        params.width = width;
        mText.setLayoutParams(params);
        mText.post(() -> paint(true));
    }

    /** In characters; Chinese and emoji take two. @param tab how many a tab takes */
    static int longestLine(CharSequence text, int tab) {
        int longest = 0, line = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') line = 0;
            else line += c == '\t' ? Math.max(tab, 1) : c >= 0x2E80 && tab > 0 ? 2 : 1;
            if (line > longest) longest = line;
        }
        return longest;
    }

    /** The numbers of the lines, beside the text; the cursor's one stands out. */
    private final class Numbers extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect mVisible = new Rect();
        private int mDigits = 2;

        Numbers(Context context) {
            super(context);
            mPaint.setTypeface(Typeface.MONOSPACE);
            mPaint.setTextSize(mText.getTextSize() * 0.85f);
            mPaint.setTextAlign(Paint.Align.RIGHT);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setCount(String text) {
            int lines = 1;
            for (int i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) lines++;
            int digits = Math.max(2, String.valueOf(lines).length());
            if (digits != mDigits) requestLayout();
            mDigits = digits;
            invalidate();
        }

        @Override
        protected void onMeasure(int width, int height) {
            setMeasuredDimension((int) (mDigits * mPaint.measureText("0")) + dp(16), MeasureSpec.getSize(height));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            Layout layout = mText.getLayout();
            if (layout == null || !getLocalVisibleRect(mVisible)) return; // the canvas is for the whole of it, thousands of lines
            CharSequence text = mText.getText();
            int top = mText.getTotalPaddingTop(), cursor = Math.max(0, mText.getSelectionEnd());
            int first = layout.getLineForVertical(mVisible.top - top - dp(100)), last = layout.getLineForVertical(mVisible.bottom - top + dp(100)), cursorLine = layout.getLineForOffset(cursor);
            while (cursorLine > 0 && !startsLine(text, layout.getLineStart(cursorLine))) cursorLine--;
            int number = 0;
            for (int line = 0; line <= last; line++) {
                if (!startsLine(text, layout.getLineStart(line))) continue; // the rest of a long one
                number++;
                if (line < first) continue;
                mPaint.setColor(line == cursorLine ? ClaudedroidTheme.accent(ClaudedroidEditorActivity.this)
                    : ClaudedroidTheme.color(ClaudedroidEditorActivity.this, R.attr.cdTextSecondary));
                canvas.drawText(String.valueOf(number), getWidth() - dp(8), top + layout.getLineBaseline(line), mPaint);
            }
        }

        private boolean startsLine(CharSequence text, int position) {
            return position == 0 || position <= text.length() && text.charAt(position - 1) == '\n';
        }
    }

    // ---------------------------------------------------------------- search

    /** What was found, marked in the text. */
    private final class Found extends CharacterStyle implements UpdateAppearance {
        @Override
        public void updateDrawState(TextPaint paint) {
            paint.bgColor = ClaudedroidTheme.accent(ClaudedroidEditorActivity.this) & 0x00FFFFFF | 0x80000000;
        }
    }

    private void createFindBar(LinearLayout root) {
        mFindBar = new LinearLayout(this);
        mFindBar.setGravity(Gravity.CENTER_VERTICAL);
        mFindBar.setPadding(dp(16), 0, dp(4), dp(4));
        mFind = new EditText(this);
        mFind.setHint(R.string.claudedroid_editor_find);
        mFind.setSingleLine(true);
        mFind.setTextSize(15);
        mFind.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        mFind.setHintTextColor(ClaudedroidTheme.color(this, R.attr.cdTextSecondary));
        mFind.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        mFind.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        mFind.setOnEditorActionListener((v, action, event) -> {
            findNext(true);
            return true;
        });
        mFind.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) {
                mText.getText().removeSpan(mFound);
                countFound();
            }
        });
        mFindBar.addView(mFind, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        mFindCount = ClaudedroidViews.newText(this, 13, R.attr.cdTextSecondary);
        mFindCount.setPadding(dp(8), 0, dp(4), 0);
        mFindBar.addView(mFindCount);
        for (boolean next : new boolean[]{false, true}) {
            TextView button = ClaudedroidViews.newText(this, 18, R.attr.cdText);
            button.setText(next ? "↓" : "↑");
            button.setGravity(Gravity.CENTER);
            button.setContentDescription(getString(next ? R.string.claudedroid_editor_next : R.string.claudedroid_editor_previous));
            button.setOnClickListener(v -> findNext(next));
            mFindBar.addView(button, new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        mFindBar.setVisibility(View.GONE);
        root.addView(mFindBar, ClaudedroidViews.matchWidth());
    }

    private void find(boolean show) {
        mFindBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            mFind.requestFocus();
            countFound();
            return;
        }
        int found = mText.getText().getSpanStart(mFound); // the cursor goes where the search was
        mText.getText().removeSpan(mFound);
        mText.requestFocus();
        if (found >= 0) mText.setSelection(found);
    }

    private void countFound() {
        String what = mFind.getText().toString(), text = mText.getText().toString();
        int count = 0;
        if (!what.isEmpty()) for (int i = indexOf(text, what, 0); i >= 0; i = indexOf(text, what, i + what.length())) count++;
        mFindCount.setText(what.isEmpty() ? "" : String.valueOf(count));
    }

    /** From the last one found (or the cursor), and from the other end when there are no more. */
    private void findNext(boolean next) {
        String what = mFind.getText().toString(), text = mText.getText().toString();
        if (what.isEmpty()) return;
        int marked = mText.getText().getSpanStart(mFound), from = marked >= 0 ? marked : Math.max(0, mText.getSelectionEnd());
        int found;
        if (next) {
            found = indexOf(text, what, marked >= 0 ? from + 1 : from);
            if (found < 0) found = indexOf(text, what, 0);
        } else {
            found = lastIndexOf(text, what, from - 1);
            if (found < 0) found = lastIndexOf(text, what, text.length());
        }
        mText.getText().removeSpan(mFound);
        if (found < 0) return;
        mText.getText().setSpan(mFound, found, found + what.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        Layout layout = mText.getLayout();
        if (layout == null) return;
        mScroll.smoothScrollTo(0, layout.getLineTop(layout.getLineForOffset(found)) - mScroll.getHeight() / 3);
        mAcross.smoothScrollTo((int) layout.getPrimaryHorizontal(found) - mViewport / 2, 0);
    }

    private static int indexOf(String text, String what, int from) {
        for (int i = Math.max(from, 0); i <= text.length() - what.length(); i++) if (text.regionMatches(true, i, what, 0, what.length())) return i;
        return -1;
    }

    private static int lastIndexOf(String text, String what, int from) {
        for (int i = Math.min(from, text.length() - what.length()); i >= 0; i--) if (text.regionMatches(true, i, what, 0, what.length())) return i;
        return -1;
    }

    // ---------------------------------------------------------------- Claude

    /** To the chat, with what is selected (or only the name of the file), to write what to do with it. */
    private void ask() {
        Editable text = mText.getText();
        int start = Math.max(0, Selection.getSelectionStart(text)), end = Math.max(0, Selection.getSelectionEnd(text));
        String message = question(getString(R.string.claudedroid_editor_ask_file), getString(R.string.claudedroid_editor_ask_lines),
            ClaudedroidToolText.shortenPath(mFile.getAbsolutePath()), text.toString(), Math.min(start, end), Math.max(start, end));
        save(() -> ClaudedroidChatActivity.ask(this, message)); // Claude reads the file, not this screen
    }

    /** @param file "In %1$s:" @param lines "In %1$s, lines %2$d to %3$d:" */
    static String question(String file, String lines, String path, String text, int start, int end) {
        String selected = text.substring(start, end);
        if (selected.trim().isEmpty()) return String.format(file, "`" + path + "`") + " ";
        while (text.charAt(start) == '\n') start++;
        while (text.charAt(end - 1) == '\n') end--;
        int first = 1, last;
        for (int i = 0; i < start; i++) if (text.charAt(i) == '\n') first++;
        last = first;
        for (int i = start; i < end; i++) if (text.charAt(i) == '\n') last++;
        String place = String.format(lines, "`" + path + "`", first, last);
        if (end - start > MAX_ASK) return place + " ";
        String fence = selected.contains("```") ? "````" : "```", name = path.substring(path.lastIndexOf('/') + 1);
        String extension = name.lastIndexOf('.') > 0 ? name.substring(name.lastIndexOf('.') + 1) : "";
        return place + "\n\n" + fence + extension + "\n" + text.substring(start, end) + "\n" + fence + "\n\n";
    }
}

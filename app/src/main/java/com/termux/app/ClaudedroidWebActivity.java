package com.termux.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Claudedroid: shows the page Claude is making, inside the app. {@link #choose} lists the local
 * servers this app runs (Claude's "npm run dev", "python -m http.server"...) and the project's
 * index.html files; the page opens in a WebView with reload and "open in the browser". It is also
 * the preview of a single file: pages, pictures and tables in the WebView, Markdown and code as
 * text, and PDFs ({@link ClaudedroidPdf}).
 */
public final class ClaudedroidWebActivity extends Activity {

    private static final String EXTRA_URL = "url";
    /** Where a built or plain site usually has its first page. */
    private static final String[] PAGES = {"index.html", "dist/index.html", "build/index.html", "public/index.html", "out/index.html", "docs/index.html"};

    private static final String EXTRA_FILE = "file";
    /** A longer text would make the screen slow. */
    private static final int MAX_TEXT = 200_000;

    /** Null when the file is shown as text ({@link #mText}). */
    @Nullable private WebView mWeb;
    @Nullable private TextView mText;
    @Nullable private ClaudedroidPdf mPdf;
    /** Set in the preview of a file. */
    @Nullable private File mFile;
    private TextView mTitle;

    /** A sheet with the running servers and the project's pages (or a note when there are none). */
    static void choose(Activity activity, File project) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(activity, activity.getString(R.string.claudedroid_preview_title));
        int found = 0;
        for (int port : listeningPorts()) {
            String url = "http://127.0.0.1:" + port + "/";
            sheet.option(activity.getString(R.string.claudedroid_preview_server, port), url, false, () -> open(activity, url))
                .icon(R.drawable.claudedroid_ic_globe);
            found++;
        }
        for (String page : pages(project)) {
            File file = new File(project, page);
            sheet.option(page, activity.getString(R.string.claudedroid_preview_file), false, () -> open(activity, Uri.fromFile(file).toString()))
                .icon(R.drawable.claudedroid_ic_file);
            found++;
        }
        if (found == 0) sheet.note(activity.getString(R.string.claudedroid_preview_none));
        sheet.show();
    }

    /**
     * The usual first pages, then index.html one folder down (Claude often makes "mysite/index.html"),
     * skipping hidden folders and node_modules; at most 10.
     */
    static List<String> pages(File project) {
        List<String> pages = new ArrayList<>();
        for (String page : PAGES) {
            if (new File(project, page).isFile()) pages.add(page);
        }
        File[] dirs = project.listFiles(File::isDirectory);
        if (dirs != null) {
            java.util.Arrays.sort(dirs);
            for (File dir : dirs) {
                if (pages.size() >= 10) break;
                String page = dir.getName() + "/index.html";
                if (dir.getName().startsWith(".") || dir.getName().equals("node_modules") || pages.contains(page)) continue;
                if (new File(dir, "index.html").isFile()) pages.add(page);
            }
        }
        return pages;
    }

    /** Preview of a file of any kind {@link #canPreview} accepts. */
    static void open(Context context, File file) {
        context.startActivity(new Intent(context, ClaudedroidWebActivity.class)
            .putExtra(EXTRA_URL, Uri.fromFile(file).toString()).putExtra(EXTRA_FILE, file.getAbsolutePath()));
    }

    static boolean canPreview(File file) {
        return isWeb(file) || isText(file) || ClaudedroidPdf.isPdf(file);
    }

    private static boolean isWeb(File file) {
        return file.getName().toLowerCase(java.util.Locale.ROOT).matches(".*\\.(html?|png|jpe?g|gif|webp|bmp|svg)");
    }

    /** By what is inside, not by its extension: there are no zero bytes in a text. */
    private static boolean isText(File file) {
        byte[] start = new byte[4096];
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            int count = in.read(start);
            for (int i = 0; i < count; i++) if (start[i] == 0) return false;
            return !new String(start, 0, Math.max(count, 0), java.nio.charset.StandardCharsets.ISO_8859_1).startsWith("%PDF");
        } catch (java.io.IOException e) {
            return false;
        }
    }

    static void open(Context context, String url) {
        context.startActivity(new Intent(context, ClaudedroidWebActivity.class).putExtra(EXTRA_URL, url));
    }

    /**
     * Ports this app listens on (Claude's servers run as the app's user), from /proc/net/tcp and
     * tcp6: state 0A is LISTEN. The app's own servers (phone tools, web link, PC) are left out.
     */
    static List<Integer> listeningPorts() {
        TreeSet<Integer> ports = new TreeSet<>();
        int uid = Process.myUid();
        for (String table : new String[]{"/proc/net/tcp", "/proc/net/tcp6"}) {
            try (BufferedReader reader = new BufferedReader(new FileReader(table))) {
                reader.readLine(); // header
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length < 8 || !"0A".equals(parts[3])) continue;
                    if (Integer.parseInt(parts[7]) != uid) continue;
                    String local = parts[1];
                    int port = Integer.parseInt(local.substring(local.indexOf(':') + 1), 16);
                    ports.add(port);
                }
            } catch (Exception ignored) {}
        }
        ports.remove(ClaudedroidWebLink.ownPort());
        ports.remove(ClaudedroidPc.ownPort());
        ports.remove(ClaudedroidPhone.ownPort());
        return new ArrayList<>(ports);
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(ClaudedroidLocale.wrap(newBase));
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ClaudedroidTheme.apply(this);
        String url = getIntent().getStringExtra(EXTRA_URL);
        if (url == null) {
            finish();
            return;
        }
        String path = getIntent().getStringExtra(EXTRA_FILE);
        if (path != null) mFile = new File(path);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));
        bar.addView(button(R.drawable.claudedroid_ic_close, R.string.claudedroid_close, v -> finish()));
        mTitle = new TextView(this);
        mTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        mTitle.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
        mTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mTitle.setSingleLine(true);
        mTitle.setEllipsize(TextUtils.TruncateAt.END);
        mTitle.setText(mFile != null ? mFile.getName() : url);
        bar.addView(mTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean pdf = mFile != null && !isWeb(mFile) && ClaudedroidPdf.isPdf(mFile), table = mFile != null && ClaudedroidCsv.isTable(mFile);
        if (pdf) bar.addView(button(R.drawable.claudedroid_ic_search, R.string.claudedroid_preview_zoom, v -> mPdf.zoom()));
        bar.addView(button(R.drawable.claudedroid_ic_refresh, R.string.claudedroid_preview_reload, v -> reload()));
        bar.addView(mFile != null
            ? button(R.drawable.claudedroid_ic_share, R.string.claudedroid_message_share, v -> ClaudedroidFiles.open(this, mFile, Intent.ACTION_SEND))
            : button(R.drawable.claudedroid_ic_share, R.string.claudedroid_preview_browser, v -> openInBrowser()));
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (pdf) {
            showPdf(root);
            return;
        }
        if (mFile != null && !isWeb(mFile) && !table) {
            mText = new TextView(this);
            mText.setTextColor(ClaudedroidTheme.color(this, R.attr.cdText));
            mText.setLinkTextColor(ClaudedroidTheme.accent(this));
            mText.setPadding(dp(16), dp(8), dp(16), dp(24));
            mText.setTextIsSelectable(true);
            android.widget.ScrollView scroll = new android.widget.ScrollView(this);
            scroll.addView(mText);
            root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            setContentView(root);
            ClaudedroidTheme.paintContent(this);
            showText();
            return;
        }
        mWeb = new WebView(this);
        WebSettings settings = mWeb.getSettings();
        settings.setJavaScriptEnabled(!table);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        // Pinch to zoom; a picture starts whole on the screen.
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        mWeb.setWebViewClient(new WebViewClient());
        mWeb.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (!table && title != null && !title.isEmpty()) mTitle.setText(title); // a table has no title: it would be "about:blank"
            }
        });
        root.addView(mWeb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        ClaudedroidTheme.paintContent(this);
        if (table) showTable();
        else if (savedInstanceState == null || mWeb.restoreState(savedInstanceState) == null) mWeb.loadUrl(url);
    }

    private void reload() {
        if (mPdf != null) mPdf.show(mFile);
        else if (mWeb == null) showText();
        else if (isTable()) showTable();
        else mWeb.reload();
    }

    private boolean isTable() {
        return mFile != null && ClaudedroidCsv.isTable(mFile);
    }

    private void showPdf(LinearLayout root) {
        mPdf = new ClaudedroidPdf(this, new ClaudedroidPdf.Listener() {
            @Override
            public void onPage(int page, int count) {
                mTitle.setText(getString(R.string.claudedroid_preview_title_page, page, count, mFile.getName()));
            }

            @Override
            public void onFailed(boolean locked) {
                mTitle.setText(mFile.getName());
                new android.app.AlertDialog.Builder(ClaudedroidWebActivity.this)
                    .setMessage(locked ? R.string.claudedroid_preview_pdf_locked : R.string.claudedroid_preview_pdf_failed)
                    .setPositiveButton(R.string.claudedroid_files_open, (d, w) -> ClaudedroidFiles.open(ClaudedroidWebActivity.this, mFile, Intent.ACTION_VIEW))
                    .setNegativeButton(R.string.claudedroid_close, null)
                    .show();
            }
        });
        root.addView(mPdf, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        ClaudedroidTheme.paintContent(this);
        mPdf.show(mFile);
    }

    /** A .csv as a table. It is read on another thread: it can be long. */
    private void showTable() {
        int background = ClaudedroidTheme.color(this, R.attr.cdBackground), text = ClaudedroidTheme.color(this, R.attr.cdText);
        int line = ClaudedroidTheme.color(this, R.attr.cdTrack), header = ClaudedroidTheme.color(this, R.attr.cdSurface);
        String cut = getString(R.string.claudedroid_files_cut), missing = getString(R.string.claudedroid_files_missing);
        String empty = getString(R.string.claudedroid_files_empty_file);
        new Thread(() -> {
            String page;
            try {
                ClaudedroidCsv table = ClaudedroidCsv.read(mFile);
                page = table.toHtml(background, text, line, header, table.cut ? cut : table.rows.isEmpty() ? empty : "");
            } catch (java.io.IOException e) {
                page = ClaudedroidCsv.parse("").toHtml(background, text, line, header, missing);
            }
            String html = page;
            runOnUiThread(() -> {
                if (!isDestroyed()) mWeb.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
            });
        }, "claudedroid-table").start();
    }

    /** Read on another thread: it can be on a slow memory card. */
    private void showText() {
        String cut = getString(R.string.claudedroid_files_cut);
        new Thread(() -> {
            String text = readText(mFile, cut);
            runOnUiThread(() -> {
                if (!isDestroyed()) showText(text);
            });
        }, "claudedroid-text").start();
    }

    /** What a file says, up to a size; then, a note that there is more. Null when it cannot be read. */
    @Nullable
    static String readText(File file, String cut) {
        StringBuilder text = new StringBuilder();
        try (java.io.Reader in = new java.io.InputStreamReader(new java.io.FileInputStream(file), java.nio.charset.StandardCharsets.UTF_8)) {
            char[] buffer = new char[8192];
            int count;
            while (text.length() <= MAX_TEXT && (count = in.read(buffer)) > 0) text.append(buffer, 0, count); // one more, to know if there is
        } catch (java.io.IOException e) {
            return null;
        }
        if (text.length() <= MAX_TEXT) return text.toString();
        text.setLength(MAX_TEXT);
        return text.append("\n\n").append(cut).toString();
    }

    private void showText(@Nullable String text) {
        if (text == null) {
            mText.setText(R.string.claudedroid_files_missing);
            return;
        }
        if (mFile.getName().toLowerCase(java.util.Locale.ROOT).matches(".*\\.(md|markdown)")) {
            File folder = mFile.getParentFile();
            mText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            mText.setMovementMethod(ClaudedroidFileLinks.TapMovement.get());
            ClaudedroidFileLinks.show(this, io.noties.markwon.Markwon.builder(this)
                .usePlugin(ClaudedroidFileLinks.plugin(this, () -> folder)).build(), mText, text, folder);
        } else {
            mText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            mText.setTypeface(Typeface.MONOSPACE);
            mText.setText(text);
        }
    }

    private ImageButton button(int icon, int description, android.view.View.OnClickListener action) {
        ImageButton button = new ImageButton(this, null, android.R.attr.borderlessButtonStyle);
        button.setImageDrawable(ClaudedroidTheme.icon(this, icon, ClaudedroidTheme.color(this, R.attr.cdText)));
        button.setContentDescription(getString(description));
        button.setOnClickListener(action);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        button.setPadding(dp(10), dp(10), dp(10), dp(10));
        button.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        return button;
    }

    @Override
    protected void onResume() {
        super.onResume();
        ClaudedroidSecurity.onResume(this); // the app lock covers this screen too
    }

    @Override
    protected void onPause() {
        super.onPause();
        ClaudedroidSecurity.onPause(this);
    }

    private void openInBrowser() {
        String url = mWeb.getUrl();
        if (url == null || url.startsWith("file:")) {
            // Another app cannot read the app's files: only servers open outside.
            Toast.makeText(this, R.string.claudedroid_preview_browser_file, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException ignored) {}
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (mWeb != null && !isTable()) mWeb.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        if (mWeb != null && !isTable() && mWeb.canGoBack()) mWeb.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (mWeb != null) mWeb.destroy();
        if (mPdf != null) mPdf.close();
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

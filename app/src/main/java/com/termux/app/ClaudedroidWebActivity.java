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
 * the preview of a single file: pages and pictures in the WebView, Markdown and code as text.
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
        return isWeb(file) || isText(file);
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
        bar.addView(button(R.drawable.claudedroid_ic_refresh, R.string.claudedroid_preview_reload, v -> reload()));
        bar.addView(mFile != null
            ? button(R.drawable.claudedroid_ic_share, R.string.claudedroid_message_share, v -> ClaudedroidFiles.open(this, mFile, Intent.ACTION_SEND))
            : button(R.drawable.claudedroid_ic_share, R.string.claudedroid_preview_browser, v -> openInBrowser()));
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (mFile != null && !isWeb(mFile)) {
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
        settings.setJavaScriptEnabled(true);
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
                if (title != null && !title.isEmpty()) mTitle.setText(title);
            }
        });
        root.addView(mWeb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        ClaudedroidTheme.paintContent(this);
        if (savedInstanceState == null || mWeb.restoreState(savedInstanceState) == null) mWeb.loadUrl(url);
    }

    private void reload() {
        if (mWeb != null) mWeb.reload();
        else showText();
    }

    private void showText() {
        StringBuilder text = new StringBuilder();
        try (java.io.Reader in = new java.io.InputStreamReader(new java.io.FileInputStream(mFile), java.nio.charset.StandardCharsets.UTF_8)) {
            char[] buffer = new char[8192];
            int count;
            while (text.length() < MAX_TEXT && (count = in.read(buffer)) > 0) text.append(buffer, 0, count);
        } catch (java.io.IOException e) {
            mText.setText(R.string.claudedroid_files_missing);
            return;
        }
        boolean cut = text.length() >= MAX_TEXT;
        if (cut) text.append("\n\n").append(getString(R.string.claudedroid_files_cut));
        if (mFile.getName().toLowerCase(java.util.Locale.ROOT).matches(".*\\.(md|markdown)")) {
            File folder = mFile.getParentFile();
            mText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            mText.setMovementMethod(ClaudedroidFileLinks.TapMovement.get());
            ClaudedroidFileLinks.show(this, io.noties.markwon.Markwon.builder(this)
                .usePlugin(ClaudedroidFileLinks.plugin(this, () -> folder)).build(), mText, text.toString(), folder);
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
        if (mWeb != null) mWeb.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        if (mWeb != null && mWeb.canGoBack()) mWeb.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (mWeb != null) mWeb.destroy();
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

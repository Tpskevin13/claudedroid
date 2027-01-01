package com.termux.app;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.termux.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Claudedroid: the chat screen's side menu: new chat, projects, files, and the chats of every
 * project with their search. Keeping a chat pressed shows what can be done with it.
 */
final class ClaudedroidChatMenu extends ClaudedroidChatPart {

    private final androidx.drawerlayout.widget.DrawerLayout mDrawer;
    private final LinearLayout mDrawerTop, mDrawerChats, mDrawerBottom;
    private final EditText mDrawerSearch;
    /** The menu itself: in the drawer or, on a wide screen, in the box at the side. */
    private final View mMenu;
    private final ViewGroup mSideBox;
    private boolean mSide;
    private final android.widget.ScrollView mScroll;
    private final View mRecent;
    /** The screen is so low that the whole menu scrolls, and not only the chats. */
    private boolean mLow;
    private final TextView mProjectFilter, mDateFilter;

    ClaudedroidChatMenu(ClaudedroidChatActivity activity, ClaudedroidChat chat) {
        super(activity, chat);
        mDrawer = mActivity.findViewById(R.id.claudedroid_chat_drawer);
        mMenu = mActivity.findViewById(R.id.claudedroid_drawer);
        mSideBox = mActivity.findViewById(R.id.claudedroid_chat_side);
        mDrawerTop = mActivity.findViewById(R.id.claudedroid_drawer_top);
        mDrawerChats = mActivity.findViewById(R.id.claudedroid_drawer_chats);
        mDrawerBottom = mActivity.findViewById(R.id.claudedroid_drawer_bottom);
        mScroll = mActivity.findViewById(R.id.claudedroid_drawer_scroll);
        mRecent = mActivity.findViewById(R.id.claudedroid_drawer_recent);
        mDrawerSearch = mActivity.findViewById(R.id.claudedroid_drawer_search);
        mDrawerSearch.setCompoundDrawablesRelative(small(R.drawable.claudedroid_ic_search, R.attr.cdTextSecondary), null, null, null);
        mActivity.findViewById(R.id.claudedroid_chat_menu).setOnClickListener(v -> {
            mActivity.hideKeyboard();
            if (mSide) {
                mActivity.getPreferences(Context.MODE_PRIVATE).edit().putBoolean(KEY_SIDE_HIDDEN, isOpen()).apply();
                mActivity.fitWidth();
                return;
            }
            fill();
            scrollToChats();
            mDrawer.openDrawer(androidx.core.view.GravityCompat.START);
        });
        mDrawerSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable text) {
                showDrawerParts();
                // Each search reads the saved chats: wait until typing pauses.
                mDrawerChats.removeCallbacks(mFillChats);
                mDrawerChats.postDelayed(mFillChats, 200);
            }
        });
        mDrawerSearch.setOnFocusChangeListener((v, focused) -> showDrawerParts());
        android.widget.ImageButton endSearch = mActivity.findViewById(R.id.claudedroid_drawer_search_end);
        endSearch.setImageDrawable(small(R.drawable.claudedroid_ic_close, R.attr.cdTextSecondary));
        endSearch.setOnClickListener(v -> endSearch());
        mDrawer.addDrawerListener(new androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerStateChanged(int state) {
                // Opened with a swipe: up to date before it shows.
                if (state == androidx.drawerlayout.widget.DrawerLayout.STATE_DRAGGING && !isOpen()) {
                    mActivity.hideKeyboard();
                    fill();
                    scrollToChats();
                }
            }

            @Override
            public void onDrawerClosed(View drawer) {
                endSearch();
                mArchivedChats = false;
                mChatWithButtons = null;
            }
        });
        LinearLayout filters = mActivity.findViewById(R.id.claudedroid_drawer_filters);
        mProjectFilter = filterButton(filters, this::chooseProjectFilter);
        mDateFilter = filterButton(filters, this::chooseDateFilter);
        updateFilters();
    }

    // ---------------------------------------------------------------- over the chat, or next to it

    /** From this width on (a tablet, or the phone on its side) the menu has its own place. */
    private static final int WIDE_DP = 680;
    private static final int WIDTH_DP = 300;
    /** Below this height the actions and the settings would leave no room for the chats. */
    private static final int LOW_DP = 560;
    private static final String KEY_SIDE_HIDDEN = "side_hidden";

    /** Puts the menu where the screen's size says, and returns how much of its width the menu takes from the chat. */
    int place(int screenWidth, int screenHeight) {
        boolean low = screenHeight < LOW_DP, turned = low != mLow;
        if (turned) {
            mLow = low;
            LinearLayout menu = (LinearLayout) mMenu, rows = mActivity.findViewById(R.id.claudedroid_drawer_rows);
            for (View part : new View[]{mDrawerTop, mDrawerBottom, mRecent}) ((ViewGroup) part.getParent()).removeView(part);
            if (low) {
                rows.addView(mDrawerTop, 0);
                rows.addView(mDrawerBottom, 1);
                rows.addView(mRecent, 2);
            } else {
                menu.addView(mDrawerTop, menu.indexOfChild(mScroll));
                menu.addView(mRecent, menu.indexOfChild(mScroll));
                menu.addView(mDrawerBottom);
            }
            showDrawerParts();
        }
        boolean side = screenWidth >= WIDE_DP;
        if (side != mSide) {
            if (side) mDrawer.closeDrawer(androidx.core.view.GravityCompat.START, false); // or the chat stays under its shadow
            mSide = side;
            ((ViewGroup) mMenu.getParent()).removeView(mMenu);
            if (side) {
                mSideBox.addView(mMenu, new android.widget.FrameLayout.LayoutParams(dp(WIDTH_DP), ViewGroup.LayoutParams.MATCH_PARENT));
                mMenu.setVisibility(View.VISIBLE); // the drawer hides it while it is closed, from TalkBack too
                mMenu.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            } else {
                androidx.drawerlayout.widget.DrawerLayout.LayoutParams params =
                    new androidx.drawerlayout.widget.DrawerLayout.LayoutParams(dp(WIDTH_DP), ViewGroup.LayoutParams.MATCH_PARENT);
                params.gravity = androidx.core.view.GravityCompat.START;
                mDrawer.addView(mMenu, params);
                endSearch();
                mArchivedChats = false;
            }
        }
        boolean shown = side && !mActivity.getPreferences(Context.MODE_PRIVATE).getBoolean(KEY_SIDE_HIDDEN, false);
        boolean appears = shown && mSideBox.getVisibility() != View.VISIBLE;
        mSideBox.setVisibility(shown ? View.VISIBLE : View.GONE);
        if (appears) fill();
        if (appears || turned) scrollToChats();
        return shown ? dp(WIDTH_DP) : 0;
    }

    /** On a low screen the chats go first: the rest of the menu is just above, and its last row (the settings) is in sight. */
    private void scrollToChats() {
        mScroll.post(() -> {
            View last = mDrawerBottom.getChildAt(mDrawerBottom.getChildCount() - 1);
            mScroll.scrollTo(0, mLow && mRecent.getVisibility() == View.VISIBLE && last != null ? mDrawerBottom.getTop() + last.getTop() : 0);
        });
    }

    /** Next to the chat it is always seen: what changes in the chat changes in it. */
    void update() {
        if (mSide && isOpen()) fill();
    }

    private boolean isSearchingChats() {
        return mDrawerSearch.hasFocus() || mDrawerSearch.length() > 0 || mFilter.isOn();
    }

    // ---------------------------------------------------------------- filters of the search

    /** Which chats the search looks in. */
    static final class Filter {
        /** How far back, in days. */
        static final int[] DAYS = {0, 7, 30, 365};

        /** A project's id, or null: all of them. */
        @Nullable String projectId;
        /** Only the ones with a message in the last days, or 0: all of them. */
        int days;

        boolean isOn() {
            return projectId != null || days > 0;
        }

        boolean accepts(ClaudedroidChats.Saved chat, long now) {
            return (projectId == null || projectId.equals(chat.projectId))
                && (days == 0 || chat.date >= now - java.util.concurrent.TimeUnit.DAYS.toMillis(days));
        }
    }

    private final Filter mFilter = new Filter();

    private TextView filterButton(LinearLayout filters, Runnable action) {
        TextView button = newText(13, R.attr.cdTextSecondary);
        button.setSingleLine(true);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setMinHeight(dp(40));
        button.setBackgroundResource(R.drawable.claudedroid_drawer_row); // before the padding: its inset would replace it
        button.setPadding(dp(12), 0, dp(8), 0);
        button.setOnClickListener(v -> action.run());
        filters.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return button;
    }

    /** What each filter is set to, in orange when it leaves chats out. */
    private void updateFilters() {
        String project = getString(R.string.claudedroid_filter_projects);
        for (ClaudedroidProjects.Project one : ClaudedroidProjects.list(mActivity)) if (one.id.equals(mFilter.projectId)) project = one.name;
        showFilter(mProjectFilter, project, mFilter.projectId != null);
        showFilter(mDateFilter, dateName(mFilter.days), mFilter.days > 0);
    }

    private void showFilter(TextView button, String text, boolean on) {
        button.setText(text);
        button.setTextColor(on ? ClaudedroidTheme.accent(mActivity) : ClaudedroidTheme.color(mActivity, R.attr.cdTextSecondary));
        ClaudedroidViews.chevron(button, on ? 0 : R.attr.cdTextSecondary);
    }

    private String dateName(int days) {
        return getString(days == 0 ? R.string.claudedroid_filter_always : days == 7 ? R.string.claudedroid_filter_week
            : days == 30 ? R.string.claudedroid_filter_month : R.string.claudedroid_filter_year);
    }

    private void chooseProjectFilter() {
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_filter_project_title))
            .option(getString(R.string.claudedroid_filter_projects), null, mFilter.projectId == null, () -> filterBy(null, mFilter.days));
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mActivity))
            sheet.option(project.name, null, project.id.equals(mFilter.projectId), () -> filterBy(project.id, mFilter.days));
        sheet.show();
    }

    private void chooseDateFilter() {
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_filter_date_title));
        for (int days : Filter.DAYS) sheet.option(dateName(days), null, days == mFilter.days, () -> filterBy(mFilter.projectId, days));
        sheet.show();
    }

    private void filterBy(@Nullable String projectId, int days) {
        mFilter.projectId = projectId;
        mFilter.days = days;
        updateFilters();
        showDrawerParts();
        fillChats();
    }

    /** While searching the whole menu is for the chats: with the keyboard open there is no room for more. */
    private void showDrawerParts() {
        boolean searching = isSearchingChats();
        int others = searching ? View.GONE : View.VISIBLE;
        mDrawerTop.setVisibility(others);
        mDrawerBottom.setVisibility(others);
        mActivity.findViewById(R.id.claudedroid_drawer_line).setVisibility(mLow ? View.GONE : others);
        mRecent.setVisibility(searching || mArchivedChats ? View.GONE : View.VISIBLE);
        mActivity.findViewById(R.id.claudedroid_drawer_search_end).setVisibility(searching ? View.VISIBLE : View.GONE);
        mActivity.findViewById(R.id.claudedroid_drawer_filters).setVisibility(searching ? View.VISIBLE : View.GONE);
    }

    /** From the search back to the whole menu. */
    private void endSearch() {
        mFilter.projectId = null;
        mFilter.days = 0;
        updateFilters();
        mDrawerSearch.setText("");
        mDrawerSearch.clearFocus();
        ((android.view.inputmethod.InputMethodManager) mActivity.getSystemService(Context.INPUT_METHOD_SERVICE))
            .hideSoftInputFromWindow(mDrawerSearch.getWindowToken(), 0);
    }

    void close() {
        if (mSide) {
            mChatWithButtons = null;
            return;
        }
        mDrawer.closeDrawer(androidx.core.view.GravityCompat.START);
    }

    /** The menu's rows: actions on top, the chats, then terminal and settings with the account. */
    void fill() {
        mDrawerTop.removeAllViews();
        if (mArchivedChats) {
            View back = drawerRow(R.drawable.claudedroid_ic_back, getString(R.string.claudedroid_archived), null, () -> showArchivedChats(false));
            back.setContentDescription(getString(R.string.claudedroid_archived_back));
            mDrawerTop.addView(back);
        } else {
            fillDrawerActions();
        }
        mDrawerSearch.setHint(mArchivedChats ? R.string.claudedroid_archived_search : R.string.claudedroid_history_search);
        fillDrawerBottom();
        showDrawerParts();
        fillChats();
    }

    private void fillDrawerActions() {
        mDrawerTop.addView(drawerRow(R.drawable.claudedroid_ic_new_chat, getString(R.string.claudedroid_chat_new), null, () -> {
            close();
            mActivity.confirmNewChat();
        }));
        mDrawerTop.addView(drawerRow(R.drawable.claudedroid_ic_folder, getString(R.string.claudedroid_drawer_projects), null, () -> {
            close();
            mActivity.chooseProject();
        }));
        mDrawerTop.addView(drawerRow(R.drawable.claudedroid_ic_file, getString(R.string.claudedroid_files_title), null, () -> {
            close();
            ClaudedroidFiles.show(mActivity, mChat.getProject().getDirectory());
        }));
        mDrawerTop.addView(drawerRow(R.drawable.claudedroid_ic_globe, getString(R.string.claudedroid_preview_title), null, () -> {
            close();
            ClaudedroidWebActivity.choose(mActivity, mChat.getProject().getDirectory());
        }));
        List<ClaudedroidChats.Star> stars = mChat.getStarred();
        if (!stars.isEmpty()) {
            LinearLayout starred = (LinearLayout) drawerRow(R.drawable.claudedroid_ic_star, getString(R.string.claudedroid_starred), null, () -> {
                close();
                showStarred();
            });
            addCount(starred, stars.size());
            mDrawerTop.addView(starred);
        }
        if (!mChat.getItems().isEmpty())
            mDrawerTop.addView(drawerRow(R.drawable.claudedroid_ic_share, getString(R.string.claudedroid_export_current), null, () -> {
                close();
                mActivity.shareChat(mChat.exportCurrent(), mChat.getTitle());
            }));
        LinearLayout archived = (LinearLayout) drawerRow(R.drawable.claudedroid_ic_archive, getString(R.string.claudedroid_archived), null,
            () -> showArchivedChats(true));
        int count = mChat.countArchived();
        if (count > 0) addCount(archived, count);
        mDrawerTop.addView(archived);
        int trashed = mChat.countTrash();
        if (trashed > 0) {
            LinearLayout trash = (LinearLayout) drawerRow(R.drawable.claudedroid_ic_delete, getString(R.string.claudedroid_trash), null, this::showTrash);
            addCount(trash, trashed);
            mDrawerTop.addView(trash);
        }
    }

    /** The trash: deleted chats, to recover or remove for good. It empties itself at 30 days. */
    private void showTrash() {
        List<ClaudedroidChats.Saved> chats = mChat.getTrashChats();
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_trash));
        if (chats.size() > 6) sheet.search(getString(R.string.claudedroid_history_search));
        for (ClaudedroidChats.Saved chat : chats) {
            String title = chat.title.isEmpty() ? getString(R.string.claudedroid_history_untitled) : chat.title;
            sheet.option(title, getString(R.string.claudedroid_trash_deleted, ClaudedroidLocale.date(mActivity, "dMMM", chat.deleted)),
                false, () -> trashOptions(chat)).icon(R.drawable.claudedroid_ic_delete).searchText(title);
        }
        sheet.option(getString(R.string.claudedroid_trash_empty), null, false, this::confirmEmptyTrash).icon(R.drawable.claudedroid_ic_delete);
        sheet.show();
    }

    private void trashOptions(ClaudedroidChats.Saved chat) {
        new ClaudedroidSheet(mActivity, chat.title.isEmpty() ? getString(R.string.claudedroid_history_untitled) : chat.title)
            .option(getString(R.string.claudedroid_trash_restore), null, false, () -> {
                boolean done = mChat.restoreFromTrash(chat);
                Toast.makeText(mActivity, done ? R.string.claudedroid_trash_restored : R.string.claudedroid_history_unreadable, Toast.LENGTH_SHORT).show();
                fill();
            }).icon(R.drawable.claudedroid_ic_update)
            .option(getString(R.string.claudedroid_trash_forever), null, false, () ->
                new AlertDialog.Builder(mActivity).setMessage(R.string.claudedroid_trash_forever_confirm)
                    .setPositiveButton(R.string.claudedroid_history_delete, (d, w) -> {
                        mChat.deleteForever(chat);
                        Toast.makeText(mActivity, R.string.claudedroid_trash_deleted_toast, Toast.LENGTH_SHORT).show();
                        fill();
                        if (mChat.countTrash() > 0) showTrash();
                    }).setNegativeButton(R.string.claudedroid_chat_cancel, null).show())
            .icon(R.drawable.claudedroid_ic_delete)
            .show();
    }

    private void confirmEmptyTrash() {
        new AlertDialog.Builder(mActivity).setMessage(R.string.claudedroid_trash_empty_confirm)
            .setPositiveButton(R.string.claudedroid_trash_empty, (d, w) -> {
                mChat.emptyTrash();
                Toast.makeText(mActivity, R.string.claudedroid_trash_deleted_toast, Toast.LENGTH_SHORT).show();
                fill();
            }).setNegativeButton(R.string.claudedroid_chat_cancel, null).show();
    }

    private void addCount(LinearLayout row, int count) {
        TextView number = newText(14, R.attr.cdTextSecondary);
        number.setText(String.valueOf(count));
        row.addView(number, wrap());
    }

    /** The messages with a star, of every chat: a tap opens the chat at it. */
    private void showStarred() {
        List<ClaudedroidChats.Star> stars = mChat.getStarred();
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, getString(R.string.claudedroid_starred));
        if (stars.size() > 6) sheet.search(getString(R.string.claudedroid_starred_search));
        for (ClaudedroidChats.Star star : stars) {
            String text = ClaudedroidText.plain(star.text).trim().replaceAll("\\s+", " ");
            String title = star.chat.title.isEmpty() ? getString(R.string.claudedroid_history_untitled) : star.chat.title;
            sheet.option(text.length() > 140 ? text.substring(0, text.offsetByCodePoints(0, text.codePointCount(0, 140))) + "…" : text,
                (star.mine ? getString(R.string.claudedroid_talkback_you) : "Claude") + " · " + title, false, () -> openStarred(star))
                .searchText(text + " " + title);
        }
        sheet.show();
    }

    private void openStarred(ClaudedroidChats.Star star) {
        if (!openChat(star.chat, "")) return;
        ClaudedroidChat.Item item = ClaudedroidChat.get(mActivity).findStarred(star.at);
        if (item != null) mActivity.mMessages.reveal(item);
    }

    private void fillDrawerBottom() {
        mDrawerBottom.removeAllViews();
        mDrawerBottom.addView(drawerRow(R.drawable.claudedroid_ic_terminal, getString(R.string.claudedroid_chat_terminal), null, () -> {
            close();
            mActivity.openTerminal();
        }));
        org.json.JSONObject account = ClaudedroidSettingsActivity.cachedAccount(mActivity);
        String email = account != null && account.optBoolean("loggedIn")
            ? ClaudedroidSettingsActivity.field(account, "email") : "";
        View settings = drawerRow(R.drawable.claudedroid_ic_settings, getString(R.string.claudedroid_settings_title),
            email.isEmpty() ? null : email, () -> {
                close();
                mActivity.openSettings();
            });
        if (!email.isEmpty()) {
            // The account's initial instead of the gear, as in Settings.
            TextView avatar = new TextView(mActivity);
            avatar.setText(email.substring(0, 1).toUpperCase(java.util.Locale.ROOT));
            avatar.setTextColor(ClaudedroidTheme.color(mActivity, R.attr.cdText)); // the circle is a soft one
            avatar.setTypeface(Typeface.DEFAULT_BOLD);
            avatar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackgroundResource(R.drawable.claudedroid_icon_circle);
            avatar.getBackground().mutate().setTint(ClaudedroidTheme.accent(mActivity));
            LinearLayout row = (LinearLayout) settings;
            View icon = row.getChildAt(0);
            row.removeViewAt(0);
            row.addView(avatar, 0, icon.getLayoutParams());
        }
        mDrawerBottom.addView(settings);
    }

    /** The archived chats take the menu's place, or leave it. */
    private void showArchivedChats(boolean archived) {
        mArchivedChats = archived;
        mChatWithButtons = null;
        fill();
        scrollToChats();
    }

    /** Projects whose whole list of chats the menu shows (the others show the newest few). */
    private final java.util.Set<String> mExpandedProjects = new java.util.HashSet<>();
    private static final int DRAWER_CHATS = 5;
    private final Runnable mFillChats = this::fillChats;
    /** The menu has the archived chats instead of the others. */
    private boolean mArchivedChats;
    /** The chat of the menu that was kept pressed, with its buttons under it: its file. */
    @Nullable private java.io.File mChatWithButtons;

    /** A project in the side menu, with its chats and when a message was last sent in one. */
    private static final class ChatGroup {
        final ClaudedroidProjects.Project project;
        final List<View> rows;
        final long date;

        ChatGroup(ClaudedroidProjects.Project project, List<View> rows, long date) {
            this.project = project;
            this.rows = rows;
            this.date = date;
        }
    }

    /**
     * The chats of every project, grouped, filtered by the search box. Groups go by the last
     * message sent, and so do the chats the user did not move: opening one does not move it.
     */
    private void fillChats() {
        mDoings = ClaudedroidChat.doings();
        mDrawerChats.removeAllViews();
        String query = ClaudedroidText.fold(ClaudedroidText.searchable(mDrawerSearch.getText().toString()));
        String current = mChat.getProject().id;
        List<ChatGroup> groups = new ArrayList<>();
        List<ClaudedroidChats.Saved> pinned = new ArrayList<>();
        boolean searching = !query.isEmpty() || mFilter.isOn();
        long now = System.currentTimeMillis();
        boolean apart = !searching && !mArchivedChats; // the pinned ones, above every project
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mActivity)) {
            List<ClaudedroidChats.Saved> chats = mChat.getChats(project.id, mArchivedChats);
            if (searching && !mArchivedChats) chats.addAll(mChat.getChats(project.id, true)); // the search finds them all
            List<View> rows = new ArrayList<>();
            long newest = 0;
            int before = pinned.size();
            for (ClaudedroidChats.Saved chat : chats) {
                if (apart && chat.pinned) {
                    pinned.add(chat);
                    continue;
                }
                if (!mFilter.accepts(chat, now) || !query.isEmpty() && !chat.contains(query)) continue;
                newest = Math.max(newest, chat.date);
                rows.add(chatRow(chat, query, !searching));
            }
            // The open project without chats goes first: it is new.
            boolean isNew = rows.isEmpty() && apart && pinned.size() == before && project.id.equals(current);
            if (!rows.isEmpty() || isNew) groups.add(new ChatGroup(project, rows, isNew ? Long.MAX_VALUE : newest));
        }
        java.util.Collections.sort(groups, (a, b) -> Long.compare(b.date, a.date));

        if (!pinned.isEmpty()) {
            java.util.Collections.sort(pinned, ClaudedroidChats.BY_ORDER);
            addHeader(getString(R.string.claudedroid_pinned));
            for (ClaudedroidChats.Saved chat : pinned) mDrawerChats.addView(chatRow(chat, query, true));
        }
        for (ChatGroup group : groups) {
            ClaudedroidProjects.Project project = group.project;
            List<View> rows = group.rows;

            addHeader(project.isGeneral() ? getString(R.string.claudedroid_project_general) : project.name);
            if (rows.isEmpty()) {
                TextView empty = newText(14, R.attr.cdTextSecondary);
                empty.setText(R.string.claudedroid_history_empty);
                empty.setPadding(dp(20), dp(4), dp(20), dp(8));
                mDrawerChats.addView(empty);
                continue;
            }
            boolean all = searching || mExpandedProjects.contains(project.id) || rows.size() <= DRAWER_CHATS + 1;
            for (int i = 0; i < rows.size(); i++)
                if (all || i < DRAWER_CHATS || rows.get(i).isSelected()) mDrawerChats.addView(rows.get(i)); // the one in use is always there
            if (!searching && rows.size() > DRAWER_CHATS + 1) {
                boolean expanded = mExpandedProjects.contains(project.id);
                View more = drawerRow(0, expanded ? getString(R.string.claudedroid_drawer_less)
                    : getString(R.string.claudedroid_drawer_more, rows.size() - DRAWER_CHATS), null, () -> {
                    if (!mExpandedProjects.remove(project.id)) mExpandedProjects.add(project.id);
                    fillChats();
                });
                ((TextView) more.findViewWithTag("title")).setTextColor(ClaudedroidTheme.accent(mActivity));
                mDrawerChats.addView(more);
            }
        }
        if (mDrawerChats.getChildCount() == 0) {
            TextView empty = newText(14, R.attr.cdTextSecondary);
            empty.setText(searching ? R.string.claudedroid_drawer_no_results
                : mArchivedChats ? R.string.claudedroid_archived_empty : R.string.claudedroid_history_empty);
            empty.setPadding(dp(20), dp(8), dp(20), dp(8));
            mDrawerChats.addView(empty);
        }
    }

    /** What the chats were doing when the list was filled. */
    private String mDoings = "";

    /** Claude started, ended or asked something in a chat, maybe not the one on screen. */
    void onDoingChanged() {
        if (!isOpen() || mDoings.equals(ClaudedroidChat.doings())) return;
        if (mSide) fill(); // sharing the chat comes with its first message
        else fillChats();
    }

    private void addHeader(String title) {
        TextView header = newText(12, R.attr.cdTextSecondary);
        header.setText(title);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setAllCaps(true);
        ClaudedroidViews.heading(header);
        header.setPadding(dp(20), dp(mDrawerChats.getChildCount() == 0 ? 6 : 16), dp(20), dp(4));
        mDrawerChats.addView(header);
    }

    /**
     * A chat of the menu: a tap opens it, and a long press shows what can be done with it.
     *
     * @param withOthers the rest of its list is on screen too: it can be moved
     */
    private View chatRow(ClaudedroidChats.Saved chat, String query, boolean withOthers) {
        CharSequence text = excerpt(chat.original, query);
        if (chat.archived && !mArchivedChats) { // found among the others
            android.text.SpannableStringBuilder where = new android.text.SpannableStringBuilder(getString(R.string.claudedroid_archived_one));
            text = text == null ? where : where.append(" · ").append(text);
        }
        if (chat.pinned && text == null) text = projectName(chat.projectId); // it is not under its project
        ClaudedroidChat.Doing doing = ClaudedroidChat.doing(chat);
        if (doing != ClaudedroidChat.Doing.NOTHING) {
            android.text.SpannableStringBuilder now = new android.text.SpannableStringBuilder(getString(doing == ClaudedroidChat.Doing.WAITING
                ? R.string.claudedroid_doing_waiting : R.string.claudedroid_doing_working));
            now.setSpan(new android.text.style.ForegroundColorSpan(ClaudedroidTheme.accent(mActivity)), 0, now.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text = text == null ? now : now.append(" · ").append(text);
        }
        boolean buttons = chat.file.equals(mChatWithButtons);
        View row = drawerRow(0, chat.title.isEmpty() ? getString(R.string.claudedroid_history_untitled) : chat.title, text,
            () -> openChat(chat, query.isEmpty() ? "" : mDrawerSearch.getText().toString().trim()));
        row.setOnLongClickListener(v -> {
            mChatWithButtons = buttons ? null : chat.file;
            fillChats();
            return true;
        });
        row.setSelected(buttons || mChat.isOpen(chat));
        if (!buttons) return row;
        LinearLayout both = new LinearLayout(mActivity);
        both.setOrientation(LinearLayout.VERTICAL);
        both.setBackground(row.getBackground());
        both.setPadding(0, 0, 0, 0);
        both.setSelected(true);
        LinearLayout.LayoutParams apart = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        apart.setMargins(0, dp(4), 0, dp(4)); // the open chat, highlighted too, can be next to it
        both.setLayoutParams(apart);
        row.setBackground(null);
        both.addView(row);
        both.addView(chatButtons(chat, withOthers));
        both.post(() -> both.requestRectangleOnScreen(new android.graphics.Rect(0, 0, both.getWidth(), both.getHeight())));
        return both;
    }

    /** Null for the general one, or when it is not there any more. */
    @Nullable
    private String projectName(String projectId) {
        for (ClaudedroidProjects.Project project : ClaudedroidProjects.list(mActivity))
            if (project.id.equals(projectId)) return project.isGeneral() ? null : project.name;
        return null;
    }

    /** @param withOthers the rest of its list is on screen too: it can be moved. */
    private View chatButtons(ClaudedroidChats.Saved chat, boolean withOthers) {
        LinearLayout buttons = new LinearLayout(mActivity);
        buttons.setPadding(dp(12), 0, dp(12), dp(4));
        if (withOthers) {
            List<ClaudedroidChats.Saved> chats = mChat.getNeighbors(chat);
            int place = ClaudedroidChats.placeOf(chat, chats);
            chatButton(buttons, R.drawable.claudedroid_ic_up, R.string.claudedroid_chat_up, place > 0, () -> moveChat(chat, true));
            chatButton(buttons, R.drawable.claudedroid_ic_down, R.string.claudedroid_chat_down, place < chats.size() - 1, () -> moveChat(chat, false));
        }
        chatButton(buttons, R.drawable.claudedroid_ic_archive, chat.archived ? R.string.claudedroid_unarchive : R.string.claudedroid_archive,
            true, () -> archiveChat(chat));
        chatButton(buttons, R.drawable.claudedroid_ic_delete, R.string.claudedroid_history_delete, true, () -> deleteChat(chat));
        chatButton(buttons, R.drawable.claudedroid_ic_more, R.string.claudedroid_chat_more, true, () -> moreChatOptions(chat));
        return buttons;
    }

    private void chatButton(LinearLayout buttons, int icon, int text, boolean enabled, Runnable action) {
        TextView button = newText(11, R.attr.cdText);
        button.setText(text);
        button.setSingleLine(true);
        button.setGravity(Gravity.CENTER);
        button.setCompoundDrawablesRelative(null, small(icon, R.attr.cdText), null, null);
        button.setCompoundDrawablePadding(dp(4));
        button.setPadding(dp(4), dp(8), dp(4), dp(8));
        TypedValue ripple = new TypedValue();
        mActivity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        button.setBackgroundResource(ripple.resourceId);
        button.setOnClickListener(v -> action.run());
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1 : 0.35f);
        buttons.addView(button, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    private void moveChat(ClaudedroidChats.Saved chat, boolean up) {
        mChat.move(chat, up);
        // Past the few the menu shows, the others are shown too.
        if (!chat.pinned && ClaudedroidChats.placeOf(chat, mChat.getNeighbors(chat)) >= DRAWER_CHATS) mExpandedProjects.add(chat.projectId);
        fillChats();
    }

    private void archiveChat(ClaudedroidChats.Saved chat) {
        if (isAnswering(chat)) return;
        Runnable change = () -> {
            boolean done = mChat.setArchived(chat, !chat.archived);
            mChatWithButtons = null;
            Toast.makeText(mActivity, !done ? R.string.claudedroid_history_unreadable
                : chat.archived ? R.string.claudedroid_unarchived : R.string.claudedroid_archived_now, Toast.LENGTH_SHORT).show();
            fill(); // with the number of archived ones
        };
        ClaudedroidChatActivity.confirmTasksEnd(mActivity, !chat.archived && ClaudedroidChat.doing(chat) != ClaudedroidChat.Doing.NOTHING, change);
    }

    private void deleteChat(ClaudedroidChats.Saved chat) {
        if (isAnswering(chat)) return;
        new AlertDialog.Builder(mActivity)
            .setMessage(getString(R.string.claudedroid_history_delete_confirm)
                + (ClaudedroidChat.doing(chat) != ClaudedroidChat.Doing.NOTHING ? "\n\n" + getString(R.string.claudedroid_tasks_end) : ""))
            .setPositiveButton(R.string.claudedroid_history_delete, (d, w) -> {
                if (isAnswering(chat)) return; // since the question
                boolean wasOpen = mChat.isOpen(chat);
                boolean done = mChat.delete(chat);
                mChatWithButtons = null;
                fill();
                if (done && mChat.canUndoDelete()) offerUndo(wasOpen);
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    private static final long UNDO_MS = 6000;
    @Nullable private View mUndo;

    /** A few seconds to take back a deleted chat, without looking for it in the trash. */
    private void offerUndo(boolean wasOpen) {
        hideUndo();
        LinearLayout bar = new LinearLayout(mActivity);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(20), dp(4), dp(8), dp(4));
        bar.setElevation(dp(8));
        bar.setClickable(true); // a tap beside the button is not for what is under it
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(ClaudedroidTheme.color(mActivity, R.attr.cdSurface));
        shape.setStroke(dp(1), ClaudedroidTheme.color(mActivity, R.attr.cdTrack));
        shape.setCornerRadius(dp(16));
        bar.setBackground(shape);
        TextView text = newText(15, R.attr.cdText);
        text.setText(R.string.claudedroid_deleted_to_trash);
        bar.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        android.widget.Button undo = ClaudedroidViews.newButton(mActivity, R.string.claudedroid_undo, R.color.claudedroid_orange);
        undo.setOnClickListener(v -> {
            hideUndo();
            ClaudedroidChats.Saved chat = mChat.undoDelete();
            if (chat == null) Toast.makeText(mActivity, R.string.claudedroid_history_unreadable, Toast.LENGTH_SHORT).show();
            else if (wasOpen && mChat.getItems().isEmpty()) mChat.openChat(chat); // it was on screen: back there
            fill();
        });
        bar.addView(undo, wrap());
        android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        params.setMargins(dp(12), 0, dp(12), dp(16));
        mActivity.<ViewGroup>findViewById(android.R.id.content).addView(bar, params);
        mUndo = bar;
        bar.announceForAccessibility(text.getText());
        bar.postDelayed(() -> { if (mUndo == bar) hideUndo(); }, UNDO_MS);
    }

    private void hideUndo() {
        if (mUndo != null) ((ViewGroup) mUndo.getParent()).removeView(mUndo);
        mUndo = null;
    }

    /** Claude is answering in this chat: it cannot be archived or deleted (a message says so). */
    private boolean isAnswering(ClaudedroidChats.Saved chat) {
        if (!ClaudedroidChat.isAnswering(chat)) return false;
        Toast.makeText(mActivity, R.string.claudedroid_chat_answering, Toast.LENGTH_LONG).show();
        return true;
    }

    private void moreChatOptions(ClaudedroidChats.Saved chat) {
        ClaudedroidSheet sheet = new ClaudedroidSheet(mActivity, chat.title);
        if (!chat.archived)
            sheet.option(getString(chat.pinned ? R.string.claudedroid_unpin : R.string.claudedroid_pin),
                chat.pinned ? null : getString(R.string.claudedroid_pin_text), false, () -> {
                    mChat.setPinned(chat, !chat.pinned);
                    mChatWithButtons = null;
                    fillChats();
                }).icon(R.drawable.claudedroid_ic_pin);
        sheet
            .option(getString(R.string.claudedroid_history_rename), null, false, () -> renameChat(chat))
            .icon(R.drawable.claudedroid_ic_edit);
        if (ClaudedroidShortcuts.isAvailable(mActivity))
            sheet.option(getString(R.string.claudedroid_shortcut_chat), getString(R.string.claudedroid_shortcut_chat_text), false,
                () -> ClaudedroidShortcuts.add(mActivity, chat)).icon(R.drawable.claudedroid_ic_tile);
        sheet
            .option(getString(R.string.claudedroid_export), getString(R.string.claudedroid_export_text), false,
                () -> mActivity.shareChat(mChat.export(chat), chat.title))
            .icon(R.drawable.claudedroid_ic_share)
            .show();
    }

    /**
     * Opens a chat of any project. False when it cannot be done (a message says why).
     *
     * @param words looked for in the list: the chat opens where it has them.
     */
    private boolean openChat(ClaudedroidChats.Saved chat, String words) {
        close();
        if (!mChat.isOpen(chat)) {
            if (ClaudedroidChatActivity.waitsForCopy(mActivity)) return false;
            if (mChat.openChat(chat) != null) {
                Toast.makeText(mActivity, R.string.claudedroid_history_unreadable, Toast.LENGTH_LONG).show();
                return false;
            }
        }
        if (!words.isEmpty()) mActivity.mSearch.open(words);
        return true;
    }

    /**
     * Search results: the words around the first match, the match in bold orange, or null
     * without a search.
     */
    @Nullable
    private CharSequence excerpt(String written, String query) {
        if (query.isEmpty()) return null;
        String text = ClaudedroidText.searchable(written);
        int at = ClaudedroidText.indexOf(text, query);
        if (at < 0) return null; // only in the title
        int start = Math.max(0, at - 24);
        int space = text.indexOf(' ', start);
        if (start > 0 && space >= 0 && space < at) start = space + 1; // from a whole word
        int end = Math.min(text.length(), at + query.length() + 80);
        android.text.SpannableStringBuilder excerpt = new android.text.SpannableStringBuilder();
        if (start > 0) excerpt.append("…");
        int matchStart = excerpt.length() + at - start;
        excerpt.append(text, start, end);
        int matchEnd = matchStart + query.length();
        excerpt.setSpan(new android.text.style.ForegroundColorSpan(ClaudedroidTheme.accent(mActivity)),
            matchStart, matchEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        excerpt.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), matchStart, matchEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return excerpt;
    }

    /** A menu row: an icon (0: none, for chats), a title and an optional second line. */
    private View drawerRow(int icon, String title, @Nullable CharSequence text, Runnable action) {
        LinearLayout row = new LinearLayout(mActivity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));
        row.setBackgroundResource(R.drawable.claudedroid_drawer_row); // before the padding: its inset would replace it
        row.setPadding(dp(20), dp(6), dp(20), dp(6));
        row.setOnClickListener(v -> action.run());
        if (icon != 0) {
            ImageView image = new ImageView(mActivity);
            image.setImageDrawable(ClaudedroidTheme.icon(mActivity, icon, ClaudedroidTheme.color(mActivity, R.attr.cdText)));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(22), dp(22));
            params.setMarginEnd(dp(16));
            row.addView(image, params);
        }
        LinearLayout texts = new LinearLayout(mActivity);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = newText(15, R.attr.cdText);
        titleView.setTag("title");
        titleView.setText(title);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(titleView);
        if (text != null) {
            TextView textView = newText(12, R.attr.cdTextSecondary);
            textView.setText(text);
            textView.setSingleLine(true);
            // A search excerpt starts near the match; paths keep both ends.
            textView.setEllipsize(text instanceof android.text.Spanned ? android.text.TextUtils.TruncateAt.END
                : android.text.TextUtils.TruncateAt.MIDDLE);
            texts.addView(textView);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    private void renameChat(ClaudedroidChats.Saved chat) {
        android.widget.EditText name = new android.widget.EditText(mActivity);
        name.setText(chat.title);
        name.setSelectAllOnFocus(true);
        name.setSingleLine(true);
        android.widget.FrameLayout frame = new android.widget.FrameLayout(mActivity);
        frame.setPadding(dp(20), dp(8), dp(20), 0);
        frame.addView(name);
        new AlertDialog.Builder(mActivity)
            .setTitle(R.string.claudedroid_history_rename)
            .setView(frame)
            .setPositiveButton(R.string.claudedroid_history_rename_button, (d, w) -> {
                if (name.getText().toString().trim().isEmpty()) return;
                mChat.rename(chat, name.getText().toString());
                fillChats();
            })
            .setNegativeButton(R.string.claudedroid_chat_cancel, null)
            .show();
    }

    boolean isOpen() {
        return mSide ? mSideBox.getVisibility() == View.VISIBLE : mDrawer.isDrawerOpen(androidx.core.view.GravityCompat.START);
    }

    /** Back: from the search or the archived chats to the whole menu, and from there to the chat. False when it was closed. */
    boolean onBack() {
        if (!isOpen()) return false;
        if (isSearchingChats()) endSearch();
        else if (mArchivedChats) showArchivedChats(false);
        else if (mSide) return false;
        else close();
        return true;
    }
}

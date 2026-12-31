package com.termux.app;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.accounts.AuthenticatorException;
import android.accounts.OperationCanceledException;
import android.app.Activity;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;

import androidx.annotation.Nullable;
import androidx.core.util.Consumer;

import com.termux.BuildConfig;
import com.termux.R;
import com.termux.app.ClaudedroidDriveApi.DriveException;
import com.termux.app.ClaudedroidDriveApi.Entry;
import com.termux.app.ClaudedroidDriveApi.Reason;
import com.termux.shared.logger.Logger;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;

/**
 * Claudedroid: everything the app has (accounts, chats, projects, settings) kept in the user's own
 * Google Drive, to go on in another phone or after a reset. It signs in with one of the phone's
 * Google accounts through Android's AccountManager: there is no Google library, and the app never
 * sees the password. It only asks for the hidden folder Drive has for each app, so it cannot see
 * the user's files. Nothing goes through any other server.
 *
 * Two kinds of files there: the complete copies (the newest ones stay), and the sign-ins apart,
 * saved again when they change, because Claude's in an old copy no longer works. An installation
 * only replaces its own: one that is new, and empty, never pushes out the good copies of the one
 * before it.
 */
final class ClaudedroidDrive {

    private static final String LOG_TAG = "ClaudedroidDrive";
    private static final String PREFS = "claudedroid_drive";
    private static final String KEY_ACCOUNT = "account", KEY_AUTO = "auto", KEY_PROJECTS = "projects",
        KEY_SALT = "salt", KEY_ROUNDS = "rounds", KEY_MASTER = "master", KEY_DATE = "date", KEY_BYTES = "bytes",
        KEY_TOO_BIG = "too_big", KEY_CONTENT = "content", KEY_ACCOUNTS = "accounts", KEY_ERROR = "error", KEY_DETAIL = "detail",
        KEY_INSTALL = "install";
    static final String GOOGLE = "com.google";
    private static final String SCOPE = "oauth2:https://www.googleapis.com/auth/drive.appdata";

    /** When the automatic copy is made: each day on Wi-Fi, each day on any network, or never. */
    static final String WIFI = "wifi", ANY = "any", OFF = "off";
    private static final int JOB_DAILY = 1803, JOB_AGAIN = 1804;
    private static final long DAY = 24 * 60 * 60 * 1000L;

    /** Files in Drive: a complete copy, or only the sign-ins. */
    private static final String COPY = "copy", SIGN_INS = "accounts";
    /** How many copies of each installation of the app stay in Drive. */
    private static final int KEPT = 2;
    /** Shortest password for the copies. */
    static final int MIN_PASSWORD = 8;

    private static final Handler sMain = new Handler(Looper.getMainLooper());
    /** For the sign-ins: one at a time. */
    private static final ExecutorService sQueue = Executors.newSingleThreadExecutor();

    private ClaudedroidDrive() {}

    /** A complete copy in Drive. */
    static final class Copy {
        final Entry entry;
        final String install, phone, model, version;
        final long date;
        final int chats, projects;

        Copy(Entry entry) {
            this.entry = entry;
            install = install(entry);
            phone = entry.about.optString("phone");
            model = entry.about.optString("model");
            version = entry.about.optString("version");
            date = entry.about.optLong("date");
            chats = entry.about.optInt("chats");
            projects = entry.about.optInt("projects");
        }

        /** Closed with a password. */
        boolean isClosed() {
            return !keyOf(entry).isEmpty();
        }
    }

    // ---------------------------------------------------------------- the account

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isSignedIn(Context context) {
        return !account(context).isEmpty();
    }

    static String account(Context context) {
        return prefs(context).getString(KEY_ACCOUNT, "");
    }

    /** Some phones have no Google services: nobody could sign in there. */
    static boolean isAvailable(Context context) {
        for (AuthenticatorDescription type : AccountManager.get(context).getAuthenticatorTypes())
            if (GOOGLE.equals(type.type)) return true;
        return false;
    }

    /** Android's own screen to choose (or add) a Google account; it answers with KEY_ACCOUNT_NAME. */
    @SuppressWarnings("deprecation") // the one for Android 5
    static Intent chooseAccount() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
            ? AccountManager.newChooseAccountIntent(null, null, new String[]{GOOGLE}, null, null, null, null)
            : AccountManager.newChooseAccountIntent(null, null, new String[]{GOOGLE}, true, null, null, null, null);
    }

    /**
     * Asks for permission to use the account's Drive; the first time, Google shows its own screen.
     * Answers on the main thread: null when it is signed in, or what went wrong.
     */
    static void signIn(Activity activity, String account, Consumer<Throwable> done) {
        Context app = activity.getApplicationContext();
        AccountManager.get(activity).getAuthToken(new Account(account, GOOGLE), SCOPE, null, activity, future -> new Thread(() -> {
            Throwable problem = null;
            try {
                if (future.getResult().getString(AccountManager.KEY_AUTHTOKEN) == null) throw new DriveException(Reason.SIGN_IN, "No token");
                List<Entry> entries = new ClaudedroidDriveApi(tokens(app, account)).list(); // Drive answers, too
                SharedPreferences.Editor editor = prefs(app).edit().putString(KEY_ACCOUNT, account).remove(KEY_ERROR).remove(KEY_CONTENT).remove(KEY_ACCOUNTS);
                List<Copy> mine = copies(entries, install(app));
                if (mine.isEmpty()) editor.remove(KEY_DATE);
                else editor.putLong(KEY_DATE, mine.get(0).date).putLong(KEY_BYTES, mine.get(0).entry.bytes);
                editor.remove(KEY_TOO_BIG).apply();
            } catch (Exception e) {
                Logger.logStackTraceWithMessage(LOG_TAG, "Could not sign in", e);
                problem = explained(e);
            }
            Throwable result = problem;
            sMain.post(() -> done.accept(result));
        }, "claudedroid-drive-sign-in").start(), null);
    }

    /** Leaves the account on this phone. The copies stay in Drive, unless they are to be deleted. Not on the main thread. */
    static void signOut(Context context, boolean delete) throws IOException {
        if (delete) {
            ClaudedroidDriveApi api = api(context);
            for (Entry entry : api.list()) api.delete(entry.id);
        }
        String install = install(context);
        prefs(context).edit().clear().putString(KEY_INSTALL, install).apply();
        schedule(context);
    }

    private static ClaudedroidDriveApi api(Context context) {
        return new ClaudedroidDriveApi(tokens(context, account(context)));
    }

    /** The permission, from Android: without asking the user anything. */
    private static ClaudedroidDriveApi.Tokens tokens(Context context, String account) {
        AccountManager manager = AccountManager.get(context);
        return new ClaudedroidDriveApi.Tokens() {
            @Override
            public String get() throws IOException {
                try {
                    String token = manager.blockingGetAuthToken(new Account(account, GOOGLE), SCOPE, false);
                    if (token == null) throw new DriveException(Reason.SIGN_IN, "The user has to sign in again");
                    return token;
                } catch (OperationCanceledException | AuthenticatorException e) {
                    throw explained(e);
                }
            }

            @Override
            public void forget(String token) {
                manager.invalidateAuthToken(GOOGLE, token);
            }
        };
    }

    // ---------------------------------------------------------------- settings

    static String auto(Context context) {
        return prefs(context).getString(KEY_AUTO, WIFI);
    }

    static void setAuto(Context context, String when) {
        prefs(context).edit().putString(KEY_AUTO, when).apply();
        schedule(context);
    }

    /** Whether the copies have the projects' files. */
    static boolean withProjects(Context context) {
        return prefs(context).getBoolean(KEY_PROJECTS, true);
    }

    static void setWithProjects(Context context, boolean with) {
        prefs(context).edit().putBoolean(KEY_PROJECTS, with).apply();
    }

    static boolean hasPassword(Context context) {
        return prefs(context).contains(KEY_MASTER);
    }

    /** From the next copy on. Slow: not on the main thread. @param password null for none */
    static void setPassword(Context context, @Nullable String password) throws GeneralSecurityException {
        keep(context, password == null ? null : ClaudedroidVault.newKey(password));
    }

    private static void keep(Context context, @Nullable ClaudedroidVault.Key key) {
        SharedPreferences.Editor editor = prefs(context).edit().remove(KEY_CONTENT).remove(KEY_ACCOUNTS); // both again, with it
        if (key == null) editor.remove(KEY_SALT).remove(KEY_ROUNDS).remove(KEY_MASTER);
        else editor.putString(KEY_SALT, Base64.encodeToString(key.salt, Base64.NO_WRAP)).putInt(KEY_ROUNDS, key.rounds)
            .putString(KEY_MASTER, Base64.encodeToString(key.master, Base64.NO_WRAP));
        editor.apply();
    }

    @Nullable
    private static ClaudedroidVault.Key key(Context context) {
        SharedPreferences prefs = prefs(context);
        String master = prefs.getString(KEY_MASTER, null);
        return master == null ? null : new ClaudedroidVault.Key(Base64.decode(prefs.getString(KEY_SALT, ""), Base64.DEFAULT),
            prefs.getInt(KEY_ROUNDS, 1), Base64.decode(master, Base64.DEFAULT));
    }

    /** Which key a file is closed with, written next to it: some letters of its salt, which is not secret. */
    private static String keyOf(Entry entry) {
        return entry.about.optString("key");
    }

    private static String name(@Nullable ClaudedroidVault.Key key) {
        return key == null ? "" : hex(key.salt).substring(0, 12);
    }

    // ---------------------------------------------------------------- what is going on

    /** What is being done now: for the screen and the notification. */
    static final class Work {
        final boolean restoring;
        final boolean automatic;
        /** 0 to 100. */
        volatile int percent;

        private Work(boolean restoring, boolean automatic) {
            this.restoring = restoring;
            this.automatic = automatic;
        }
    }

    @Nullable private static volatile Work sWork;
    private static volatile boolean sCancelled;
    /** The Drive page, while it is on view, and the service. */
    @Nullable private static Runnable sPage, sService;

    @Nullable
    static Work work() {
        return sWork;
    }

    /** Only one at a time: null when there is another. */
    @Nullable
    static synchronized Work begin(boolean restoring, boolean automatic) {
        if (sWork != null) return null;
        sCancelled = false;
        sWork = new Work(restoring, automatic);
        changed();
        return sWork;
    }

    static synchronized void end() {
        sWork = null;
        changed();
    }

    /** Not once a copy is being written over what is here: it would be left half done. */
    static boolean cancel() {
        Work work = sWork;
        if (work == null || isReplacing(work)) return false;
        sCancelled = true;
        return true;
    }

    /** Percentage from which a copy that comes back replaces what is here. */
    private static final int WRITING = 70;

    /** What is on the phone is already being written over. */
    static boolean isReplacing(Work work) {
        return work.restoring && work.percent >= WRITING;
    }

    static void setPage(@Nullable Runnable listener) {
        sPage = listener;
    }

    static boolean isPageOnView() {
        return sPage != null;
    }

    static void setService(@Nullable Runnable listener) {
        sService = listener;
    }

    private static void changed() {
        sMain.post(() -> {
            if (sPage != null) sPage.run();
            if (sService != null) sService.run();
        });
    }

    /** Called often while working: tells how it goes, and stops it when it must not go on. */
    private static void progress(Context context, long percent) throws IOException {
        if (sCancelled) throw new DriveException(Reason.CANCELLED, "Cancelled");
        Work work = sWork;
        if (work == null || work.percent == percent) return;
        work.percent = (int) percent;
        changed();
        if (work.automatic && WIFI.equals(auto(context)) && isMetered(context)) throw new DriveException(Reason.NO_WIFI, "Wi-Fi lost");
    }

    /** A part of the work, from a percentage to another. */
    private static ClaudedroidBackup.Progress part(Context context, int from, int to) {
        return (done, total) -> {
            if (done < 0) progress(context, sWork == null ? 0 : sWork.percent); // waiting
            else progress(context, from + (total <= 0 ? 0 : Math.min(done, total) * (to - from) / total));
        };
    }

    /** Mobile data, or a Wi-Fi that is paid by use. */
    static boolean isMetered(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo network = manager == null ? null : manager.getActiveNetworkInfo();
        return network != null && network.isConnected() && manager.isActiveNetworkMetered();
    }

    // ---------------------------------------------------------------- saving

    /**
     * Saves everything, on the service's thread.
     *
     * @return false when nothing changed since the last copy (only an automatic one looks)
     */
    static boolean save(Context context, boolean automatic) throws IOException, JSONException, GeneralSecurityException {
        SharedPreferences prefs = prefs(context);
        ClaudedroidBackup.Content content = ClaudedroidBackup.everything(context, withProjects(context));
        String fingerprint = content.fingerprint(false);
        if (automatic && fingerprint.equals(prefs.getString(KEY_CONTENT, ""))) return false;
        // A fresh install with nothing in it (no chats, no projects) makes no automatic copy: before
        // recovering, that "0 chats" copy only confuses the list. A manual "Save now" still works.
        if (automatic && content.chats == 0 && content.projects == 0) return false;
        String accounts = ClaudedroidBackup.accounts(context).fingerprint(true);
        ClaudedroidVault.Key key = key(context);
        ClaudedroidDriveApi api = api(context);
        long date = System.currentTimeMillis();
        File file = temporary(context, COPY);
        try {
            write(content, file, key, part(context, 0, 25));
            JSONObject about = about(context, COPY, date, key)
                .put("chats", String.valueOf(content.chats)).put("projects", String.valueOf(content.projects));
            api.upload(file, "claudedroid-copy", about, part(context, 25, 100));
            prefs.edit().putLong(KEY_DATE, date).putLong(KEY_BYTES, file.length()).putInt(KEY_TOO_BIG, content.tooBig)
                .putString(KEY_CONTENT, fingerprint).putString(KEY_ACCOUNTS, accounts).apply();
        } finally {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        try {
            clean(api, install(context), name(key));
        } catch (IOException e) { // the next copy does it
            Logger.logError(LOG_TAG, "Could not delete the old copies: " + e.getMessage());
        }
        return true;
    }

    /** After a copy: of this installation, the newest ones stay, all with the current password (none without it after one is set). */
    private static void clean(ClaudedroidDriveApi api, String install, String key) throws IOException {
        int copies = 0;
        for (Entry entry : sorted(api.list())) {
            if (!install.equals(install(entry))) continue;
            // Sign-ins saved before the newest copy are old: it has newer ones.
            boolean kept = keyOf(entry).equals(key) && (SIGN_INS.equals(entry.about.optString("kind")) ? copies == 0 : copies++ < KEPT);
            if (!kept) api.delete(entry.id);
        }
    }

    /** Newest first. */
    private static List<Entry> sorted(List<Entry> entries) {
        List<Entry> sorted = new ArrayList<>(entries);
        java.util.Collections.sort(sorted, (a, b) -> Long.compare(b.about.optLong("date"), a.about.optLong("date")));
        return sorted;
    }

    /**
     * Saves the sign-ins if they changed since they were last saved: Claude Code renews its own
     * every few hours, and the one before stops working. Call it when that may have happened.
     */
    static void saveSignIns(Context context) {
        Context app = context.getApplicationContext();
        if (!isSignedIn(app) || OFF.equals(auto(app)) || sWork != null) return;
        sQueue.execute(() -> {
            SharedPreferences prefs = prefs(app);
            File file = temporary(app, SIGN_INS);
            try {
                if (sWork != null || prefs.getLong(KEY_DATE, 0) == 0) return; // they go with a copy: there is none yet
                ClaudedroidBackup.Content content = ClaudedroidBackup.accounts(app);
                String fingerprint = content.fingerprint(true);
                if (fingerprint.equals(prefs.getString(KEY_ACCOUNTS, ""))) return;
                ClaudedroidVault.Key key = key(app);
                ClaudedroidDriveApi api = api(app);
                write(content, file, key, null);
                api.upload(file, "claudedroid-accounts", about(app, SIGN_INS, System.currentTimeMillis(), key), (done, total) -> {});
                prefs.edit().putString(KEY_ACCOUNTS, fingerprint).apply();
                boolean newest = true;
                for (Entry entry : sorted(api.list())) {
                    if (!SIGN_INS.equals(entry.about.optString("kind")) || !install(app).equals(install(entry))) continue;
                    if (!newest) api.delete(entry.id);
                    newest = false;
                }
            } catch (Exception e) { // without connection...: tried again the next time
                Logger.logError(LOG_TAG, "Could not save the sign-ins: " + e.getMessage());
            } finally {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        });
    }

    private static void write(ClaudedroidBackup.Content content, File file, @Nullable ClaudedroidVault.Key key,
                              @Nullable ClaudedroidBackup.Progress progress) throws IOException, GeneralSecurityException {
        OutputStream out = new BufferedOutputStream(new FileOutputStream(file), 64 * 1024);
        try {
            if (key != null) out = ClaudedroidVault.close(out, key);
            content.write(out, progress);
        } finally {
            out.close();
        }
    }

    /** What is written next to a file in Drive: read without downloading it. Drive takes 124 bytes in each. */
    private static JSONObject about(Context context, String kind, long date, @Nullable ClaudedroidVault.Key key) throws JSONException {
        return new JSONObject().put("kind", kind).put("install", install(context)).put("phone", phone(context)).put("model", model(context))
            .put("date", String.valueOf(date)).put("version", BuildConfig.VERSION_NAME).put("key", name(key));
    }

    /** In the app's private folder, and only while it is used. */
    private static File temporary(Context context, String name) {
        File file = new File(context.getCacheDir(), "claudedroid-drive-" + name);
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        return file;
    }

    /** This installation of the app: another one after installing it again, unless it takes back its copy. */
    private static synchronized String install(Context context) {
        String id = prefs(context).getString(KEY_INSTALL, null);
        if (id == null) {
            byte[] random = new byte[8];
            new java.security.SecureRandom().nextBytes(random);
            prefs(context).edit().putString(KEY_INSTALL, id = hex(random)).apply();
        }
        return id;
    }

    private static String install(Entry entry) {
        return entry.about.optString("install");
    }

    /** The same after installing the app again: Android gives each app an id of the phone for it. */
    static String phone(Context context) {
        String id = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(("claudedroid " + id).getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        return String.format(Locale.ROOT, "%0" + bytes.length * 2 + "x", new BigInteger(1, bytes));
    }

    /** The name the user gave the phone, or its model. */
    private static String model(Context context) {
        String name = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1
            ? Settings.Global.getString(context.getContentResolver(), Settings.Global.DEVICE_NAME) : null;
        if (name == null || name.trim().isEmpty()) name = Build.MANUFACTURER + " " + Build.MODEL;
        name = name.trim();
        while (name.getBytes(StandardCharsets.UTF_8).length > 100) name = name.substring(0, name.length() - 1);
        return name;
    }

    // ---------------------------------------------------------------- recovering

    /** The copies in Drive, of any phone, newest first. Not on the main thread. */
    static List<Copy> copies(Context context) throws IOException {
        return copies(api(context).list(), null);
    }

    /** @param install only this one's */
    private static List<Copy> copies(List<Entry> entries, @Nullable String install) {
        List<Copy> copies = new ArrayList<>();
        for (Entry entry : sorted(entries))
            if (COPY.equals(entry.about.optString("kind")) && (install == null || install.equals(install(entry))))
                copies.add(new Copy(entry));
        return copies;
    }

    /** Whether this installation made it (or took it back). */
    static boolean isMine(Context context, Copy copy) {
        return install(context).equals(copy.install);
    }

    /** Deletes a copy; and with the last one of its installation, its sign-ins. Not on the main thread. */
    static void delete(Context context, Copy copy) throws IOException {
        ClaudedroidDriveApi api = api(context);
        api.delete(copy.entry.id);
        List<Entry> entries = api.list();
        List<Copy> rest = copies(entries, copy.install);
        if (rest.isEmpty())
            for (Entry entry : entries) if (copy.install.equals(install(entry))) api.delete(entry.id);
        if (!isMine(context, copy)) return;
        SharedPreferences.Editor editor = prefs(context).edit().remove(KEY_CONTENT); // the next automatic one is made
        if (rest.isEmpty()) editor.remove(KEY_DATE);
        else editor.putLong(KEY_DATE, rest.get(0).date).putLong(KEY_BYTES, rest.get(0).entry.bytes);
        editor.remove(KEY_TOO_BIG).apply();
    }

    /**
     * The key of a copy closed with a password: the one this phone has, or the one of the password
     * given. Null when neither opens it. Only its beginning is downloaded. Not on the main thread.
     */
    @Nullable
    static ClaudedroidVault.Key unlock(Context context, Copy copy, @Nullable String password) throws IOException, GeneralSecurityException {
        byte[] header = api(context).beginning(copy.entry.id, ClaudedroidVault.HEADER);
        if (!ClaudedroidVault.isClosed(header)) throw new DriveException(Reason.DAMAGED, "Not a closed copy");
        ClaudedroidVault.Key mine = key(context);
        if (mine != null && ClaudedroidVault.fits(mine, header)) return mine;
        return password == null ? null : ClaudedroidVault.open(password, header);
    }

    /**
     * Brings a copy back, on the service's thread. Everything in it replaces what is here; what is
     * not in it stays.
     *
     * @return how many files could not be written
     */
    static int restore(Context context, Copy copy, @Nullable ClaudedroidVault.Key key) throws Exception {
        ClaudedroidDriveApi api = api(context);
        Entry signIns = null; // newer than the copy's
        for (Entry entry : sorted(api.list()))
            if (signIns == null && SIGN_INS.equals(entry.about.optString("kind")) && copy.install.equals(install(entry))
                && entry.about.optLong("date") > copy.date && keyOf(entry).equals(keyOf(copy.entry))) signIns = entry;
        File file = temporary(context, COPY + "-back"), signInsFile = temporary(context, SIGN_INS + "-back");
        try {
            if (signIns != null) api.download(signIns, signInsFile, part(context, 0, 1));
            api.download(copy.entry, file, part(context, 1, WRITING - 1));
            stopClaude(context);
            int failed;
            // Opened (and a closed one, checked to the end) before anything here is replaced.
            try (InputStream in = new Counted(open(file, key), copy.entry.bytes, part(context, WRITING, 100))) {
                failed = ClaudedroidBackup.restoreAll(context, in, signIns == null);
            }
            if (failed == ClaudedroidBackup.NOT_BACKUP) throw new DriveException(Reason.DAMAGED, "Not a copy, or of a newer version");
            if (signIns != null)
                try (InputStream in = open(signInsFile, key)) {
                    ClaudedroidBackup.restoreAll(context, in, true);
                }
            // The copies of this phone keep the password, too.
            if (key != null && !hasPassword(context)) keep(context, key);
            // The app was installed again in the same phone: it goes on with the copies it had.
            if (copy.phone.equals(phone(context)) && !isMine(context, copy))
                prefs(context).edit().putString(KEY_INSTALL, copy.install).putLong(KEY_DATE, copy.date).putLong(KEY_BYTES, copy.entry.bytes)
                    .remove(KEY_CONTENT).remove(KEY_TOO_BIG).apply();
            return failed;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            //noinspection ResultOfMethodCallIgnored
            signInsFile.delete();
        }
    }

    private static InputStream open(File file, @Nullable ClaudedroidVault.Key key) throws IOException, GeneralSecurityException {
        return new BufferedInputStream(key == null ? new FileInputStream(file) : ClaudedroidVault.open(file, key), 64 * 1024);
    }

    /** Claude Code writes its own files when it ends: it has to be over before they are replaced. */
    private static void stopClaude(Context context) throws Exception {
        FutureTask<Boolean> stop = new FutureTask<>(() -> ClaudedroidChat.stopToRestore(context));
        sMain.post(stop);
        if (!stop.get()) throw new DriveException(Reason.WORKING, "Claude is answering");
        Thread.sleep(sWait);
    }

    /** What Claude Code gets to end; tests do not wait. */
    static long sWait = 2500;

    /** After {@link #restore}, on the main thread: the app goes on with what came back. */
    static void restored(Context app) {
        ClaudedroidSettingsActivity.forgetAccount(app);
        ClaudedroidChat.reload(app);
        ClaudedroidSchedule.reschedule(app);
        sRestored = true;
    }

    /** A copy came back and the page does not know it yet. */
    private static boolean sRestored;

    /** Whether a copy came back since the last call: the screen has to be built again. */
    static boolean takeRestored() {
        boolean restored = sRestored;
        sRestored = false;
        return restored;
    }

    /** Tells how much of a stream was read. */
    private static final class Counted extends java.io.FilterInputStream {
        private final long mTotal;
        private final ClaudedroidBackup.Progress mProgress;
        private long mDone;

        Counted(InputStream in, long total, ClaudedroidBackup.Progress progress) {
            super(in);
            mTotal = total;
            mProgress = progress;
        }

        @Override
        public int read() throws IOException {
            int read = super.read();
            if (read >= 0) mProgress.at(++mDone, mTotal);
            return read;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) mProgress.at(mDone += read, mTotal);
            return read;
        }
    }

    // ---------------------------------------------------------------- the automatic copy

    /** The daily copy, while signed in and on. Call it when that changes, and when the app opens (updating it can lose the job). */
    static void schedule(Context context) {
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (jobs == null) return;
        if (!isSignedIn(context) || OFF.equals(auto(context))) {
            jobs.cancel(JOB_DAILY);
            jobs.cancel(JOB_AGAIN);
            return;
        }
        for (JobInfo job : jobs.getAllPendingJobs())
            if (job.getId() == JOB_DAILY && job.getNetworkType() == network(context)) return;
        jobs.schedule(new JobInfo.Builder(JOB_DAILY, new ComponentName(context, ClaudedroidDriveJob.class))
            .setRequiredNetworkType(network(context)).setPeriodic(DAY).setPersisted(true).build());
    }

    /** The automatic copy was cut (Wi-Fi lost...): not a whole day until the next one. */
    static void again(Context context) {
        JobScheduler jobs = (JobScheduler) context.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (jobs == null || !isSignedIn(context) || OFF.equals(auto(context))) return;
        jobs.schedule(new JobInfo.Builder(JOB_AGAIN, new ComponentName(context, ClaudedroidDriveJob.class))
            .setRequiredNetworkType(network(context)).setMinimumLatency(DAY / 24).setPersisted(true).build());
    }

    private static int network(Context context) {
        return WIFI.equals(auto(context)) ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY;
    }

    /** Android can call the daily job right after another copy: that one is enough. */
    static boolean isDue(Context context) {
        return isSignedIn(context) && !OFF.equals(auto(context)) && isOlder(context, DAY * 3 / 4);
    }

    private static boolean isOlder(Context context, long ms) {
        long since = System.currentTimeMillis() - prefs(context).getLong(KEY_DATE, 0);
        return since < 0 || since > ms;
    }

    /** The app opens: some phones do not let the job run with it closed, so a copy that is late is made now. */
    static void onAppOpened(Context context) {
        schedule(context);
        if (!isDue(context) || !isOlder(context, DAY * 3 / 2) || needsSignIn(context)) return;
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo network = manager == null ? null : manager.getActiveNetworkInfo();
        if (network == null || !network.isConnected() || WIFI.equals(auto(context)) && manager.isActiveNetworkMetered()) return;
        ClaudedroidDriveService.save(context, true);
    }

    // ---------------------------------------------------------------- what went wrong

    /** Remembers why the last copy failed (null: it did not), for the page. @return whether it is news */
    static boolean setProblem(Context context, @Nullable Throwable problem) {
        SharedPreferences prefs = prefs(context);
        DriveException explained = problem == null ? null : explained(problem);
        String reason = explained == null ? null : explained.reason.name();
        boolean news = reason != null && !reason.equals(prefs.getString(KEY_ERROR, null));
        prefs.edit().putString(KEY_ERROR, reason).putString(KEY_DETAIL, explained == null ? null : explained.getMessage()).apply();
        return news;
    }

    /** Google wants the user to sign in again. */
    static boolean needsSignIn(Context context) {
        return Reason.SIGN_IN.name().equals(prefs(context).getString(KEY_ERROR, null));
    }

    /** "Last copy: ...", or why it failed. */
    static String describe(Context context) {
        SharedPreferences prefs = prefs(context);
        String error = prefs.getString(KEY_ERROR, null);
        long date = prefs.getLong(KEY_DATE, 0);
        String last = date == 0 ? context.getString(R.string.claudedroid_drive_never)
            : context.getString(R.string.claudedroid_drive_last, when(context, date),
                android.text.format.Formatter.formatShortFileSize(context, prefs.getLong(KEY_BYTES, 0)));
        int tooBig = prefs.getInt(KEY_TOO_BIG, 0);
        if (date != 0 && tooBig > 0) last += "\n" + context.getResources().getQuantityString(R.plurals.claudedroid_drive_too_big, tooBig, tooBig);
        if (error == null) return last;
        Reason reason;
        try {
            reason = Reason.valueOf(error);
        } catch (IllegalArgumentException e) {
            reason = Reason.OTHER;
        }
        return message(context, new DriveException(reason, prefs.getString(KEY_DETAIL, ""))) + "\n" + last;
    }

    /** "23 dic. 10:32" */
    static String when(Context context, long date) {
        return ClaudedroidLocale.dateTime(context, "dMMM", date);
    }

    /** For the user, in the app's language. */
    static String message(Context context, Throwable problem) {
        DriveException explained = explained(problem);
        switch (explained.reason) {
            case OFFLINE: case BUSY: return context.getString(R.string.claudedroid_drive_error_offline);
            case SIGN_IN: return context.getString(R.string.claudedroid_drive_error_sign_in);
            case NOT_REGISTERED: return context.getString(R.string.claudedroid_drive_error_registered);
            case FULL: return context.getString(R.string.claudedroid_drive_error_full);
            case PHONE_FULL: return context.getString(R.string.claudedroid_drive_error_phone_full);
            case NO_WIFI: return context.getString(R.string.claudedroid_drive_error_wifi);
            case CANCELLED: return context.getString(R.string.claudedroid_drive_cancelled);
            case DAMAGED: return context.getString(R.string.claudedroid_drive_error_damaged);
            case WORKING: return context.getString(R.string.claudedroid_history_busy);
            default: return context.getString(R.string.claudedroid_drive_error, explained.getMessage());
        }
    }

    private static DriveException explained(Throwable problem) {
        if (problem instanceof DriveException) return (DriveException) problem;
        String detail = String.valueOf(problem.getMessage());
        String low = detail.toLowerCase(Locale.ROOT);
        Reason reason = Reason.OTHER;
        if (problem instanceof OperationCanceledException) reason = Reason.CANCELLED;
        else if (problem instanceof AuthenticatorException) {
            // Google Play services' words for an app (package and signature) it does not know.
            if (low.contains("unregistered") || low.contains("invalid_client") || low.contains("developer")) reason = Reason.NOT_REGISTERED;
            else if (low.contains("network") || low.contains("timeout")) reason = Reason.OFFLINE;
            else if (low.contains("badauth") || low.contains("badusername") || low.contains("permission") || low.contains("denied")) reason = Reason.SIGN_IN;
        } else if (low.contains("enospc") || low.contains("no space left")) reason = Reason.PHONE_FULL;
        else if (low.contains("damaged") || problem instanceof java.util.zip.ZipException || problem instanceof java.io.EOFException) reason = Reason.DAMAGED;
        else if (problem instanceof java.net.UnknownHostException || problem instanceof java.net.SocketException
            || problem instanceof java.net.SocketTimeoutException || problem instanceof javax.net.ssl.SSLException) reason = Reason.OFFLINE;
        return new DriveException(reason, detail);
    }

    /** Problems the user has to solve: an automatic copy tells them; the others go away on their own. */
    static boolean isForUser(Throwable problem) {
        return Arrays.asList(Reason.SIGN_IN, Reason.FULL, Reason.PHONE_FULL).contains(explained(problem).reason);
    }

    static boolean isCancel(Throwable problem) {
        return explained(problem).reason == Reason.CANCELLED;
    }

    /** It can go well a bit later, without the user. */
    static boolean isWorthRetrying(Throwable problem) {
        return Arrays.asList(Reason.OFFLINE, Reason.BUSY, Reason.NO_WIFI).contains(explained(problem).reason);
    }
}

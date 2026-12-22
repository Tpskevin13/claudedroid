package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.Calendar;

/** Bugs fixed in v3.2, and going on without Claude Code. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidFixesTest {

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    /** A task run a minute early, together with another one, does not run again at its own time. */
    @Test
    public void scheduledTaskRunsOnce() {
        ClaudedroidSchedule.Entry entry = new ClaudedroidSchedule.Entry();
        Calendar nine = Calendar.getInstance();
        nine.set(2026, Calendar.JUNE, 10, 9, 0, 0);
        nine.set(Calendar.MILLISECOND, 0);
        entry.hour = 9;
        entry.minute = 0;
        entry.created = nine.getTimeInMillis() - 3 * 3600_000L;
        assertEquals(nine.getTimeInMillis(), entry.next());

        entry.ran(nine.getTimeInMillis() - 59_000);
        Calendar tomorrow = (Calendar) nine.clone();
        tomorrow.add(Calendar.DAY_OF_YEAR, 1);
        assertEquals(tomorrow.getTimeInMillis(), entry.next());
    }

    /** A task missed with the phone off counts from when it ran, not from its old time. */
    @Test
    public void missedTaskRunsOnce() {
        ClaudedroidSchedule.Entry entry = new ClaudedroidSchedule.Entry();
        entry.created = System.currentTimeMillis() - 5 * 24 * 3600_000L;
        long now = System.currentTimeMillis();
        entry.ran(now);
        assertTrue(entry.next() > now);
    }

    @Test
    public void backupKeepsNamesWithDots() {
        assertFalse(ClaudedroidBackup.climbs("projects/web/app/[...slug]/page.tsx"));
        assertFalse(ClaudedroidBackup.climbs("projects/web/a..b.txt"));
        assertTrue(ClaudedroidBackup.climbs("projects/web/../../.bashrc"));
        assertTrue(ClaudedroidBackup.climbs("../x"));
    }

    @Test
    public void writeFileReplacesAndLeavesNothingBehind() throws Exception {
        File file = new File(folder.getRoot(), "chats/one.json");
        ClaudedroidTheme.writeFile(file, "first");
        ClaudedroidTheme.writeFile(file, "año");
        assertEquals("año", ClaudedroidTheme.readFile(file));
        assertEquals(1, file.getParentFile().list().length);
    }

    /** Cancelled: not installed by itself again, until the user asks for it. */
    @Test
    public void skippedUntilAskedFor() {
        Context context = RuntimeEnvironment.getApplication();
        ClaudedroidInstaller.setAccepted(context);
        assertFalse(ClaudedroidInstaller.isSkipped(context));
        context.getSharedPreferences("claudedroid_install", Context.MODE_PRIVATE).edit().putBoolean("skipped", true).commit();
        assertTrue(ClaudedroidInstaller.isSkipped(context));

        ClaudedroidTheme.set(context, ClaudedroidTheme.DARK);
        assertEquals(ClaudedroidSetupActivity.class.getName(),
            ClaudedroidSetupActivity.nextScreen(context).getComponent().getClassName()); // the login, not the install screen
        context.getSharedPreferences("claudedroid", Context.MODE_PRIVATE).edit().putBoolean("setup_done", true).commit();
        assertEquals(ClaudedroidChatActivity.class.getName(),
            ClaudedroidSetupActivity.nextScreen(context).getComponent().getClassName());

        ClaudedroidInstaller.setAccepted(context); // "Install" in the chat
        assertFalse(ClaudedroidInstaller.isSkipped(context));
        assertEquals(null, ClaudedroidSetupActivity.nextScreen(context)); // the install screen
    }
}

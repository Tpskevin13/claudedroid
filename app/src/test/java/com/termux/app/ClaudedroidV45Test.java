package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;

import com.termux.R;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Map;

/** v4.5: what a command answers in the chat, the limit for a month, and uninstalling tools. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidV45Test {

    private static final String DAY = "2027-01-15";
    private final Context mContext = RuntimeEnvironment.getApplication();

    @Before
    @After
    public void clean() {
        ClaudedroidLocale.set(mContext, "en");
        for (boolean inCost : new boolean[]{true, false}) {
            ClaudedroidUsage.setLimit(mContext, inCost, 0);
            ClaudedroidUsage.setMonthLimit(mContext, inCost, 0);
        }
    }

    // ---------------------------------------------------------------- a command in the chat

    @Test
    public void theOutputIsReadAsATerminalLeavesIt() {
        assertEquals("red text", ClaudedroidRun.clean("\u001B[1;31mred\u001B[0m text\n\n"));
        assertEquals("100%\ndone", ClaudedroidRun.clean("10%\r50%\r100%\r\ndone\r\n"));
        assertEquals("a\n\nb", ClaudedroidRun.clean("a\n\nb"));
        assertEquals("title", ClaudedroidRun.clean("\u001B]0;window\u0007title"));
        assertEquals("", ClaudedroidRun.clean("\n\n"));
        assertEquals("a", ClaudedroidRun.clean("a\nproot info: vpid 1: terminated with signal 15\n"));
    }

    @Test
    public void onlyTheEndIsShown() {
        assertEquals("a\nb", ClaudedroidRun.end("a\nb", 2, 100));
        assertEquals("…\nb\nc", ClaudedroidRun.end("a\nb\nc", 2, 100));
        assertEquals("…\n678", ClaudedroidRun.end("12345678", 5, 3));
        assertEquals("", ClaudedroidRun.end("", 5, 3));
        assertEquals("\n", ClaudedroidRun.end("\n", 5, 3));
    }

    @Test
    public void whatAsksGoesToTheTerminal() {
        for (String command : new String[]{"vim a.txt", "nano", "ssh me@host", "pkg install php", "cd x\npkg upgrade", "ls | less", "python", "apt-get remove git", "gh auth login", "top"})
            assertTrue(command, ClaudedroidCodeBlock.needsTerminal(command));
        for (String command : new String[]{"ls -la", "python a.py", "pkg install -y php", "apt install php -y", "apt-get install -qy php", "git status && npm test", "pkg list-installed",
            "echo vim", "npm install", "cat topics.txt", "node index.js", "bash run.sh"})
            assertFalse(command, ClaudedroidCodeBlock.needsTerminal(command));
    }

    // ---------------------------------------------------------------- the limit for a month

    private static ClaudedroidUsage.Log log(double... costs) {
        ClaudedroidUsage.Log log = new ClaudedroidUsage.Log();
        for (int i = 0; i < costs.length; i++) log.add("2027-01-" + (10 + i), "a", "A", 1000, costs[i]);
        log.add("2026-12-31", "a", "A", 1000, 500); // another month
        return log;
    }

    @Test
    public void tellsNearTheMonthsLimitAndOverItOnceEach() throws Exception {
        assertNull(ClaudedroidUsage.month(mContext, log(50), DAY)); // without a limit
        ClaudedroidUsage.setMonthLimit(mContext, true, 10);
        ClaudedroidUsage.Log log = log(3, 4);
        assertEquals(7, log.ofMonth(DAY).cost, 1e-9);
        assertNull(ClaudedroidUsage.month(mContext, log, DAY));
        log.add("2027-01-14", "b", "B", 0, 1);
        ClaudedroidUsage.MonthNotice near = ClaudedroidUsage.month(mContext, log, DAY);
        assertEquals(R.string.claudedroid_usage_month_near, near.title);
        assertTrue(near.text, near.text.contains("$8.00") && near.text.contains("$10.00"));
        assertNull(ClaudedroidUsage.month(mContext, log, DAY));
        log = ClaudedroidUsage.Log.fromJson(new JSONObject(log.toJson().toString())); // also after closing the app
        assertNull(ClaudedroidUsage.month(mContext, log, DAY));
        log.add("2027-01-15", "b", "B", 0, 3);
        assertEquals(R.string.claudedroid_usage_month_passed, ClaudedroidUsage.month(mContext, log, DAY).title);
        assertNull(ClaudedroidUsage.month(mContext, log, DAY));
        log.add("2027-02-01", "b", "B", 0, 9); // the next month starts again
        assertEquals(R.string.claudedroid_usage_month_near, ClaudedroidUsage.month(mContext, log, "2027-02-01").title);
        assertNull("the one of the day is another", ClaudedroidUsage.passed(mContext, log, DAY));
    }

    @Test
    public void theNoticesOfTheDayAndOfTheMonthAreTwo() throws Exception {
        ClaudedroidUsage.setLimit(mContext, true, 0.01);
        ClaudedroidUsage.setMonthLimit(mContext, true, 0.02);
        ClaudedroidUsage.add(mContext, ClaudedroidProjects.general(mContext), 10, 1000);
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        ClaudedroidUsage.load(log -> done.countDown()); // after it
        for (int i = 0; i < 500 && done.getCount() > 0; i++) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            done.await(10, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        android.app.NotificationManager manager = (android.app.NotificationManager) mContext.getSystemService(Context.NOTIFICATION_SERVICE);
        assertEquals(2, shadowOf(manager).size());
    }

    // ---------------------------------------------------------------- uninstalling

    private static int index(String name) {
        for (int i = 0; i < ClaudedroidTools.TOOLS.length; i++) if (ClaudedroidTools.TOOLS[i].name.equals(name)) return i;
        throw new AssertionError(name);
    }

    private static ClaudedroidToolRemoval of(Map<ClaudedroidTools.Tool, ClaudedroidToolRemoval> removals, String name) {
        return removals.get(ClaudedroidTools.TOOLS[index(name)]);
    }

    @Test
    public void saysWhatGoesAwayWithATool() {
        int ffmpeg = index("FFmpeg"), python = index("Python"), vim = index("Vim");
        Map<ClaudedroidTools.Tool, ClaudedroidToolRemoval> removals = ClaudedroidToolRemoval.parse(Arrays.asList(
            "S ffmpeg 2000", "S libx264 3000", "S old 9000", "S python 100", "S python-numpy 50", "S broken ", "O old",
            "R " + ffmpeg + " ffmpeg", "A " + ffmpeg + " ffmpeg", "A " + ffmpeg + " libx264", "A " + ffmpeg + " old",
            "R " + python + " python-numpy", "R " + python + " python", "A " + python + " python-numpy", "A " + python + " python",
            "R " + vim + " vim", "A " + vim + " vim", "A " + vim + " bash"));
        assertEquals(Arrays.asList("ffmpeg", "libx264"), of(removals, "FFmpeg").packages); // "old" was already there
        assertEquals(5000 * 1024, of(removals, "FFmpeg").bytes);
        assertTrue(of(removals, "FFmpeg").dependents.isEmpty());
        assertEquals(Arrays.asList("python-numpy"), of(removals, "Python").dependents);
        assertEquals(150 * 1024, of(removals, "Python").bytes);
        assertNull("it would take bash with it", of(removals, "Vim"));
        assertTrue(ClaudedroidToolRemoval.parse(Arrays.asList()).isEmpty());
    }

    @Test
    public void whatClaudeNeedsIsNotRemoved() {
        for (String name : new String[]{"bash", "curl", "jq", "ripgrep", "proot", "nano", "unzip", "patchelf-glibc"}) assertTrue(name, ClaudedroidToolRemoval.isNeeded(name));
        for (String name : new String[]{"git", "zip", "ffmpeg", "python", "nodejs"}) assertFalse(name, ClaudedroidToolRemoval.isNeeded(name));
    }
}

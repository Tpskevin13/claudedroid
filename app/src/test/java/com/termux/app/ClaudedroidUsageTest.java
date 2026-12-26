package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.NotificationManager;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** v3.7: tokens and cost by day and by project. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidUsageTest {

    private static final long DAY = 24 * 60 * 60_000L;
    private final Context mContext = RuntimeEnvironment.getApplication();
    private final File mFile = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ClaudedroidUsage.FILE);
    private final File mChat = new File(ClaudedroidProjects.getHistoryDirectory(ClaudedroidProjects.GENERAL), "1.json");

    @Before
    @After
    public void clean() throws Exception {
        read(); // what waits is written
        assertTrue(!mFile.exists() || mFile.delete());
        assertTrue(!mChat.exists() || mChat.delete());
    }

    private static ClaudedroidUsage.Log read() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        ClaudedroidUsage.Log[] log = new ClaudedroidUsage.Log[1];
        ClaudedroidUsage.load(read -> {
            log[0] = read;
            done.countDown();
        });
        for (int i = 0; i < 500 && done.getCount() > 0; i++) {
            shadowOf(Looper.getMainLooper()).idle();
            done.await(10, TimeUnit.MILLISECONDS);
        }
        assertNotNull(log[0]);
        return log[0];
    }

    private static String today() {
        return ClaudedroidUsage.day(System.currentTimeMillis());
    }

    @Test
    public void addsByDayAndByProject() throws Exception {
        ClaudedroidProjects.Project general = ClaudedroidProjects.general(mContext);
        ClaudedroidUsage.add(mContext, general, 1000, 0.5);
        ClaudedroidUsage.add(mContext, general, 500, 0.25);
        ClaudedroidUsage.add(mContext, general, 0, 0);
        ClaudedroidUsage.Log log = read();
        assertEquals(1500, log.of(today(), null).tokens);
        assertEquals(0.75, log.of(today(), general.id).cost, 1e-9);
        assertEquals(0, log.of(today(), "other").tokens);
        assertEquals(0, log.of("2020-01-01", null).tokens);
        assertEquals(general.name, log.names.get(general.id));
        assertEquals(log.toJson().toString(), ClaudedroidUsage.Log.fromJson(new JSONObject(log.toJson().toString())).toJson().toString());
    }

    @Test
    public void startsWithTheSavedChats() throws Exception {
        long date = System.currentTimeMillis() - 3 * DAY;
        assertTrue(mChat.getParentFile().isDirectory() || mChat.getParentFile().mkdirs());
        ClaudedroidTheme.writeFile(mChat, new JSONObject().put("title", "x").put("tokens", 7000).put("cost", 1.5).put("date", date).put("items", new JSONArray()).toString());
        ClaudedroidUsage.prepare(mContext);
        assertEquals(7000, read().of(ClaudedroidUsage.day(date), ClaudedroidProjects.GENERAL).tokens);
        ClaudedroidUsage.prepare(mContext); // only the first time
        assertEquals(1.5, read().of(ClaudedroidUsage.day(date), null).cost, 1e-9);
    }

    @Test
    public void tellsOnceADayThatALimitWasPassed() throws Exception {
        ClaudedroidUsage.Log log = new ClaudedroidUsage.Log();
        log.add("2026-12-23", "a", "A", 900_000, 4);
        log.add("2026-12-23", "b", "B", 200_000, 2);
        assertNull(ClaudedroidUsage.passed(mContext, log, "2026-12-23")); // without a limit
        ClaudedroidUsage.setLimit(mContext, true, 5);
        assertTrue(ClaudedroidUsage.passed(mContext, log, "2026-12-23").contains("$6.00"));
        assertNull(ClaudedroidUsage.passed(mContext, log, "2026-12-23"));
        assertNull(ClaudedroidUsage.passed(mContext, log, "2026-12-24")); // nothing used yet
        ClaudedroidUsage.setLimit(mContext, true, 0);
        ClaudedroidUsage.setLimit(mContext, false, 1_000_000);
        assertTrue(ClaudedroidUsage.passed(mContext, log, "2026-12-23").contains("1.1M"));

        ClaudedroidUsage.add(mContext, ClaudedroidProjects.general(mContext), 1_000_001, 0.1);
        read();
        NotificationManager manager = (NotificationManager) mContext.getSystemService(Context.NOTIFICATION_SERVICE);
        assertEquals(1, shadowOf(manager).size());
        assertEquals(today(), read().toldTokens);
        ClaudedroidUsage.setLimit(mContext, false, 2_000_000); // a new limit counts today too
        assertEquals("", read().toldTokens);
        ClaudedroidUsage.setLimit(mContext, false, 0);
    }

    @Test
    public void theLinesAreRoundNumbers() {
        double[][] cases = {{10, 5}, {8, 2}, {4, 1}, {3.9, 1}, {0.9, 0.5}, {0.4, 0.1}, {41, 20}, {0.003, 0.001}};
        for (double[] each : cases) assertEquals(each[1], ClaudedroidUsageChart.step(each[0], true), 1e-9);
        for (double highest = 0.001; highest < 1e9; highest *= 1.7) {
            double step = ClaudedroidUsageChart.step(highest, false);
            assertTrue(highest + " " + step, highest / step <= 4 + 1e-6 && highest / step > 1);
        }
        assertEquals("999 1k 1.2k 20k 915k 1M 1M 41.2M", ClaudedroidUsage.formatTokens(999) + " " + ClaudedroidUsage.formatTokens(1000) + " " + ClaudedroidUsage.formatTokens(1234)
            + " " + ClaudedroidUsage.formatTokens(20_000) + " " + ClaudedroidUsage.formatTokens(915_000) + " " + ClaudedroidUsage.formatTokens(999_960) + " " + ClaudedroidUsage.formatTokens(1_000_000) + " " + ClaudedroidUsage.formatTokens(41_200_000));
        assertEquals("$2", ClaudedroidUsageChart.axisLabel(2, 2, true));
        assertEquals("$0.50", ClaudedroidUsageChart.axisLabel(0.5, 0.5, true));
        assertEquals("500k", ClaudedroidUsageChart.axisLabel(500_000, 500_000, false));
        assertEquals("1.5M", ClaudedroidUsageChart.axisLabel(1_500_000, 500_000, false));
        assertEquals("2M", ClaudedroidUsageChart.axisLabel(2_000_000, 500_000, false));
    }

    private static List<String> texts(View view, List<String> found) {
        if (view instanceof TextView) found.add(((TextView) view).getText().toString());
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) texts(((ViewGroup) view).getChildAt(i), found);
        return found;
    }

    private static <T extends View> T find(View view, Class<T> type) {
        if (type.isInstance(view)) return type.cast(view);
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            T found = find(((ViewGroup) view).getChildAt(i), type);
            if (found != null) return found;
        }
        return null;
    }

    @Test
    public void theScreen() throws Exception {
        ClaudedroidUsage.Log log = new ClaudedroidUsage.Log();
        log.add(today(), "gone", "An old project", 2_000_000, 3);
        log.add(ClaudedroidUsage.day(System.currentTimeMillis() - 2 * DAY), ClaudedroidProjects.GENERAL, "General", 500_000, 1);
        log.add(ClaudedroidUsage.day(System.currentTimeMillis() - 20 * DAY), ClaudedroidProjects.GENERAL, "General", 500_000, 10);
        ClaudedroidTheme.writeFile(mFile, log.toJson().toString());

        ActivityController<ClaudedroidUsageActivity> controller = Robolectric.buildActivity(ClaudedroidUsageActivity.class).setup();
        read();
        View root = controller.get().getWindow().getDecorView();
        List<String> texts = texts(root, new ArrayList<>());
        assertTrue(texts.toString(), texts.containsAll(Arrays.asList("$4.00", "An old project", "$3.00", "$1.00")));
        assertFalse(texts.toString(), texts.contains("$14.00"));

        // Thirty days, and only one project.
        for (int i = 0; i < 2; i++) {
            String tap = i == 0 ? "30" : "An old project";
            clickText(root, tap);
        }
        texts = texts(root, new ArrayList<>());
        assertTrue(texts.toString(), texts.containsAll(Arrays.asList("$3.00", "$11.00")));
        assertFalse(texts.toString(), texts.contains("$14.00"));
        clickText(root, "An old project"); // again: all of them
        assertTrue(texts(root, new ArrayList<>()).contains("$14.00"));

        // A place for each day.
        ClaudedroidUsageChart chart = find(root, ClaudedroidUsageChart.class);
        chart.layout(0, 0, 1000, 400);
        assertEquals(29, chart.dayAt(999));
        assertEquals(-1, chart.dayAt(0));
        assertEquals(-1, chart.dayAt(1000));
        controller.pause().stop().destroy();
    }

    private static void clickText(View root, String start) {
        TextView text = findText(root, start);
        assertNotNull(start, text);
        View view = text;
        while (!view.hasOnClickListeners()) view = (View) view.getParent();
        view.performClick();
    }

    private static TextView findText(View view, String start) {
        if (view instanceof TextView && ((TextView) view).getText().toString().startsWith(start)) return (TextView) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            TextView found = findText(((ViewGroup) view).getChildAt(i), start);
            if (found != null) return found;
        }
        return null;
    }
}

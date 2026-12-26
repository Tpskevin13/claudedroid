package com.termux.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.Intent;
import android.os.BatteryManager;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** v3.7: tasks that wait for the charger, the Wi-Fi or a new file. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidTriggersTest {

    private static final long MINUTE = 60_000, START = 1_700_000_000_000L;

    @Rule public final TemporaryFolder mFolder = new TemporaryFolder();
    private final Context mContext = RuntimeEnvironment.getApplication();

    @Before
    public void setUp() {
        ClaudedroidSchedule.save(mContext, new ArrayList<>()); // of an earlier test
    }

    private static ClaudedroidSchedule.Entry entry(String trigger) {
        ClaudedroidSchedule.Entry entry = new ClaudedroidSchedule.Entry();
        entry.trigger = trigger;
        entry.prompt = "x";
        entry.projectId = ClaudedroidProjects.GENERAL;
        return entry;
    }

    @Test
    public void onceEachTimeItIsConnected() {
        ClaudedroidSchedule.Entry entry = entry(ClaudedroidTriggers.POWER);
        entry.armed = false; // it was connected when the task was made
        assertNull(ClaudedroidTriggers.due(entry, true, null, START));
        assertNull(ClaudedroidTriggers.due(entry, false, null, START));
        assertNotNull(ClaudedroidTriggers.due(entry, true, null, START + MINUTE));
        for (int i = 2; i < 100; i++) assertNull(ClaudedroidTriggers.due(entry, true, null, START + i * MINUTE)); // still connected
        assertNull(ClaudedroidTriggers.due(entry, false, null, START + 100 * MINUTE));
        assertNotNull(ClaudedroidTriggers.due(entry, true, null, START + 101 * MINUTE));
        // A bad cable: not again until some minutes later.
        assertNull(ClaudedroidTriggers.due(entry, false, null, START + 102 * MINUTE));
        assertNull(ClaudedroidTriggers.due(entry, true, null, START + 103 * MINUTE));
        assertNotNull(ClaudedroidTriggers.due(entry, true, null, START + 117 * MINUTE));
        // The phone's clock went back: it does not wait for years.
        assertNull(ClaudedroidTriggers.due(entry, false, null, START - 1000 * MINUTE));
        assertNotNull(ClaudedroidTriggers.due(entry, true, null, START - 999 * MINUTE));
    }

    @Test
    public void onlyTheNewFiles() {
        ClaudedroidSchedule.Entry entry = entry(ClaudedroidTriggers.FILE);
        entry.seen = Arrays.asList("a", "b");
        assertNull(ClaudedroidTriggers.due(entry, false, Arrays.asList("a", "b"), START));
        assertNull(ClaudedroidTriggers.due(entry, false, null, START)); // no permission, or the card is out
        assertEquals("[c, d]", ClaudedroidTriggers.due(entry, false, Arrays.asList("a", "c", "d"), START).toString());
        assertNull(ClaudedroidTriggers.due(entry, false, Arrays.asList("a", "c", "d", "e"), START + MINUTE)); // together with the next ones
        assertEquals("[b, e]", ClaudedroidTriggers.due(entry, false, Arrays.asList("a", "b", "c", "d", "e"), START + 20 * MINUTE).toString());
    }

    @Test
    public void onlyWholeFiles() throws Exception {
        List<String> none = Collections.emptyList();
        for (String name : new String[]{"b.pdf", "a.pdf", ".hidden", "x.crdownload", "y.PART", "now.pdf"})
            Files.write(new File(mFolder.getRoot(), name).toPath(), new byte[]{1});
        mFolder.newFolder("folder");
        for (File file : mFolder.getRoot().listFiles()) if (!file.getName().startsWith("now")) assertTrue(file.setLastModified(START));
        assertEquals("[a.pdf, b.pdf]", ClaudedroidTriggers.names(mFolder.getRoot(), START + 1, none).toString());
        assertEquals("[a.pdf, b.pdf, now.pdf]", ClaudedroidTriggers.names(mFolder.getRoot(), Long.MAX_VALUE, none).toString());
        // One that was there and is changing now (a log) is still there: it is not a new one when it stops.
        assertEquals("[a.pdf, b.pdf, now.pdf]", ClaudedroidTriggers.names(mFolder.getRoot(), START + 1, Arrays.asList("now.pdf", "deleted.pdf")).toString());
        assertNull(ClaudedroidTriggers.names(new File(mFolder.getRoot(), "none"), START, none));
    }

    @Test
    public void tasksAreKept() throws Exception {
        ClaudedroidSchedule.Entry entry = entry(ClaudedroidTriggers.FILE);
        entry.folder = "/sdcard/Download";
        entry.seen = Arrays.asList("a", "ñ \"b\"");
        entry.armed = false;
        ClaudedroidSchedule.Entry read = ClaudedroidSchedule.Entry.fromJson(new JSONObject(entry.toJson().toString()));
        assertEquals(entry.toJson().toString(), read.toJson().toString());
        assertEquals(entry.seen, read.seen);
        assertEquals(Long.MAX_VALUE, read.next()); // no alarm

        ClaudedroidSchedule.Entry old = ClaudedroidSchedule.Entry.fromJson(new JSONObject("{\"id\":\"1\",\"prompt\":\"x\",\"hour\":9}")); // of v3.6
        assertTrue(old.isTimed());
        assertTrue(old.next() < Long.MAX_VALUE);
        assertFalse(old.toJson().has("seen"));
    }

    private List<Integer> jobs() {
        List<Integer> ids = new ArrayList<>();
        for (JobInfo job : ((JobScheduler) mContext.getSystemService(Context.JOB_SCHEDULER_SERVICE)).getAllPendingJobs()) ids.add(job.getId());
        Collections.sort(ids);
        return ids;
    }

    @Test
    public void androidIsAskedOnlyForWhatIsNeeded() {
        ClaudedroidSchedule.put(mContext, entry(ClaudedroidTriggers.TIME));
        assertEquals("[]", jobs().toString());
        ClaudedroidSchedule.Entry power = entry(ClaudedroidTriggers.POWER);
        ClaudedroidSchedule.put(mContext, power);
        assertEquals("[1805]", jobs().toString());
        power.armed = false; // running, or already done: it looks for when the charger goes away
        ClaudedroidSchedule.put(mContext, power);
        assertEquals("[1807]", jobs().toString());
        ClaudedroidSchedule.put(mContext, entry(ClaudedroidTriggers.WIFI));
        assertEquals("[1806, 1807]", jobs().toString());
        ClaudedroidSchedule.remove(mContext, power.id);
        assertEquals("[1806]", jobs().toString());
        ClaudedroidSchedule.save(mContext, new ArrayList<>());
        assertEquals("[]", jobs().toString());
    }

    private void look() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        ClaudedroidTriggers.look(mContext, found -> done.countDown());
        assertTrue(done.await(10, TimeUnit.SECONDS));
    }

    private void charger(boolean connected) {
        mContext.sendStickyBroadcast(new Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_PLUGGED, connected ? BatteryManager.BATTERY_PLUGGED_AC : 0));
    }

    /** From the charger to the task, and only once for a task that is not for every time. */
    @Test
    public void theChargerStartsTheTask() throws Exception {
        charger(false);
        ClaudedroidSchedule.Entry entry = entry(ClaudedroidTriggers.POWER);
        entry.daily = false;
        ClaudedroidTriggers.arm(mContext, entry);
        ClaudedroidSchedule.put(mContext, entry);
        look();
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
        charger(true);
        look();
        Intent started = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertEquals(entry.id, started.getStringExtra(ClaudedroidScheduleService.EXTRA_ID));
        assertFalse(ClaudedroidSchedule.find(entry.id).enabled);
        look();
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    /** What the task itself writes in the folder does not start it again. */
    @Test
    public void theTaskDoesNotStartItself() throws Exception {
        File folder = mFolder.getRoot(), first = new File(folder, "first.pdf"), summary = new File(folder, "summary.md");
        ClaudedroidSchedule.Entry entry = entry(ClaudedroidTriggers.FILE);
        entry.folder = folder.getAbsolutePath();
        ClaudedroidTriggers.arm(mContext, entry);
        ClaudedroidSchedule.put(mContext, entry);

        Files.write(first.toPath(), new byte[]{1});
        assertTrue(first.setLastModified(START));
        look();
        Intent started = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertTrue(started.getStringExtra(ClaudedroidScheduleService.EXTRA_MORE).endsWith(":\n- first.pdf"));

        Files.write(summary.toPath(), new byte[]{1});
        assertTrue(summary.setLastModified(START));
        look(); // while it runs
        ClaudedroidTriggers.finished(mContext, entry.id);
        ClaudedroidSchedule.Entry after = ClaudedroidSchedule.find(entry.id);
        assertArrayEquals(new Object[]{"first.pdf", "summary.md"}, after.seen.toArray());
        after.last = START; // long ago
        ClaudedroidSchedule.put(mContext, after);
        look();
        assertNull(shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }
}

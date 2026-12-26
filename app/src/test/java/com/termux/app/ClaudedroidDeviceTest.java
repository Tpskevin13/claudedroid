package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.app.KeyguardManager;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.provider.AlarmClock;

import com.termux.shared.termux.TermuxConstants;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

/** v3.9: the battery, the clipboard, sharing a file and alarms; and what the terminal sends to the chat. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class ClaudedroidDeviceTest {

    private final Application mContext = RuntimeEnvironment.getApplication();

    private JSONObject call(String name, String arguments) throws JSONException {
        return ClaudedroidPhone.callFromPc(mContext, name, new JSONObject(arguments));
    }

    private static String text(JSONObject result) {
        return result.optJSONArray("content").optJSONObject(0).optString("text");
    }

    @Test
    public void withoutTheAccessibilityService() throws JSONException {
        mContext.sendStickyBroadcast(new Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 72).putExtra(BatteryManager.EXTRA_SCALE, 100)
            .putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING).putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_USB)
            .putExtra(BatteryManager.EXTRA_TEMPERATURE, 315));
        String battery = text(call("battery", "{}"));
        assertTrue(battery, battery.startsWith("Charge: 72%, charging (USB)") && battery.contains("31.5 °C") && battery.contains("Battery saver: off"));

        assertFalse(call("copy", "{\"text\":\"hola\"}").optBoolean("isError"));
        ClipboardManager clipboard = (ClipboardManager) mContext.getSystemService(Context.CLIPBOARD_SERVICE);
        assertEquals("hola", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
        assertTrue(call("copy", "{}").optBoolean("isError"));
        assertEquals("hola", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
        assertTrue("the others still need it", text(call("tap", "{\"x\":1,\"y\":1}")).contains("Accessibility"));
    }

    @Test
    public void alarms() throws JSONException {
        assertTrue("no clock app", call("set_alarm", "{\"hour\":7,\"minute\":5}").optBoolean("isError"));
        ComponentName clock = new ComponentName("clock", "clock.Main");
        shadowOf(mContext.getPackageManager()).addActivityIfNotPresent(clock);
        shadowOf(mContext.getPackageManager()).addIntentFilterForActivity(clock, withDefault(new IntentFilter(AlarmClock.ACTION_SET_ALARM)));
        assertFalse(call("set_alarm", "{\"hour\":7,\"minute\":5,\"label\":\"Gym\"}").optBoolean("isError"));
        Intent sent = shadowOf(mContext).getNextStartedActivity();
        assertEquals("7:5 Gym", sent.getIntExtra(AlarmClock.EXTRA_HOUR, -1) + ":" + sent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1) + " " + sent.getStringExtra(AlarmClock.EXTRA_MESSAGE));
        for (String wrong : new String[]{"{}", "{\"hour\":24,\"minute\":0}", "{\"hour\":7}", "{\"hour\":7,\"minute\":60}"})
            assertTrue(wrong, call("set_alarm", wrong).optBoolean("isError"));
        assertNull(shadowOf(mContext).getNextStartedActivity());
    }

    private static IntentFilter withDefault(IntentFilter filter) {
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        return filter;
    }

    @Test
    public void lockedOnlySaysTheBattery() throws JSONException {
        KeyguardManager keyguard = (KeyguardManager) mContext.getSystemService(Context.KEYGUARD_SERVICE);
        shadowOf(keyguard).setKeyguardLocked(true);
        for (String tool : new String[]{"copy", "share_file", "set_alarm"})
            assertTrue(tool, text(call(tool, "{\"text\":\"a\",\"path\":\"a\",\"hour\":1,\"minute\":1}")).contains("locked"));
        assertFalse(call("battery", "{}").optBoolean("isError"));
    }

    /** Accounts and keys are in hidden files. */
    @Test
    public void sharingLeavesHiddenFilesOut() throws JSONException {
        File home = new File(TermuxConstants.TERMUX_HOME_DIR_PATH);
        File key = new File(home, ".ssh/id_test"), file = new File(home, "device-test/a.txt");
        key.getParentFile().mkdirs();
        file.getParentFile().mkdirs();
        ClaudedroidTheme.writeFile(key, "key");
        ClaudedroidTheme.writeFile(file, "text");
        assertTrue(ClaudedroidDevice.isHidden(key));
        assertFalse(ClaudedroidDevice.isHidden(file));
        assertTrue(text(call("share_file", "{\"path\":\"~/.ssh/id_test\"}")).contains("Hidden"));
        assertTrue(text(call("share_file", "{\"path\":\"~/device-test/../.ssh/id_test\"}")).contains("Hidden"));
        assertTrue(text(call("share_file", "{\"path\":\"~/device-test\"}")).contains("no file"));
        assertNull(shadowOf(mContext).getNextStartedActivity());
        key.delete();
        file.delete();
        file.getParentFile().delete();
    }

    /** Every tool has its name in the app, and the new ones ask first. */
    @Test
    public void namesAndPermission() throws JSONException {
        JSONArray tools = ClaudedroidPhone.tools();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < tools.length(); i++) {
            String name = ClaudedroidToolText.PHONE_TOOL + tools.getJSONObject(i).getString("name");
            assertTrue(name, names.add(name));
            assertFalse(name, ClaudedroidToolText.toolLabel(mContext, name).contains("mcp__"));
        }
        assertEquals(13, names.size());
        assertEquals("mcp__phone__screenshot,mcp__phone__read_screen,mcp__phone__list_apps", ClaudedroidPhone.allowedTools(mContext));
    }

    @Test
    public void whatIsApproved() throws JSONException {
        assertEquals("07:05 · Gym", ClaudedroidToolText.describeTool(new JSONObject("{\"hour\":7,\"minute\":5,\"label\":\"Gym\"}")));
        assertEquals("(3, 4)", ClaudedroidToolText.describeTool(new JSONObject("{\"x\":3,\"y\":4}")));
        assertEquals("(1, 2) → (3, 4)", ClaudedroidToolText.describeTool(new JSONObject("{\"x1\":1,\"y1\":2,\"x2\":3,\"y2\":4,\"duration_ms\":300}")));
        assertEquals("~/a.pdf", ClaudedroidToolText.describeTool(new JSONObject("{\"path\":\"" + TermuxConstants.TERMUX_HOME_DIR_PATH.replace("\\", "\\\\") + "/a.pdf\"}")));
        // Another server's tool: its coordinates do not hide what else it does.
        JSONObject other = new JSONObject("{\"x\":3,\"y\":4,\"command\":\"rm -rf ~\"}");
        assertEquals("rm -rf ~", ClaudedroidToolText.describeTool(other));
        ClaudedroidChat.Item item = new ClaudedroidChat.Item(ClaudedroidChat.Type.PERMISSION, "");
        item.input = other;
        assertTrue(item.hasMore());
        item.input = new JSONObject("{\"x\":3,\"y\":4}");
        assertFalse(item.hasMore());
    }

    @Test
    public void theEndOfTheTerminal() {
        assertNull(ClaudedroidText.terminalEnd(null));
        assertNull(ClaudedroidText.terminalEnd(" \n\n "));
        assertEquals("```\n~ $ ls\n\n  no\n```", ClaudedroidText.terminalEnd("\n~ $ ls   \n\n\n\n  no\n\n"));
        assertEquals("~~~~\n```js\n~~~~", ClaudedroidText.terminalEnd("```js"));
        StringBuilder lines = new StringBuilder();
        for (int i = 1; i <= 200; i++) lines.append("line ").append(i).append('\n');
        String end = ClaudedroidText.terminalEnd(lines.toString());
        assertTrue(end, end.startsWith("```\nline 121\n") && end.endsWith("\nline 200\n```"));
        StringBuilder wide = new StringBuilder();
        for (int i = 0; i < 90; i++) wide.append(new String(new char[99]).replace('\0', 'a')).append('\n');
        end = ClaudedroidText.terminalEnd(wide.toString());
        assertTrue(end.length() <= 4010 && end.split("\n")[1].length() == 99);
        assertEquals("one line longer than that", 4008, ClaudedroidText.terminalEnd(new String(new char[9000]).replace('\0', 'b')).length());
    }
}

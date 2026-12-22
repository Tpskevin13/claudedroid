package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.time.Duration;

/** Root and Shizuku commands: nothing runs without the user's OK for that exact command. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidPowerTest {

    private static void approve(String tool, String command) throws Exception {
        ClaudedroidPower.approve("mcp__power__" + tool, new JSONObject().put("command", command));
    }

    @Test
    public void notApproved() {
        assertFalse(ClaudedroidPower.takeApproval("root_shell", "id"));
    }

    @Test
    public void approvedOnceForThatCommandAndTool() throws Exception {
        approve("shizuku_shell", "pm list packages");
        assertFalse(ClaudedroidPower.takeApproval("shizuku_shell", "pm list packages; reboot"));
        assertFalse(ClaudedroidPower.takeApproval("root_shell", "pm list packages"));
        assertTrue(ClaudedroidPower.takeApproval("shizuku_shell", "pm list packages"));
        assertFalse(ClaudedroidPower.takeApproval("shizuku_shell", "pm list packages"));
    }

    @Test
    public void approvalExpires() throws Exception {
        approve("root_shell", "id");
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2));
        assertFalse(ClaudedroidPower.takeApproval("root_shell", "id"));
    }

    @Test
    public void otherToolsAreNotApproved() throws Exception {
        ClaudedroidPower.approve("mcp__phone__root_shell", new JSONObject().put("command", "id"));
        assertFalse(ClaudedroidPower.takeApproval("root_shell", "id"));
    }

    @Test
    public void runsAndReportsTheExitCode() throws Exception {
        assertEquals("out\nerr\n[exit code 3]", ClaudedroidPowerService.exec(10, "sh", "-c", "echo out; echo err >&2; exit 3"));
    }

    @Test
    public void stopsAtTheTimeLimit() throws Exception {
        assertTrue(ClaudedroidPowerService.exec(1, "sh", "-c", "echo start; exec sleep 5").contains("[stopped after 1 s"));
    }
}

package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.provider.Settings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

/** v4.2: the check before installing, and why an installation failed. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidInstallHelpTest {

    private static final long PLENTY = 5_000_000_000L;
    private final Context mContext = RuntimeEnvironment.getApplication();

    private static ClaudedroidInstallProblem why(String log) {
        return ClaudedroidInstallProblem.of(log, true, PLENTY);
    }

    @Test
    public void whatTheInstallerWritesSaysTheReason() {
        assertEquals(ClaudedroidInstallProblem.SPACE, why("dpkg: error: write failed (No space left on device)\n[fail]  base package install failed"));
        assertEquals(ClaudedroidInstallProblem.SPACE, why("E: You don't have enough free space in /data/data/com.termux/files/usr/var/cache/apt/archives/."));
        assertEquals(ClaudedroidInstallProblem.CLOCK, why("curl: (60) SSL certificate problem: certificate is not yet valid"));
        assertEquals(ClaudedroidInstallProblem.CLOCK, why("E: Release file for https://x/InRelease is not valid yet (invalid for another 3d)"));
        assertEquals(ClaudedroidInstallProblem.DAMAGED, why("[fail]  checksum mismatch: expected a, got b"));
        assertEquals(ClaudedroidInstallProblem.START, why("[fail]  Claude Code 2.1.355 crashed during initialization; existing launcher/install retained"));
        assertEquals(ClaudedroidInstallProblem.CONNECTION, why("[fail]  The download timed out (no connection, or under 1 KB/s for 60 s)."));
        assertEquals(ClaudedroidInstallProblem.CONNECTION, why("Err:1 https://packages.termux.dev stable InRelease\n[fail]  apt-get update failed"));
        assertEquals(ClaudedroidInstallProblem.CONNECTION, why("curl: (56) Recv failure: Connection reset by peer"));
        assertEquals(ClaudedroidInstallProblem.OTHER, why("[fail]  patchelf failed to set ELF interpreter"));
        assertEquals(ClaudedroidInstallProblem.OTHER, why(""));
    }

    @Test
    public void thePhoneSaysItToo() {
        assertEquals(ClaudedroidInstallProblem.OFFLINE, ClaudedroidInstallProblem.of("[fail]  apt-get update failed", false, PLENTY));
        assertEquals(ClaudedroidInstallProblem.SPACE, ClaudedroidInstallProblem.of("[fail]  binary download failed", false, 20_000_000L));
    }

    private List<ClaudedroidReady.Line> check(int sdk, boolean arm64, long free, boolean online, boolean metered) {
        return ClaudedroidReady.check(mContext, sdk, arm64, free, online, metered);
    }

    @Test
    public void aGoodPhoneCanInstall() {
        List<ClaudedroidReady.Line> lines = check(31, true, PLENTY, true, false);
        assertEquals(4, lines.size());
        for (ClaudedroidReady.Line line : lines) assertEquals(line.text, ClaudedroidReady.State.OK, line.state);
        assertTrue(ClaudedroidReady.canInstall(lines));
    }

    @Test
    public void whatIsMissingIsSaidWithWhereToSolveIt() {
        assertFalse(ClaudedroidReady.canInstall(check(25, true, PLENTY, true, false)));
        assertFalse(ClaudedroidReady.canInstall(check(31, false, PLENTY, true, false)));
        List<ClaudedroidReady.Line> full = check(31, true, 300_000_000L, true, false);
        assertFalse(ClaudedroidReady.canInstall(full));
        assertEquals(Settings.ACTION_INTERNAL_STORAGE_SETTINGS, full.get(2).settings);
        // The internet can come back while it installs: it warns, and nothing more.
        List<ClaudedroidReady.Line> offline = check(31, true, PLENTY, false, false);
        assertTrue(ClaudedroidReady.canInstall(offline));
        assertEquals(Settings.ACTION_WIFI_SETTINGS, offline.get(3).settings);
        assertEquals(ClaudedroidReady.State.WARNING, check(31, true, PLENTY, true, true).get(3).state);
    }

    @Test
    public void theAppDoesNotAskForWhatItDoesNotUse() throws Exception {
        String manifest = ClaudedroidTheme.readFile(new java.io.File("src/main/AndroidManifest.xml"));
        assertTrue(manifest.contains("android.permission.INTERNET"));
        for (String name : new String[]{"READ_LOGS", "DUMP", "WRITE_SECURE_SETTINGS", "PACKAGE_USAGE_STATS"})
            assertFalse(name, manifest.contains("android.permission." + name + "\""));
    }
}

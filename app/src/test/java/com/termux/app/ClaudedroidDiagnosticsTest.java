package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.ApplicationExitInfo;
import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** v3.3: the report goes to a public issue, so nothing private may be left in it; and answers cut off. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidDiagnosticsTest {

    private static void assertGone(String text, String secret) {
        String redacted = ClaudedroidReport.redact(text, "octocat");
        assertFalse(redacted, redacted.contains(secret));
    }

    @Test
    public void redactsKeys() {
        assertGone("using sk-ant-api03-AbC_123-xyz now", "AbC_123");
        assertGone("remote: ghp_abcdefghij0123456789", "abcdefghij");
        assertGone("github_pat_11ABCDEFG_hijk", "11ABCDEFG");
        assertGone("Authorization: Bearer abc.def-123", "abc.def");
        assertGone("curl -H 'x: bearer abcdef123'", "abcdef123");
        assertGone("ANTHROPIC_API_KEY=short1", "short1");
        assertGone("{\"password\": \"my dog rex\"}", "dog");
        assertGone("jwt eyJhbGciOi.eyJzdWIi.c2lnbmF0", "c2lnbmF0");
        assertGone("id 0f8fad5bd9cb469fa16570867728950e", "0f8fad5b");
    }

    @Test
    public void redactsLinksAndAddresses() {
        assertGone("open https://quiet-river.trycloudflare.com/k/SECRET", "quiet-river");
        assertGone("open https://quiet-river.trycloudflare.com/k/SECRET", "SECRET");
        assertGone("clone https://github.com/octocat/private-repo.git", "private-repo");
        assertGone("clone https://user:pw12@example.com/x", "pw12");
        assertGone("mail someone.else+x@mail.example.org", "someone");
        assertGone("listening on 192.168.100.40:8765", "192.168");
        assertGone("addr fe80::1ff:fe23:4567:890a", "4567");
        assertGone("call +54 9 11 5555-1234", "5555");
        assertGone("Logged in as Octocat", "Octocat");
    }

    @Test
    public void redactsFolderNames() {
        assertGone("cd '/storage/emulated/0/Claudedroid/Mi novia/fotos'", "novia");
        assertGone("open /data/data/com.claudedroid/files/home/projects/secret plan/a.txt", "plan");
        assertGone("ls ~/projects/taxes", "taxes");
        assertGone("ls /sdcard/Download/cv.pdf", "cv.pdf");
    }

    /** What helps to find the problem stays. */
    @Test
    public void keepsUsefulText() {
        for (String line : new String[]{
            "E: Unable to locate package glibc-runner",
            "12:30:45 [claudedroid] downloading the installer",
            "Setting up python (3.12.4-1) ...",
            "2.1.348 (Claude Code)",
            "java.lang.IllegalStateException: proot is not available",
            "\tat com.termux.app.ClaudedroidProcess.startBashIn(ClaudedroidProcess.java:57)",
        }) assertEquals(line, ClaudedroidReport.redact(line, "octocat"));
        assertTrue(ClaudedroidReport.redact("GET https://downloads.claude.ai/a/b?c=d failed").contains("downloads.claude.ai"));
    }

    @Test
    public void reportFitsInTheLink() {
        StringBuilder log = new StringBuilder();
        for (int i = 0; i < 2000; i++) log.append("línea ").append(i).append(" ñandú\n");
        String fitted = ClaudedroidReport.fit("before\n", log.toString().trim(), "\nafter");
        assertTrue(ClaudedroidReport.issueUrl("before\n" + fitted + "\nafter").length() <= ClaudedroidReport.MAX_URL);
        assertTrue(fitted.endsWith("línea 1999 ñandú")); // the end of a log is what matters
        assertTrue(ClaudedroidReport.issueUrlThatFits(log.toString()).length() <= ClaudedroidReport.MAX_URL);
    }

    /** A crash of the version installed before is not this one's. */
    @Test
    public void oldLogsAreLeftOut() throws Exception {
        java.io.File log = java.io.File.createTempFile("crash", ".md");
        ClaudedroidTheme.writeFile(log, "boom");
        long written = log.lastModified();
        assertEquals("boom", ClaudedroidReport.readIfRecent(log, written - 60_000));
        assertEquals("", ClaudedroidReport.readIfRecent(log, written + 60_000));
        assertTrue(log.setLastModified(written - 15 * 24 * 3600_000L));
        assertEquals("", ClaudedroidReport.readIfRecent(log, 0));
        assertTrue(log.delete());
    }

    @Test
    public void cutIsToldOnce() {
        Context context = RuntimeEnvironment.getApplication();
        ClaudedroidDiagnostics.findCut(context);
        assertNull(ClaudedroidDiagnostics.takeUnseenCut(context)); // nothing was running

        ClaudedroidDiagnostics.setBusy(context, true);
        ClaudedroidDiagnostics.setBusy(context, false);
        ClaudedroidDiagnostics.findCut(context);
        assertNull(ClaudedroidDiagnostics.takeUnseenCut(context)); // the answer ended

        ClaudedroidDiagnostics.setBusy(context, true);
        ClaudedroidDiagnostics.findCut(context); // the app starts again
        assertTrue(ClaudedroidDiagnostics.takeUnseenCut(context) != null);
        assertNull(ClaudedroidDiagnostics.takeUnseenCut(context));
        assertTrue(ClaudedroidDiagnostics.recentCut(context) != null); // still in Diagnostics
    }

    @Test
    public void exitReasons() {
        assertEquals(ClaudedroidDiagnostics.Cut.MEMORY, ClaudedroidDiagnostics.cutFor(ApplicationExitInfo.REASON_LOW_MEMORY));
        assertEquals(ClaudedroidDiagnostics.Cut.CRASH, ClaudedroidDiagnostics.cutFor(ApplicationExitInfo.REASON_ANR));
        assertEquals(ClaudedroidDiagnostics.Cut.USER, ClaudedroidDiagnostics.cutFor(ApplicationExitInfo.REASON_USER_REQUESTED));
        assertEquals(ClaudedroidDiagnostics.Cut.SYSTEM, ClaudedroidDiagnostics.cutFor(ApplicationExitInfo.REASON_SIGNALED));
    }

    @Test
    public void spaceLimits() {
        assertEquals(ClaudedroidDiagnostics.State.PROBLEM, ClaudedroidDiagnostics.spaceState(100 * ClaudedroidDiagnostics.MB));
        assertEquals(ClaudedroidDiagnostics.State.WARNING, ClaudedroidDiagnostics.spaceState(500 * ClaudedroidDiagnostics.MB));
        assertEquals(ClaudedroidDiagnostics.State.OK, ClaudedroidDiagnostics.spaceState(5000 * ClaudedroidDiagnostics.MB));
    }
}

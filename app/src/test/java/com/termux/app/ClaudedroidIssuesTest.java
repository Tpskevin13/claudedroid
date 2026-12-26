package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.termux.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;

/** v3.9: pull requests and issues in the Git screen, with what gh answers. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidIssuesTest {

    private static final String LIST = "[{\"author\":{\"id\":\"x\",\"is_bot\":false,\"login\":\"ana\",\"name\":\"\"},\"headRefName\":\"fix-login\",\"isDraft\":true,"
        + "\"number\":12,\"state\":\"OPEN\",\"title\":\"Fix login\",\"updatedAt\":\"2026-12-26T10:10:50Z\",\"url\":\"https://github.com/a/b/pull/12\"},"
        + "{\"author\":{\"login\":\"app/dependabot\"},\"headRefName\":\"d\",\"isDraft\":false,\"number\":9,\"state\":\"MERGED\",\"title\":\"Bump\",\"updatedAt\":\"\",\"url\":\"u\"}]";

    @Test
    public void listsWithNoticesBefore() {
        List<ClaudedroidIssues.Issue> list = ClaudedroidIssues.parseList(true, "A new release of gh is available [2.1]\n" + LIST + "\n");
        assertEquals(2, list.size());
        ClaudedroidIssues.Issue first = list.get(0);
        assertEquals("12 Fix login ana fix-login", first.number + " " + first.title + " " + first.author + " " + first.branch);
        assertTrue(first.isOpen() && first.draft && first.pull);
        assertEquals(1798279850000L, first.updated);
        assertFalse(list.get(1).isOpen());
        assertEquals("a date that is not one", 0, list.get(1).updated);
        assertTrue(ClaudedroidIssues.parseList(false, "[]").isEmpty());
        assertNull(ClaudedroidIssues.parseList(false, "could not connect"));
        assertNull(ClaudedroidIssues.parseList(false, ""));
        assertNull(ClaudedroidIssues.parseList(false, "[{\"number\":1"));
    }

    private static ClaudedroidIssues.Detail detail(String checks) {
        return ClaudedroidIssues.parseDetail(true, "{\"number\":12,\"title\":\"Fix login\",\"state\":\"OPEN\",\"author\":{\"login\":\"ana\"},\"body\":\"<!-- template -->Text\\r\\n\","
            + "\"headRefName\":\"fix\",\"baseRefName\":\"main\",\"additions\":35,\"deletions\":2,\"changedFiles\":3,\"url\":\"u\",\"updatedAt\":\"2026-12-26T10:10:50Z\","
            + "\"comments\":[{\"author\":{\"login\":\"leo\"},\"body\":\"Nice\",\"createdAt\":\"2026-12-26T10:10:50Z\"}],\"statusCheckRollup\":" + checks + "}");
    }

    @Test
    public void oneWithItsChecks() {
        ClaudedroidIssues.Detail detail = detail("[{\"__typename\":\"CheckRun\",\"conclusion\":\"SUCCESS\",\"status\":\"COMPLETED\"},"
            + "{\"conclusion\":\"SKIPPED\"},{\"conclusion\":\"\",\"status\":\"IN_PROGRESS\"},{\"__typename\":\"StatusContext\",\"state\":\"FAILURE\"},{\"state\":\"PENDING\"}]");
        assertEquals("5 1 2", detail.checks + " " + detail.failed + " " + detail.pending);
        assertEquals("main 35 2 3", detail.base + " " + detail.added + " " + detail.removed + " " + detail.files);
        assertEquals("leo", detail.comments.get(0).author);
        assertEquals(0, detail("[]").checks);
        assertEquals("gh says null without checks", 0, detail("null").checks);
        assertNull(ClaudedroidIssues.parseDetail(true, "GraphQL: Could not resolve"));
    }

    @Test
    public void whatGhSays() {
        assertEquals(27, ClaudedroidIssues.madeNumber("\nCreating pull request for x into main in a/b\n\nhttps://github.com/a/b/pull/27\n"));
        assertEquals(5, ClaudedroidIssues.madeNumber("https://github.com/a/b/issues/5"));
        assertEquals(0, ClaudedroidIssues.madeNumber("done"));
        assertEquals("not a number of theirs", 0, ClaudedroidIssues.madeNumber("https://github.com/a/b/issues/99999999999999"));
        ClaudedroidGit.Result gitlab = new ClaudedroidGit.Result(false, "none of the git remotes configured for this repository point to a known GitHub host. "
            + "To tell gh about a new GitHub host, please use `gh auth login`");
        assertTrue(ClaudedroidIssues.isElsewhere(gitlab));
        assertFalse("signing in would not help", gitlab.isSignIn());
        assertTrue(new ClaudedroidGit.Result(false, "To get started with GitHub CLI, please run:  gh auth login").isSignIn());
        assertTrue(new ClaudedroidGit.Result(false, "bash: line 1: gh: command not found").isSignIn());
    }

    private static String texts(View view) {
        StringBuilder text = new StringBuilder();
        if (view instanceof TextView) text.append(((TextView) view).getText()).append('\n');
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) text.append(texts(((ViewGroup) view).getChildAt(i)));
        return text.toString();
    }

    @Test
    public void theScreen() throws Exception {
        String project = ClaudedroidProjects.list(RuntimeEnvironment.getApplication()).get(0).id;
        ClaudedroidIssuesActivity activity = Robolectric.buildActivity(ClaudedroidIssuesActivity.class, new Intent().putExtra("project", project)).setup().get();
        View content = activity.findViewById(android.R.id.content);
        assertTrue("nobody signed in", texts(content).contains(activity.getString(R.string.claudedroid_git_sign_in_text)));

        ReflectionHelpers.setField(activity, "mNote", null);
        ReflectionHelpers.setField(activity, "mList", ClaudedroidIssues.parseList(true, LIST));
        ReflectionHelpers.callInstanceMethod(activity, "fill");
        assertTrue(texts(content), texts(content).contains("Fix login\n#12 · ana · "));

        ReflectionHelpers.setField(activity, "mDetail", detail("[{\"conclusion\":\"FAILURE\"}]"));
        ReflectionHelpers.callInstanceMethod(activity, "fill");
        String shown = texts(content);
        assertTrue(shown, shown.contains("fix → main · +35 −2 · " + activity.getString(R.string.claudedroid_issues_checks_failed)));
        assertTrue(shown.contains("\nText\n") && shown.contains("\nNice\n"));
        assertFalse(shown.contains("template"));

        // What is being written stays until GitHub has it.
        ReflectionHelpers.callInstanceMethod(activity, "askComment", ReflectionHelpers.ClassParameter.from(ClaudedroidIssues.Issue.class, detail("[]").issue));
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        android.app.AlertDialog writing = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        android.widget.Button send = writing.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        send.performClick();
        assertTrue("nothing written", writing.isShowing() && send.isEnabled());
        ReflectionHelpers.callInstanceMethod(activity, "setRunning", ReflectionHelpers.ClassParameter.from(boolean.class, true));
        assertFalse("another command goes on", send.isEnabled());
        ReflectionHelpers.callInstanceMethod(activity, "setRunning", ReflectionHelpers.ClassParameter.from(boolean.class, false));
        assertTrue("it failed: it can be sent again", writing.isShowing() && send.isEnabled());
        writing.dismiss();

        activity.onBackPressed();
        assertFalse("back goes to the list", activity.isFinishing());
        activity.onBackPressed();
        assertTrue(activity.isFinishing());
    }
}

package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.io.File;
import java.util.regex.Pattern;

/**
 * v3.7: every screen opens, in every language and in every theme (not the one of the installation:
 * it would start it). It finds what only fails when a screen is made: a color that a theme does not
 * have, a text whose blanks (%1$s) nobody filled in.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidScreensTest {

    private static final Pattern BLANK = Pattern.compile("%(\\d+\\$)?[ds]|\\{\\{");
    private static final String[] PAGES = {null, ClaudedroidSettingsActivity.SECTION_ACCOUNT, ClaudedroidSettingsActivity.SECTION_CLAUDE,
        ClaudedroidSettingsActivity.SECTION_SECURITY, ClaudedroidSettingsActivity.SECTION_APPEARANCE, ClaudedroidSettingsActivity.SECTION_CHAT,
        ClaudedroidSettingsActivity.SECTION_WORK, ClaudedroidSettingsActivity.SECTION_STORAGE, ClaudedroidSettingsActivity.SECTION_POWER,
        ClaudedroidSettingsActivity.SECTION_ABOUT, ClaudedroidSettingsActivity.SECTION_DRIVE};

    @Rule public final TemporaryFolder mFolder = new TemporaryFolder();
    private final Context mContext = RuntimeEnvironment.getApplication();
    private String mWhere;
    /** What {@link ClaudedroidAudit} finds. */
    private final java.util.Set<String> mFound = new java.util.TreeSet<>();

    @Before
    public void setUp() {
        // As if an update was being downloaded: the About page does not ask GitHub for one.
        ReflectionHelpers.setStaticField(ClaudedroidSettingsActivity.class, "sDownloading", true);
    }

    @After
    public void tearDown() {
        ReflectionHelpers.setStaticField(ClaudedroidSettingsActivity.class, "sDownloading", false);
        ClaudedroidChats.flush();
        ReflectionHelpers.setStaticField(ClaudedroidChat.class, "sInstance", null); // the next test has its own
    }

    @Test
    public void everyLanguage() throws Exception {
        for (String language : ClaudedroidLocale.ALL) openAll(language, ClaudedroidTheme.DARK);
    }

    @Test
    public void everyTheme() throws Exception {
        for (String theme : ClaudedroidTheme.ALL) openAll("en", theme);
    }

    @After
    public void withTalkBackAndLittleSight() {
        assertTrue(String.join("\n", mFound), mFound.isEmpty());
    }

    private void openAll(String language, String theme) throws Exception {
        ClaudedroidLocale.set(mContext, language);
        ClaudedroidTheme.set(mContext, theme);
        mWhere = language + ", " + theme + ": ";

        for (String page : PAGES) close(open(ClaudedroidSettingsActivity.class, ClaudedroidSettingsActivity.EXTRA_SECTION, page));
        for (int step = ClaudedroidSetupActivity.STEP_LANGUAGE; step <= ClaudedroidSetupActivity.STEP_INSTALL; step++)
            close(open(ClaudedroidSetupActivity.class, ClaudedroidSetupActivity.EXTRA_STEP, step));
        loginGuide();
        tools();
        close(open(ClaudedroidDiagnosticsActivity.class, null, null));
        close(open(ClaudedroidLockActivity.class, null, null));
        close(open(ClaudedroidPcActivity.class, null, null));
        close(open(ClaudedroidUsageActivity.class, null, null));
        close(open(ClaudedroidVideoActivity.class, null, null));
        close(open(ClaudedroidWebActivity.class, "url", "http://localhost:3000"));
        close(open(ClaudedroidIssuesActivity.class, "project", ClaudedroidProjects.GENERAL));

        File file = new File(mFolder.getRoot(), "main.py");
        ClaudedroidTheme.writeFile(file, "def main():\n    print(\"Hi\")  # says hi\n");
        close(open(ClaudedroidEditorActivity.class, "file", file.getAbsolutePath()));
        git();
        chat();

        // The panel for a quick question asks for a finished setup: here, without Claude Code.
        ReflectionHelpers.callStaticMethod(ClaudedroidInstaller.class, "setSkipped", ClassParameter.from(Context.class, mContext));
        mContext.getSharedPreferences("claudedroid", Context.MODE_PRIVATE).edit().putBoolean("setup_done", true).apply();
        assertTrue(ClaudedroidWidget.isChatReady(mContext));
        close(open(ClaudedroidQuickAskActivity.class, "text", "Hi"));
    }

    /** A repository with all there can be: conflicts, files of every kind, commits to push and to pull, history. */
    private void git() {
        ActivityController<ClaudedroidGitActivity> screen = open(ClaudedroidGitActivity.class, "project", ClaudedroidProjects.GENERAL);
        ClaudedroidGit.State state = ClaudedroidGit.parse("## main...origin/main [ahead 2, behind 1]\0"
            + "UU both.txt\0 M a.txt\0A  new.txt\0R  to.txt\0from.txt\0 D gone.txt\0?? other/\0"
            + "\u001eabc123\u001fFix the title\u001fAda\u001f1700000000\u001d\u001erefs/heads/main\nrefs/remotes/origin/main\n\u001eorigin\n");
        assertTrue(state.hasConflicts() && state.commits.size() == 1 && state.remotes.size() == 1);
        ReflectionHelpers.setField(screen.get(), "mState", state);
        ReflectionHelpers.callInstanceMethod(screen.get(), "fill");
        look(screen.get().getWindow().getDecorView(), "Git");
        close(screen);
    }

    /** The chat, and the sheets and dialogs that v3.7 adds. */
    /** v4.5: "Which one do I choose?" is the last of the ways to log in, and opens right there. */
    private void loginGuide() {
        ActivityController<ClaudedroidSetupActivity> screen = open(ClaudedroidSetupActivity.class, ClaudedroidSetupActivity.EXTRA_STEP, ClaudedroidSetupActivity.STEP_LOGIN);
        ViewGroup options = screen.get().findViewById(R.id.claudedroid_setup_content);
        View guide = options.getChildAt(options.getChildCount() - 1);
        TextView question = (TextView) options.getChildAt(options.getChildCount() - 2);
        assertEquals(screen.get().getString(R.string.claudedroid_guide_title), question.getText().toString());
        assertEquals(View.GONE, guide.getVisibility());
        question.performClick();
        assertEquals(View.VISIBLE, guide.getVisibility());
        look(screen.get().getWindow().getDecorView(), "login, which one to choose");
        screen.get().onBackPressed();
        assertEquals("Back closes it", View.GONE, guide.getVisibility());
        assertTrue(!screen.get().isFinishing());
        close(screen);
    }

    /** v4.5: each tool has an icon and is under a title, and its whole row ticks it. */
    private void tools() {
        for (ClaudedroidTools.Tool tool : ClaudedroidTools.TOOLS) assertTrue(tool.name, tool.iconRes != 0 && tool.groupRes != 0);
        ActivityController<ClaudedroidSetupActivity> screen = open(ClaudedroidSetupActivity.class, ClaudedroidSetupActivity.EXTRA_STEP, ClaudedroidSetupActivity.STEP_TOOLS);
        ViewGroup list = screen.get().findViewById(R.id.claudedroid_setup_content);
        ViewGroup last = (ViewGroup) list.getChildAt(list.getChildCount() - 1);
        android.widget.CheckBox box = (android.widget.CheckBox) last.getChildAt(2);
        assertTrue(!box.isChecked());
        last.performClick();
        assertTrue(box.isChecked());
        close(screen);
    }

    private void chat() throws Exception {
        ClaudedroidTutorial.setDone(mContext, true);
        mContext.getSharedPreferences("claudedroid_news", Context.MODE_PRIVATE).edit().putInt("seen_version", 1).apply(); // just updated
        java.util.List<ClaudedroidChat.Item> items = ClaudedroidChat.get(mContext).getItems();
        if (items.isEmpty()) {
            items.add(new ClaudedroidChat.Item(ClaudedroidChat.Type.ASSISTANT, "Like this:\n```bash\nnpm install\n```\n```python\nprint(1)\n```"));
            items.add(new ClaudedroidChat.Item(ClaudedroidChat.Type.ERROR, "Credit balance is too low"));
        }
        ActivityController<ClaudedroidChatActivity> screen = open(ClaudedroidChatActivity.class, null, null);
        Activity activity = screen.get();
        lookAtDialog("news");
        android.widget.LinearLayout result = new android.widget.LinearLayout(activity);
        for (String command : new String[]{"npm install", "nano a.txt"}) {
            ReflectionHelpers.callInstanceMethod(screen.get().mMessages, "confirmRun", ClassParameter.from(String.class, command),
                ClassParameter.from(android.widget.LinearLayout.class, result), ClassParameter.from(String.class, "key"));
            lookAtDialog("run " + command);
        }
        ClaudedroidRun run = ClaudedroidRun.start(activity, "key", new java.io.File("."), "npm install"); // there is no proot here: it fails
        run.append("\u001B[31merror\u001B[0m: no such file\n");
        for (int i = 0; i < 300 && run.isRunning(); i++) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertTrue(run.failed());
        result.setOrientation(android.widget.LinearLayout.VERTICAL);
        result.addView(new View(activity));
        ((ViewGroup) activity.findViewById(android.R.id.content)).addView(result);
        ReflectionHelpers.callInstanceMethod(screen.get().mMessages, "showRun", ClassParameter.from(android.widget.LinearLayout.class, result), ClassParameter.from(ClaudedroidRun.class, run));
        ViewGroup box = (ViewGroup) result.getChildAt(1);
        assertTrue(((TextView) box.getChildAt(1)).getText().toString().startsWith("error: no such file"));
        assertEquals(activity.getString(R.string.claudedroid_run_fix), ((TextView) box.getChildAt(2)).getText().toString());
        look(box, "what a command answered");
        ((ViewGroup) result.getParent()).removeView(result);
        ClaudedroidChatMenu menu = ReflectionHelpers.getField(activity, "mMenu");
        ReflectionHelpers.callInstanceMethod(menu, "offerUndo", ClassParameter.from(boolean.class, false));
        look(activity.getWindow().getDecorView(), "chat with code, no balance and undo");
        ReflectionHelpers.callInstanceMethod(menu, "hideUndo");
        ClaudedroidProjects.showPicker(activity, project -> {});
        lookAtDialog("projects");
        ClaudedroidProjects.chooseKind(activity, project -> {});
        lookAtDialog("new project");
        ClaudedroidScheduleSheet.show(activity, null);
        lookAtDialog("tasks");
        ClaudedroidSkills.show((ClaudedroidChatActivity) activity, ClaudedroidProjects.general(mContext));
        lookAtDialog("skills");
        agents(activity);
        for (String trigger : ClaudedroidTriggers.ALL) {
            ClaudedroidSchedule.Entry entry = new ClaudedroidSchedule.Entry();
            entry.prompt = "Summary";
            entry.trigger = trigger;
            entry.folder = TermuxConstants.TERMUX_HOME_DIR_PATH;
            assertTrue(!ClaudedroidScheduleSheet.describe(activity, entry).isEmpty());
            ReflectionHelpers.callStaticMethod(ClaudedroidScheduleSheet.class, "edit", ClassParameter.from(Activity.class, activity),
                ClassParameter.from(ClaudedroidSchedule.Entry.class, entry), ClassParameter.from(Runnable.class, null));
            lookAtDialog("a task by " + trigger);
        }
        close(screen);
    }

    /** v4.1: the two buttons of the message box, and the panel with a workflow at work and an agent that failed. */
    private void agents(Activity activity) throws Exception {
        ClaudedroidModels.save(new org.json.JSONArray("[{value:default,displayName:Default,description:'Opus 5.6 · Best',supportsEffort:true,supportedEffortLevels:[low,medium,high,xhigh,max]}]"));
        ClaudedroidChat chat = ClaudedroidChat.get(mContext);
        chat.setUltracode(true);
        for (String message : new String[]{
            "{subtype:task_started,task_id:a,task_type:local_agent,description:'Look for bugs'}", "{subtype:task_notification,task_id:a,status:failed}",
            "{subtype:task_started,task_id:w,task_type:local_workflow,description:'Review'}",
            "{subtype:task_progress,task_id:w,usage:{total_tokens:9000,tool_uses:3,duration_ms:9000},workflow_progress:["
                + "{type:workflow_agent,index:1,label:bugs,phaseTitle:Find,state:done,startedAt:1,durationMs:5000,tokens:9000,toolCalls:3,resultPreview:'None'},"
                + "{type:workflow_agent,index:2,label:texts,phaseTitle:Find,state:progress,startedAt:1,lastToolName:Read},"
                + "{type:workflow_agent,index:3,label:check,phaseTitle:Check,state:start}]}"})
            chat.getAgents().handle(new org.json.JSONObject(message));
        ReflectionHelpers.callInstanceMethod(activity, "updateModel");
        look(activity.getWindow().getDecorView(), "chat with Ultracode");
        for (int button : new int[]{R.id.claudedroid_chat_model, R.id.claudedroid_chat_effort}) {
            activity.findViewById(button).performClick();
            lookAtDialog("model or effort");
        }
        // The bar of Ultracode is turned off and on, and the panel stays open, of the same size.
        activity.findViewById(R.id.claudedroid_chat_effort).performClick();
        Dialog dialog = ShadowDialog.getLatestDialog();
        ClaudedroidUltracodeBar bar = bar((ViewGroup) dialog.getWindow().getDecorView());
        for (boolean on : new boolean[]{false, true}) {
            int height = bar.getHeight();
            bar.performClick();
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1));
            assertTrue(dialog.isShowing());
            assertEquals(on, bar.isOn());
            assertEquals(on, chat.isUltracode());
            look(dialog.getWindow().getDecorView(), "effort, Ultracode " + on);
            if (height > 0) assertEquals(height, bar.getHeight());
        }
        dialog.dismiss();
        ClaudedroidAgentsPanel.show(activity, chat);
        lookAtDialog("agents");
        chat.setUltracode(false);
        chat.getAgents().clear();
    }

    private static ClaudedroidUltracodeBar bar(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof ClaudedroidUltracodeBar) return (ClaudedroidUltracodeBar) child;
            ClaudedroidUltracodeBar found = child instanceof ViewGroup ? bar((ViewGroup) child) : null;
            if (found != null) return found;
        }
        return null;
    }

    /** The rules of a project, and a request with more lines than its card shows: there is a way to read all of it. */
    @Test
    public void safeModeAndLongRequests() throws Exception {
        for (String language : ClaudedroidLocale.ALL) {
            ClaudedroidLocale.set(mContext, language);
            mWhere = language + ": ";
            ClaudedroidTutorial.setDone(mContext, true);
            ActivityController<ClaudedroidChatActivity> screen = open(ClaudedroidChatActivity.class, null, null);
            ClaudedroidRules.show(screen.get(), ClaudedroidProjects.general(mContext), () -> {});
            lookAtDialog("safe mode");
            assertEquals(View.GONE, more(screen.get(), "ls").getVisibility());
            TextView more = (TextView) more(screen.get(), "1\n2\n3\n4\n5\n6\n7\n8\nrm -rf ~");
            assertEquals(View.VISIBLE, more.getVisibility());
            // "Allow" shows all of it the first time, and only then allows it.
            org.robolectric.shadows.ShadowDialog.reset();
            View allow = button((ViewGroup) more.getParent(), screen.get().getString(R.string.claudedroid_chat_allow));
            allow.performClick();
            assertNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog());
            assertEquals(ClaudedroidChat.PENDING, mAsked.permission);
            allow.performClick();
            assertEquals(ClaudedroidChat.ALLOWED, mAsked.permission);
            close(screen);
        }
    }

    /** The last request made by {@link #more}. */
    private ClaudedroidChat.Item mAsked;

    private static View button(ViewGroup card, String text) {
        for (int i = 0; i < card.getChildCount(); i++) {
            View child = card.getChildAt(i);
            if (child instanceof android.widget.Button && ((TextView) child).getText().toString().equals(text)) return child;
            View inside = child instanceof ViewGroup ? button((ViewGroup) child, text) : null;
            if (inside != null) return inside;
        }
        return null;
    }

    /** "See all" in the card of a request to run a command. */
    private View more(ClaudedroidChatActivity activity, String command) throws Exception {
        ClaudedroidChat.Item item = new ClaudedroidChat.Item(ClaudedroidChat.Type.PERMISSION, command);
        item.tool = item.toolName = "Bash";
        item.input = new org.json.JSONObject().put("command", command);
        mAsked = item;
        ClaudedroidChat.get(mContext).getItems().add(item); // it is answered in the chat it is in
        ViewGroup card = ReflectionHelpers.callInstanceMethod(activity.mMessages, "createPermissionCard", ClassParameter.from(ClaudedroidChat.Item.class, item));
        for (int i = 0; i < card.getChildCount(); i++)
            if (card.getChildAt(i) instanceof TextView && ((TextView) card.getChildAt(i)).getText().toString().equals(activity.getString(R.string.claudedroid_chat_permission_more)))
                return card.getChildAt(i);
        throw new AssertionError("No button to read all of it");
    }

    // ---------------------------------------------------------------- helpers

    private <T extends Activity> ActivityController<T> open(Class<T> screen, String extra, Object value) {
        Intent intent = new Intent(mContext, screen);
        if (value instanceof Integer) intent.putExtra(extra, (Integer) value);
        else if (value != null) intent.putExtra(extra, (String) value);
        String name = screen.getSimpleName() + (value == null ? "" : " " + value);
        try {
            ActivityController<T> controller = Robolectric.buildActivity(screen, intent).create().start();
            if (screen != (Class<?>) ClaudedroidDiagnosticsActivity.class) controller.resume(); // its checks are of a phone, and use the network
            controller.visible();
            assertEquals(mWhere + name, ClaudedroidLocale.getChosen(mContext), controller.get().getString(R.string.claudedroid_language_code));
            look(controller.get().getWindow().getDecorView(), name);
            return controller;
        } catch (RuntimeException e) {
            throw new AssertionError(mWhere + name, e);
        }
    }

    private static void close(ActivityController<?> screen) {
        shadowOf(Looper.getMainLooper()).idle();
        screen.pause().stop().destroy();
    }

    private void lookAtDialog(String name) {
        shadowOf(Looper.getMainLooper()).idle(); // it is in its window
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertTrue(mWhere + name, dialog != null && dialog.isShowing());
        look(dialog.getWindow().getDecorView(), name);
        dialog.dismiss();
    }

    /** Measures and draws it, as the phone does, and reads its texts. */
    private void look(View root, String name) {
        root.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 720, 1600);
        root.draw(new Canvas(Bitmap.createBitmap(720, 1600, Bitmap.Config.ARGB_8888)));
        assertTrue(mWhere + name + " is empty", read(root, name) > 0);
        ClaudedroidAudit.look(root, mWhere + name, mFound);
    }

    private int read(View view, String name) {
        int texts = 0;
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            for (CharSequence said : new CharSequence[]{text.getText(), text.getHint(), text.getContentDescription()}) {
                if (said == null || said.length() == 0) continue;
                assertTrue(mWhere + name + ": " + said, !BLANK.matcher(said).find());
                texts++;
            }
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) texts += read(((ViewGroup) view).getChildAt(i), name);
        return texts;
    }
}

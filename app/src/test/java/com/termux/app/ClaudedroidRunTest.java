package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.List;

/** v4.4: the Run and Copy buttons, Undo, no balance left, and what v4.3 brought without tests. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class)
public class ClaudedroidRunTest {

    private final Context mContext = RuntimeEnvironment.getApplication();
    private ClaudedroidChat mChat;

    @Before
    public void setUp() {
        ClaudedroidLocale.set(mContext, "en");
        ClaudedroidChats.flush();
        ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL).delete(); // of an earlier test
        ClaudedroidProjects.deleteHistory(ClaudedroidProjects.GENERAL);
        startApp();
        mChat.emptyTrash();
        ClaudedroidPlan.forget(mContext);
        TermuxActivity.takeCommand();
    }

    private void startApp() {
        ClaudedroidChats.flush();
        ReflectionHelpers.setStaticField(ClaudedroidChat.class, "sInstance", null);
        mChat = ClaudedroidChat.get(mContext);
    }

    private void receive(String json) throws Exception {
        ReflectionHelpers.callInstanceMethod(mChat, "handle", ClassParameter.from(JSONObject.class, new JSONObject(json)));
    }

    private ClaudedroidChat.Item last() {
        List<ClaudedroidChat.Item> items = mChat.getItems();
        return items.get(items.size() - 1);
    }

    // ---------------------------------------------------------------- the blocks of a message

    @Test
    public void findsTheBlocksOfAMessage() {
        List<ClaudedroidCodeBlock> blocks = ClaudedroidCodeBlock.in("Do this:\n```bash\ncd app\nnpm install\n```\nand\n\n"
            + "1. In a list:\n   ```python\n   def f():\n       pass\n   ```\n~~~\nls\n~~~\n```json\n{}\n```\n```\n\n```\n```sh\nnot closed yet");
        assertEquals(4, blocks.size());
        assertEquals("cd app\nnpm install", blocks.get(0).command());
        assertEquals("cd app …", blocks.get(0).title());
        assertEquals("the list's margin is not code", "def f():\n    pass", blocks.get(1).code);
        assertNull("python is not for the terminal", blocks.get(1).command());
        assertEquals("ls", blocks.get(2).command());
        assertNull(blocks.get(3).command());
    }

    @Test
    public void aBlockInsideAnotherIsPartOfIt() {
        List<ClaudedroidCodeBlock> blocks = ClaudedroidCodeBlock.in("````markdown\n```bash\nrm -rf x\n```\n````");
        assertEquals(1, blocks.size());
        assertNull(blocks.get(0).command());
        assertEquals("```bash\nrm -rf x\n```", blocks.get(0).code);
    }

    @Test
    public void ofATerminalOnlyWhatWasTyped() {
        ClaudedroidCodeBlock block = ClaudedroidCodeBlock.in("```console\n$ echo a \\\n  b\na b\n$ ls\nfile.txt\n```").get(0);
        assertEquals("echo a \\\n  b\nls", block.command());
    }

    // ---------------------------------------------------------------- the command never comes from outside

    @Test
    public void theCommandIsNotInTheIntent() {
        Activity chat = Robolectric.buildActivity(Activity.class).create().get();
        TermuxActivity.run(chat, "ls", "/folder");
        Intent intent = shadowOf(chat).getNextStartedActivity();
        assertNull("what any app could send", intent.getExtras());
        assertEquals("ls", TermuxActivity.takeCommand()[0]);
        assertNull("only once", TermuxActivity.takeCommand());
        TermuxActivity.run(chat, "ls", "/folder");
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(1));
        assertNull("nobody expects it anymore", TermuxActivity.takeCommand());
    }

    // ---------------------------------------------------------------- no balance left, and the model

    @Test
    public void noBalanceIsSaidInTheUsersLanguage() throws Exception {
        String error = "Credit balance is too low · Add funds: clau.de/add-funds";
        receive(new JSONObject().put("type", "result").put("subtype", "success").put("is_error", true).put("result", error).toString());
        assertEquals(ClaudedroidChat.Type.ERROR, last().type);
        assertEquals("the original stays", error, last().text.toString());
        ClaudedroidLocale.set(mContext, "es");
        assertTrue(ClaudedroidChat.errorText(mContext, error).startsWith("Tu cuenta de Claude se quedó sin saldo"));
        assertEquals("another error", ClaudedroidChat.errorText(mContext, "another error"));
        JSONObject web = ClaudedroidWebState.state(mContext, mChat, -1);
        assertTrue(web.toString(), web.toString().contains("sin saldo"));
    }

    @Test
    public void theModelOfAnAccountThatPaysForWhatItUses() throws Exception {
        ClaudedroidModels.save(new JSONArray().put(new JSONObject().put("value", "default").put("displayName", "Default (recommended)")
            .put("description", "Use the default model (currently Opus 5.5 (1M context)) · $5/$25 per Mtok")));
        assertEquals("Opus 5.5 (1M context)", ClaudedroidModels.getName("default"));
        assertEquals("Opus 5.5 (1M context) · $5/$25 per Mtok", ClaudedroidModels.list().get(0).description);
        assertEquals("Opus 5.6", ClaudedroidModels.plain("Use the default model (currently Opus 5.6)"));
        assertEquals("Opus 5.5 · For complex work", ClaudedroidModels.plain("Opus 5.5 · For complex work"));
    }

    // ---------------------------------------------------------------- undo

    @Test
    public void undoBringsBackTheOpenChat() {
        assertFalse(mChat.send("hello", new java.util.ArrayList<>(), new java.util.ArrayList<>())); // there is no Claude Code here
        ClaudedroidChats.Saved open = null;
        for (ClaudedroidChats.Saved chat : mChat.getChats(ClaudedroidProjects.GENERAL, false)) if (mChat.isOpen(chat)) open = chat;
        assertNotNull(open);
        assertTrue(mChat.delete(open));
        assertTrue(mChat.getItems().isEmpty());
        assertEquals(1, mChat.countTrash());
        assertTrue(mChat.canUndoDelete());
        ClaudedroidChats.Saved back = mChat.undoDelete();
        assertNotNull(back);
        assertEquals(0, mChat.countTrash());
        assertNull(mChat.openChat(back));
        assertEquals("hello", mChat.getItems().get(0).text.toString());
        assertFalse("only once", mChat.canUndoDelete());
        assertNull(mChat.undoDelete());
    }

    // ---------------------------------------------------------------- of v4.3

    @Test
    public void codeHasColors() {
        int[] colors = ClaudedroidCode.colors(false);
        Spanned code = (Spanned) ClaudedroidCode.highlight("python", "return 1 # one", colors);
        ForegroundColorSpan[] spans = code.getSpans(0, code.length(), ForegroundColorSpan.class);
        assertEquals(3, spans.length);
        assertEquals(colors[ClaudedroidCode.KEYWORD], code.getSpans(0, 1, ForegroundColorSpan.class)[0].getForegroundColor());
        assertEquals(colors[ClaudedroidCode.COMMENT], code.getSpans(10, 11, ForegroundColorSpan.class)[0].getForegroundColor());
        assertEquals("plain text", ClaudedroidCode.highlight(null, "plain text", colors).toString());
    }

    @Test
    public void tellsWhenThePlanIsBack() throws Exception {
        long resets = System.currentTimeMillis() + 3_600_000;
        JSONObject full = new JSONObject().put("status", "rejected").put("rateLimitType", "five_hour").put("resetsAt", resets / 1000);
        ClaudedroidPlan.read(mContext, full);
        AlarmManager alarms = (AlarmManager) mContext.getSystemService(Context.ALARM_SERVICE);
        assertEquals(resets / 1000 * 1000, ClaudedroidPlan.blockedUntil(mContext));
        assertEquals(resets / 1000 * 1000, shadowOf(alarms).getNextScheduledAlarm().triggerAtTime);

        NotificationManager notifications = (NotificationManager) mContext.getSystemService(Context.NOTIFICATION_SERVICE);
        notifications.cancelAll();
        ClaudedroidPlan.back(mContext);
        assertEquals("not yet", 0, shadowOf(notifications).size());
        mContext.getSharedPreferences("claudedroid_plan", Context.MODE_PRIVATE).edit().putLong("five_hour_resets", System.currentTimeMillis() - 1000).commit();
        new ClaudedroidScheduleReceiver().onReceive(mContext, new Intent(ClaudedroidPlan.ACTION_BACK));
        assertEquals(1, shadowOf(notifications).size());
    }

    @Test
    public void goesOnByItselfOnlyWhenAsked() throws Exception {
        for (boolean on : new boolean[]{false, true}) {
            ClaudedroidOptions.setPlanBackContinue(mContext, on);
            ReflectionHelpers.setField(mChat, "mSessionId", "s1");
            long resets = System.currentTimeMillis() / 1000 + 3600;
            receive("{type:rate_limit_event,rate_limit_info:{status:rejected,rateLimitType:five_hour,resetsAt:" + resets + "}}");
            receive("{type:result,subtype:success,is_error:true,result:'You have hit your limit'}");
            int before = mChat.getItems().size();
            mChat.continueIfPlanBack();
            assertEquals("the plan is not back", before, mChat.getItems().size());
            mContext.getSharedPreferences("claudedroid_plan", Context.MODE_PRIVATE).edit().putLong("five_hour_resets", System.currentTimeMillis() - 1000).commit();
            mChat.continueIfPlanBack();
            assertEquals(on, mChat.getItems().size() > before);
        }
        ClaudedroidOptions.setPlanBackContinue(mContext, false);
    }

    @Test
    public void invitesToReviewOnceAfterSomeDays() {
        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        android.content.SharedPreferences prefs = mContext.getSharedPreferences("claudedroid_review", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        for (int i = 0; i < 8; i++) ClaudedroidReview.maybeInvite(activity);
        assertNull("the first day, never", ShadowDialog.getLatestDialog());
        prefs.edit().putLong("first", System.currentTimeMillis() - 4L * 24 * 60 * 60 * 1000).commit();
        ClaudedroidReview.maybeInvite(activity);
        assertNotNull(ShadowDialog.getLatestDialog());
        ShadowDialog.reset();
        ClaudedroidReview.maybeInvite(activity);
        assertNull("only once", ShadowDialog.getLatestDialog());
    }

    @Test
    public void explainsPlayProtectOnceBeforeUpdating() {
        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        mContext.getSharedPreferences("claudedroid_play_protect", Context.MODE_PRIVATE).edit().clear().commit();
        int[] installs = {0};
        ClaudedroidPlayProtect.beforeInstall(activity, () -> installs[0]++);
        assertEquals("first it is explained", 0, installs[0]);
        ((android.app.AlertDialog) ShadowDialog.getLatestDialog()).getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(1, installs[0]);
        ClaudedroidPlayProtect.beforeInstall(activity, () -> installs[0]++);
        assertEquals("straight away", 2, installs[0]);
    }
}

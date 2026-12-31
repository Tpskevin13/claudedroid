package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** v4.1: each chat's model, effort and Ultracode; the agents' panel, the plan's limits and "Improve my message". */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = android.app.Application.class, qualifiers = "en")
public class ClaudedroidTeamTest {

    private final Context mContext = RuntimeEnvironment.getApplication();
    private ClaudedroidChat mChat;

    @Before
    public void setUp() throws Exception {
        ClaudedroidChats.flush();
        ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL).delete();
        ClaudedroidModels.save(new JSONArray("[{value:default,displayName:Default,description:'Opus 5.6 · Best',supportsEffort:true,supportedEffortLevels:[low,medium,high,xhigh,max]},"
            + "{value:opus,displayName:'Opus 5.6',supportsEffort:true,supportedEffortLevels:[low,medium,high,xhigh,max]},"
            + "{value:sonnet,displayName:'Sonnet 5.6',supportsEffort:true,supportedEffortLevels:[low,medium,high,xhigh,max]},"
            + "{value:old,displayName:'Opus 4.6',supportsEffort:true,supportedEffortLevels:[low,medium,high,max]},"
            + "{value:'haiku-4-5',displayName:'Haiku 4.5'}]"));
        ClaudedroidModels.setDefault(mContext, "default");
        ClaudedroidModels.setDefaultEffort(mContext, "");
        ClaudedroidPlan.forget(mContext);
        open();
    }

    /** The app opens: what the chat has is what was saved. */
    private void open() throws Exception {
        ClaudedroidChats.flush();
        field("sInstance").set(null, null);
        mChat = ClaudedroidChat.get(mContext);
    }

    private static Field field(String name) throws Exception {
        Field field = ClaudedroidChat.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private void receive(String json) throws Exception {
        Method method = ClaudedroidChat.class.getDeclaredMethod("handle", JSONObject.class);
        method.setAccessible(true);
        method.invoke(mChat, new JSONObject(json));
    }

    // ---------------------------------------------------------------- model, effort, Ultracode

    @Test
    public void eachChatKeepsItsModelAndEffort() throws Exception {
        mChat.setModel("opus");
        mChat.setEffort("high");
        mChat.setUltracode(true);
        assertTrue(mChat.isOwnModel());
        open();
        assertEquals("opus", mChat.getModel());
        assertEquals("high", mChat.getEffort());
        assertTrue(mChat.isUltracode());
        // The new ones start with what Settings says, and without Ultracode.
        assertEquals("default", ClaudedroidModels.getDefault(mContext));
        mChat = mChat.clear();
        assertEquals("default", mChat.getModel());
        assertEquals("", mChat.getEffort());
        assertFalse(mChat.isUltracode());
    }

    @Test
    public void aChatFromBeforeHasTheOneOfTheNewOnes() throws Exception {
        ClaudedroidModels.setDefault(mContext, "sonnet");
        ClaudedroidModels.setDefaultEffort(mContext, "low");
        ClaudedroidTheme.writeFile(ClaudedroidProjects.getChatFile(ClaudedroidProjects.GENERAL), "{session_id:s1,mode:0,title:x,items:[]}");
        open();
        assertEquals("sonnet", mChat.getModel());
        assertEquals("low", mChat.getEffort());
    }

    @Test
    public void settingsChangeTheOpenChatOnlyWhileItIsNew() throws Exception {
        ClaudedroidChat.setDefaultModel(mContext, "sonnet");
        assertEquals("sonnet", mChat.getModel());
        receive("{type:assistant,uuid:u,message:{id:m,content:[{type:text,text:hi}]}}");
        ClaudedroidChat.setDefaultModel(mContext, "opus");
        assertEquals("sonnet", mChat.getModel());
        mChat.useModelInNewChats();
        assertEquals("sonnet", ClaudedroidModels.getDefault(mContext));
        assertFalse(mChat.isOwnModel());
    }

    @Test
    public void whatWasChosenInANewChatStays() {
        mChat.setModel("opus");
        ClaudedroidChat.setDefaultEffort(mContext, "low");
        ClaudedroidChat.setDefaultModel(mContext, "sonnet");
        assertEquals("opus", mChat.getModel());
        assertEquals("low", mChat.getEffort());
    }

    @Test
    public void aModelWithoutTheEffortDoesNotGetIt() {
        mChat.setModel("opus");
        mChat.setEffort("xhigh");
        mChat.setUltracode(true);
        mChat.setModel("old"); // it has efforts, but not that one, and Ultracode needs it
        assertEquals("", mChat.getEffort());
        assertFalse(mChat.hasUltracode());
        assertFalse(mChat.isUltracode());
        mChat.setModel("opus"); // and it was not forgotten
        assertEquals("xhigh", mChat.getEffort());
        assertTrue(mChat.isUltracode());
        assertEquals(Arrays.asList("--model", "opus", "--effort", "xhigh"), ClaudedroidModels.claudeArguments("opus", "xhigh"));
        assertEquals(Arrays.asList("--model", "haiku-4-5"), ClaudedroidModels.claudeArguments("haiku-4-5", "high"));
        assertEquals(Collections.emptyList(), ClaudedroidModels.claudeArguments("default", ""));
    }

    @Test
    public void ultracodeGoesWithTheProjectsRules() throws Exception {
        String project = ClaudedroidProjects.GENERAL;
        ClaudedroidRules.set(mContext, project, Collections.emptyList());
        assertTrue(ClaudedroidRules.claudeArguments(mContext, project, false).isEmpty());
        ClaudedroidRules.set(mContext, project, Collections.singletonList(ClaudedroidRules.Rule.PUBLISH));
        List<String> arguments = ClaudedroidRules.claudeArguments(mContext, project, true);
        ClaudedroidRules.forget(mContext, project);
        assertEquals("only one --settings: Claude Code takes the last", 2, arguments.size());
        JSONObject settings = new JSONObject(arguments.get(1));
        assertTrue(settings.getBoolean("ultracode") && settings.getBoolean("enableWorkflows"));
        assertTrue(settings.getJSONObject("permissions").getJSONArray("deny").length() > 0);
    }

    @Test
    public void theWebPageHasTheChatsOwn() throws Exception {
        mChat.setModel("opus");
        mChat.setEffort("low");
        mChat.setUltracode(true);
        JSONObject state = ClaudedroidWebState.state(mContext, mChat, -1);
        assertEquals("Opus 5.6", state.getString("modelName"));
        assertEquals("low", state.getString("effort"));
        assertTrue(state.getBoolean("ultracode"));
        mChat.setModel("haiku-4-5");
        JSONObject options = ClaudedroidWebState.options(mChat);
        assertEquals(0, options.getJSONArray("efforts").length());
        assertFalse(options.getBoolean("ultracode"));
    }

    // ---------------------------------------------------------------- agents

    private static final String AGENT = "{type:workflow_agent,index:%d,label:'%s',phaseTitle:Review,model:haiku,state:%s,%s promptPreview:'look'}";

    private static String progress(String subtype, String agents, String more) {
        return "{type:system,subtype:" + subtype + ",task_id:w1,tool_use_id:t1,summary:'Two agents',last_tool_name:one,"
            + "usage:{total_tokens:44613,tool_uses:3,duration_ms:1557},workflow_progress:[{type:workflow_phase,index:1,title:Review}," + agents + "]" + more + "}";
    }

    @Test
    public void theTeamOfAWorkflow() throws Exception {
        receive("{type:system,subtype:background_tasks_changed,tasks:[{task_id:w1,task_type:local_workflow,description:'Two agents'}]}");
        receive("{type:system,subtype:task_started,task_id:w1,tool_use_id:t1,description:'Two agents',task_type:local_workflow}");
        ClaudedroidAgents agents = mChat.getAgents();
        assertEquals(1, agents.count());
        String waiting = String.format(AGENT, 2, "two", "start", "queuedAt:5,");
        receive(progress("task_progress", String.format(AGENT, 1, "one", "progress", "startedAt:5,tokens:44613,toolCalls:3,lastToolName:Read,") + "," + waiting, ""));
        assertEquals(2, agents.count());
        assertEquals(0, agents.ended());
        ClaudedroidAgents.Team team = agents.list().get(0);
        assertEquals(ClaudedroidAgents.State.WORKING, team.agents.get(1).state);
        assertEquals("Read", team.agents.get(1).doing);
        assertEquals("it has not started yet", ClaudedroidAgents.State.WAITING, team.agents.get(2).state);
        // Only one of them, and only the count of the other's tools.
        receive(progress("task_progress", String.format(AGENT, 1, "one", "done", "startedAt:5,tokens:50000,durationMs:900,resultPreview:'all good',"),
            ",workflow_agent_tool_calls:[{index:2,toolCalls:4}]"));
        assertEquals(1, agents.ended());
        assertEquals("all good", team.agents.get(1).result);
        assertEquals(4, team.agents.get(2).tools);
        // The answer that started it ends: the team goes on.
        receive("{type:result,subtype:success,result:ok}");
        assertTrue(agents.isWorking());
        receive("{type:system,subtype:task_updated,task_id:w1,patch:{status:completed}}");
        receive(progress("task_notification", String.format(AGENT, 2, "two", "done", "startedAt:6,"), ",status:completed"));
        assertFalse(agents.isWorking());
        assertEquals(ClaudedroidAgents.State.DONE, team.state);
        assertEquals(1557, team.time());
    }

    @Test
    public void whatIsStoppedDoesNotStayAtWork() throws Exception {
        receive("{type:system,subtype:task_started,task_id:a1,description:'Look for bugs',task_type:local_agent}");
        receive("{type:system,subtype:task_started,task_id:b1,description:'npm test',task_type:local_bash}");
        assertEquals("a command is not an agent", 1, mChat.getAgents().count());
        assertTrue(mChat.getAgents().isWorking());
        receive("{type:result,subtype:success,result:ok}"); // it was not in the background
        assertFalse(mChat.getAgents().isWorking());
        assertEquals(ClaudedroidAgents.State.FAILED, mChat.getAgents().list().get(0).state);
        mChat = mChat.clear();
        assertEquals(0, mChat.getAgents().count());
    }

    // ---------------------------------------------------------------- the plan's limits

    private static String limits(double hours, double week, long resets) {
        return "{type:rate_limit_event,rate_limit_info:{status:allowed,rateLimitType:five_hour,resetsAt:" + resets + ",unifiedWindows:{"
            + "five_hour:{utilization:" + hours + ",resetsAt:" + resets + ",status:allowed},seven_day:{utilization:" + week + ",resetsAt:" + (resets + 90_000) + ",status:allowed}}}}";
    }

    @Test
    public void showsBothLimitsAndTellsOnceWhenLittleIsLeft() throws Exception {
        assertNull(ClaudedroidPlan.summary(mContext));
        long resets = System.currentTimeMillis() / 1000 + 3600;
        receive(limits(0.16, 0.28, resets));
        assertEquals("72% of your plan left", ClaudedroidPlan.summary(mContext));
        assertNull(ClaudedroidPlan.near(mContext));
        assertEquals(0, mChat.getItems().size());
        receive(limits(0.81, 0.3, resets));
        receive(limits(0.84, 0.3, resets + 20)); // the same window, told a little different
        assertEquals("once for each mark", 1, mChat.getItems().size());
        assertTrue(ClaudedroidPlan.near(mContext).startsWith("5-hour limit: 16% left"));
        receive(limits(0.96, 0.3, resets));
        assertEquals(2, mChat.getItems().size());
        receive(limits(0.82, 0.3, resets + 18_000)); // it started over, and it is near again
        assertEquals(3, mChat.getItems().size());
    }

    @Test
    public void theCommandsListHasNoInternalOnes() {
        assertTrue(ClaudedroidChatCommands.isInternal(new ClaudedroidModels.Command("__remote-workflow", "Run the workflow script")));
        assertTrue(ClaudedroidChatCommands.isInternal(new ClaudedroidModels.Command("agents", "(removed) Ask Claude to create subagents")));
        assertTrue(ClaudedroidChatCommands.isInternal(new ClaudedroidModels.Command("extra-usage", "Renamed to /usage-credits")));
        ClaudedroidModels.Command compact = new ClaudedroidModels.Command("compact", "Free up context");
        assertEquals(false, ClaudedroidChatCommands.isInternal(compact));
        assertEquals("Summarizes the chat to make room", mContext.getString(ClaudedroidChatCommands.explain(compact.name)));
        assertEquals("a command of the user keeps its own text", 0, ClaudedroidChatCommands.explain("my-command"));
        assertEquals("one two", ClaudedroidChatCommands.brief("one\n\n  two"));
    }

    @Test
    public void theDetailsUpdateWhatTheChipSays() throws Exception {
        receive(limits(0.45, 0.31, System.currentTimeMillis() / 1000 + 3600));
        assertEquals("55% of your plan left", ClaudedroidPlan.summary(mContext));
        java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.ROOT);
        iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        String resets = iso.format(new java.util.Date(System.currentTimeMillis() + 3_600_000)) + ".5+00:00";
        ClaudedroidPlan.readUsage(mContext, new org.json.JSONObject().put("five_hour", new org.json.JSONObject().put("utilization", 60).put("resets_at", resets))
            .put("seven_day", org.json.JSONObject.NULL));
        assertEquals("40% of your plan left", ClaudedroidPlan.summary(mContext));
        assertEquals("what it does not say stays", 31, ClaudedroidPlan.used(mContext, ClaudedroidPlan.WEEK));
        ClaudedroidPlan.readUsage(mContext, null); // with an API key
        assertEquals("40% of your plan left", ClaudedroidPlan.summary(mContext));
    }

    @Test
    public void aLimitThatStartedOverIsNotShown() throws Exception {
        long now = System.currentTimeMillis() / 1000;
        receive(limits(0.9, 0.5, now - 10));
        assertEquals("50% of your plan left", ClaudedroidPlan.summary(mContext));
        assertNull(ClaudedroidPlan.near(mContext));
        receive(limits(1.02, 0.996, now + 60)); // over it, when the account pays for more; and almost
        assertTrue(ClaudedroidPlan.summary(mContext).startsWith("Your plan ran out · Back: "));
        ClaudedroidPlan.forget(mContext);
        // Older versions say only the one that matters, as a percentage; and one that is over says nothing else.
        receive("{type:rate_limit_event,rate_limit_info:{status:allowed_warning,rateLimitType:seven_day,utilization:88,resetsAt:" + (now + 60) + "}}");
        assertEquals(88, ClaudedroidPlan.used(mContext, ClaudedroidPlan.WEEK));
        receive("{type:rate_limit_event,rate_limit_info:{status:rejected,rateLimitType:five_hour,resetsAt:" + (now + 60) + "}}");
        assertTrue(ClaudedroidPlan.near(mContext).startsWith("5-hour limit reached"));
    }

    // ---------------------------------------------------------------- improve

    @Test
    public void theMessageGoesAloneAndOnlyTheAnswerComesBack() throws Exception {
        assertFalse(ClaudedroidImprove.isFor("dale, seguí"));
        assertFalse(ClaudedroidImprove.isFor("/compact keep the plan"));
        assertTrue(ClaudedroidImprove.isFor("haceme una pagina para mi negosio"));
        List<String> command = Arrays.asList(ClaudedroidImprove.command(mContext));
        assertEquals("without tools", "", command.get(command.indexOf("--tools") + 1));
        assertTrue(command.contains("--no-session-persistence") && command.contains("--strict-mcp-config"));
        FakeClaude claude = new FakeClaude("warning: x\n{\"type\":\"result\",\"is_error\":false,\"result\":\" Haceme una página \"}\n");
        assertEquals("Haceme una página", ClaudedroidImprove.ask(claude, " --help me "));
        assertEquals("--help me", claude.in.toString("UTF-8"));
        assertNull(ClaudedroidImprove.ask(new FakeClaude("{\"type\":\"result\",\"is_error\":true,\"result\":\"Invalid API key\"}"), "x"));
        assertNull(ClaudedroidImprove.ask(new FakeClaude("claude: not found"), "x"));
    }

    private static final class FakeClaude extends Process {
        final ByteArrayOutputStream in = new ByteArrayOutputStream();
        private final String mOutput;
        FakeClaude(String output) { mOutput = output; }
        @Override public OutputStream getOutputStream() { return in; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(mOutput.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }
        @Override public int waitFor() { return 0; }
        @Override public int exitValue() { return 0; }
        @Override public void destroy() {}
    }
}

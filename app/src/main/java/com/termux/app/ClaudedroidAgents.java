package com.termux.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Claudedroid: the agents that work for a chat, as Claude Code tells it (the "task_..." messages): one
 * that Claude sent to do something, or the team of a workflow (Ultracode), with what each one does.
 * Only while the app is open: it is not saved with the chat.
 */
final class ClaudedroidAgents {

    enum State { WAITING, WORKING, DONE, FAILED }

    /** One of the agents of a workflow. */
    static final class Agent {
        String name = "", phase = "", model = "", doing = "", prompt = "", result = "";
        State state = State.WAITING;
        long tokens, started, duration;
        int tools;
    }

    /** What Claude asked for at once: an agent by itself (without a list), or a workflow with all of its agents. */
    static final class Team {
        final String id;
        final String name;
        State state = State.WORKING;
        /** What it is doing now, when it is an agent by itself. */
        String doing = "";
        long tokens, duration;
        final long started = System.currentTimeMillis();
        int tools;
        final Map<Integer, Agent> agents = new TreeMap<>();

        Team(String id, String name) {
            this.id = id;
            this.name = name;
        }

        int count() { return Math.max(1, agents.size()); }

        int ended() {
            if (agents.isEmpty()) return state == State.WORKING ? 0 : 1;
            int ended = 0;
            for (Agent agent : agents.values()) if (agent.state == State.DONE || agent.state == State.FAILED) ended++;
            return ended;
        }

        long time() { return state == State.WORKING ? System.currentTimeMillis() - started : duration; }
    }

    private final Map<String, Team> mTeams = new LinkedHashMap<>();

    /** The newest first. */
    List<Team> list() {
        List<Team> teams = new ArrayList<>(mTeams.values());
        java.util.Collections.reverse(teams);
        return teams;
    }

    boolean has(String id) { return mTeams.containsKey(id); }

    boolean isWorking() {
        for (Team team : mTeams.values()) if (team.state == State.WORKING) return true;
        return false;
    }

    int count() {
        int count = 0;
        for (Team team : mTeams.values()) count += team.count();
        return count;
    }

    int ended() {
        int ended = 0;
        for (Team team : mTeams.values()) ended += team.ended();
        return ended;
    }

    void clear() { mTeams.clear(); }

    /** A "system" message about a task. Whether there is something else to count (not each step of an agent). */
    boolean handle(JSONObject message) {
        String id = message.optString("task_id");
        String before = stamp();
        Team team = mTeams.get(id);
        switch (message.optString("subtype")) {
            case "task_started": {
                String type = message.optString("task_type");
                if (id.isEmpty() || message.optBoolean("ambient") || !"local_agent".equals(type) && !type.contains("workflow")) return false;
                if (team == null) mTeams.put(id, new Team(id, message.optString("description")));
                break;
            }
            case "task_progress":
                if (team == null) return false;
                readUsage(team, message.optJSONObject("usage"));
                team.doing = message.optString("summary");
                if (team.doing.isEmpty() || team.doing.equals(team.name)) team.doing = message.optString("last_tool_name");
                readAgents(team, message);
                break;
            case "task_notification":
                if (team == null) return false;
                readUsage(team, message.optJSONObject("usage"));
                readAgents(team, message);
                end(team, message.optString("status"));
                break;
            case "task_updated": {
                JSONObject patch = message.optJSONObject("patch");
                String status = patch == null ? "" : patch.optString("status");
                if (team == null || !"completed".equals(status) && !"failed".equals(status) && !"killed".equals(status)) return false;
                end(team, status);
                break;
            }
            default:
                return false;
        }
        return !before.equals(stamp());
    }

    /** Claude Code closed, or the answer was stopped: only the ones that go on in the background are still at work. */
    void keepOnly(Collection<String> running) {
        for (Team team : mTeams.values())
            if (team.state == State.WORKING && !running.contains(team.id)) end(team, "stopped");
    }

    void stopped(String id) {
        Team team = mTeams.get(id);
        if (team != null && team.state == State.WORKING) end(team, "stopped");
    }

    private String stamp() {
        return mTeams.size() + " " + count() + " " + ended() + " " + isWorking();
    }

    private static void end(Team team, String status) {
        if (team.state == State.WORKING && team.duration == 0) team.duration = System.currentTimeMillis() - team.started;
        team.state = "completed".equals(status) ? State.DONE : State.FAILED;
        for (Agent agent : team.agents.values())
            if (agent.state == State.WORKING || agent.state == State.WAITING) agent.state = State.FAILED; // nobody is going to say anything else about it
    }

    private static void readUsage(Team team, JSONObject usage) {
        if (usage == null) return;
        team.tokens = Math.max(team.tokens, usage.optLong("total_tokens"));
        team.tools = Math.max(team.tools, usage.optInt("tool_uses"));
        team.duration = usage.optLong("duration_ms");
    }

    /** The agents of a workflow. A message can have only some of them, or only how many tools they used. */
    private static void readAgents(Team team, JSONObject message) {
        JSONArray progress = message.optJSONArray("workflow_progress");
        for (int i = 0; progress != null && i < progress.length(); i++) {
            JSONObject entry = progress.optJSONObject(i);
            if (entry == null || !"workflow_agent".equals(entry.optString("type"))) continue;
            Agent agent = team.agents.get(entry.optInt("index"));
            if (agent == null) team.agents.put(entry.optInt("index"), agent = new Agent());
            agent.name = entry.optString("label", agent.name);
            agent.phase = entry.optString("phaseTitle", agent.phase);
            agent.model = entry.optString("model", agent.model);
            agent.prompt = entry.optString("promptPreview", agent.prompt);
            agent.result = entry.optString("resultPreview", entry.optString("error", agent.result));
            agent.doing = entry.optString("lastToolSummary", entry.optString("lastToolName", agent.doing));
            agent.tokens = entry.optLong("tokens", agent.tokens);
            agent.tools = entry.optInt("toolCalls", agent.tools);
            agent.started = entry.optLong("startedAt", agent.started);
            agent.duration = entry.optLong("durationMs", agent.duration);
            switch (entry.optString("state")) {
                case "done": agent.state = State.DONE; break;
                case "start": case "progress": agent.state = agent.started > 0 ? State.WORKING : State.WAITING; break; // only some work at a time
                case "queued": agent.state = State.WAITING; break;
                default: agent.state = State.FAILED; break;
            }
        }
        JSONArray calls = message.optJSONArray("workflow_agent_tool_calls");
        for (int i = 0; calls != null && i < calls.length(); i++) {
            JSONObject entry = calls.optJSONObject(i);
            Agent agent = entry == null ? null : team.agents.get(entry.optInt("index"));
            if (agent != null) agent.tools = Math.max(agent.tools, entry.optInt("toolCalls"));
        }
    }
}

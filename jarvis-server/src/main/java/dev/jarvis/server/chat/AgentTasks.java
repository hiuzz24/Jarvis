package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.ApplicationCatalog;
import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.server.tools.ToolRegistry;
import dev.jarvis.server.tools.ToolRequests;
import dev.jarvis.server.tools.ToolState;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;

/** Called by AiTurns under the Owner lock and in the same transaction as Chat and tool requests. */
@Service
class AgentTasks {
    private static final Logger LOG = LoggerFactory.getLogger(AgentTasks.class);
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final ChatStore chat;
    private final ApplicationCatalog applications;
    private final ToolRegistry registry;
    private final ToolRequests requests;
    private final ToolHistory history;
    private final dev.jarvis.server.devices.AgentConnections agents;
    private final SemanticRuns runs;
    private final VerifiedVideoLists videoLists;
    private final int maxSteps;
    private final int timeoutSeconds;

    AgentTasks(JdbcClient jdbc, ObjectMapper json, ChatStore chat, ApplicationCatalog applications,
            ToolRegistry registry, ToolRequests requests, ToolHistory history, dev.jarvis.server.devices.AgentConnections agents, SemanticRuns runs, VerifiedVideoLists videoLists,
            @Value("${jarvis.tasks.max-steps:5}") int maxSteps, @Value("${jarvis.tasks.timeout-seconds:300}") int timeoutSeconds) {
        this.jdbc = jdbc;
        this.json = json;
        this.chat = chat;
        this.applications = applications;
        this.registry = registry;
        this.requests = requests;
        this.history = history;
        this.agents = agents;
        this.runs = runs;
        this.videoLists = videoLists;
        this.maxSteps = Math.clamp(maxSteps, 1, 5);
        this.timeoutSeconds = Math.clamp(timeoutSeconds, 30, 600);
    }

    boolean exists(UUID id) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM agent_tasks WHERE id=?)").param(id).query(Boolean.class).single();
    }

    void start(ChatStore.Row row, TaskPlan plan) {
        long planning = System.nanoTime();
        int offset = exists(row.id()) ? steps(row.id()).size() : 0;
        if (row.device() == null) {
            reject(row, "DEVICE_REQUIRED", "Hãy chọn thiết bị Windows.");
            return;
        }
        if (plan.clarify() || plan.steps().isEmpty()) {
            reject(row, plan.deterministic() ? "TASK_INTENT_UNCLEAR" : "TASK_PLAN_SCHEMA_INVALID",
                    "Chưa nhận diện được một thao tác trong câu. Hãy nêu rõ thao tác và đích.");
            return;
        }
        if (plan.steps().size() + offset > maxSteps) {
            reject(row, "TASK_STEP_LIMIT", "Mỗi tác vụ có tối đa " + maxSteps + " bước.");
            return;
        }
        if (plan.steps().stream().anyMatch(step -> step.code().equals("channel_unresolved"))) {
            reject(row, "CHANNEL_NOT_VERIFIED", "Chưa xác minh được kênh YouTube theo tên. Hãy gửi URL kênh chính xác.");
            return;
        }
        List<TaskPlan.Step> resolved = new ArrayList<>();
        for (var step : plan.steps()) {
            if (registry.list().stream().noneMatch(tool -> tool.code().equals(step.code()) && tool.enabled())) {
                reject(row, "TASK_TOOL_UNAVAILABLE", "Công cụ trong kế hoạch hiện không khả dụng.");
                return;
            }
            if (step.appQuery() != null || step.code().equals("browser_open_in")) {
                try {
                    String requestedBrowser = step.args() == null ? "" : step.args().path("browser").asText();
                    if (step.args() != null && step.args().path("_inheritBrowser").asBoolean()) {
                        String pinnedId = step.args().path("_evidenceId").asText();
                        if (!pinnedId.isEmpty()) {
                            var evidenceOpt = videoLists.find(row, UUID.fromString(pinnedId));
                            var opened = evidenceOpt.flatMap(evidence -> videoLists.lastOpened(row, evidence));
                            if (opened.isPresent()) {
                                requestedBrowser = opened.get().path("browser").asText(requestedBrowser);
                            } else if (evidenceOpt.isPresent()) {
                                String searchBrowser = evidenceOpt.get().result().path("_browser").asText("");
                                if (!searchBrowser.isEmpty()) requestedBrowser = searchBrowser;
                            }
                        }
                    }
                    var snapshot = step.appQuery() == null
                            ? applications.browserSnapshot(row.owner(), row.device(), requestedBrowser)
                            : applications.snapshot(row.owner(), row.device(), false, null);
                    if (snapshot.loading()) {
                        if (row.createdAt().isBefore(OffsetDateTime.now().minusSeconds(95)))
                            reject(row, "BROWSER_RESOLUTION_TIMEOUT", "Danh sách ứng dụng chưa sẵn sàng.");
                        else {
                            runs.defer(row.id(), plan);
                            if (row.status() != ChatStore.State.QUEUED) chat.state(row, ChatStore.State.QUEUED, null, row.tool());
                        }
                        return;
                    }
                    if (snapshot.error() != null) {
                        reject(row, "APPLICATION_DISCOVERY_FAILED", "Agent chưa đọc được danh sách ứng dụng.");
                        return;
                    }
                    if (step.appQuery() != null) {
                        var matches = applications.matches(row.owner(), row.device(), step.appQuery());
                        if (matches.size() != 1) {
                            reject(row, "APPLICATION_NOT_RESOLVED", "Hãy chọn đúng ứng dụng trong danh sách cài đặt: " + step.appQuery() + ".");
                            return;
                        }
                        var app = matches.getFirst();
                        resolved.add(new TaskPlan.Step(step.code(), json.createObjectNode()
                                .put("applicationId", app.id()).put("fingerprint", app.fingerprint()), null));
                    } else {
                        var args = (ObjectNode) step.args().deepCopy();
                        String browser = requestedBrowser;
                        args.put("browser", browser);
                        if (args.has("_select") && agents.toolConnection(row.device(), "youtube_entities") == null) {
                            reject(row, "AGENT_UNSUPPORTED", "Cần Agent hỗ trợ kết quả YouTube đã xác minh.");
                            return;
                        }
                        long started = System.nanoTime();
                        var selection = dev.jarvis.server.tools.BrowserResolver.select(browser, snapshot.applications());
                        LOG.info("Task {} browser resolution {} ms result {}", row.id(),
                                (System.nanoTime() - started) / 1_000_000, selection.error());
                        if (selection.entry() == null) {
                            String reason = switch (selection.error()) {
                                case "BROWSER_NOT_INSTALLED" -> "Không tìm thấy bản cài đặt ";
                                case "BROWSER_AMBIGUOUS" -> "Có nhiều bản cài đặt phù hợp của ";
                                default -> "Không xác minh được danh tính bản cài đặt ";
                            };
                            reject(row, selection.error(), reason + browser + ".");
                            return;
                        }
                        var app = selection.entry();
                        args.put("applicationId", app.id()).put("fingerprint", app.fingerprint());
                        if (agents.toolConnection(row.device(), ToolCatalog.BROWSER_MODES) == null
                                && dev.jarvis.shared.protocol.BrowserDestination.navigation(args.path("url").asText())
                                && !"https://www.youtube.com/".equals(args.path("url").asText())) {
                            reject(row, "AGENT_UNSUPPORTED", "Cần cập nhật Windows Agent để điều hướng trong trình duyệt thường.");
                            return;
                        }
                        if (agents.toolConnection(row.device(), ToolCatalog.BROWSER_MODES) != null) {
                            String url = args.path("url").asText();
                            boolean normal = args.has("_select") || plan.steps().size() == 1
                                    && dev.jarvis.shared.protocol.BrowserDestination.navigation(url);
                            if (normal && !"https://www.youtube.com/".equals(url)
                                    && agents.toolConnection(row.device(), ToolCatalog.BROWSER_NAVIGATION) == null) {
                                reject(row, "AGENT_UNSUPPORTED", "Cần cập nhật Windows Agent để mở địa chỉ này trong trình duyệt thường.");
                                return;
                            }
                            args.put("mode", normal ? "normal" : "managed");
                        }
                        resolved.add(new TaskPlan.Step(step.code(), args, null));
                    }
                } catch (ResponseStatusException unavailable) {
                    var code = unavailable.getBody().getProperties();
                    reject(row, code == null ? "AGENT_UNSUPPORTED" : String.valueOf(code.getOrDefault("code", "AGENT_UNSUPPORTED")),
                            "Không thể xác minh ứng dụng hoặc trình duyệt trên thiết bị.");
                    return;
                }
            } else resolved.add(step);
        }

        for (var step : resolved) {
            var candidate = (ObjectNode) step.args().deepCopy();
            candidate.remove(List.of("_select", "_reference", "_inheritBrowser", "_browser", "_playbackRequested", "_fromPosition", "_recentVideo", "_evidenceId", "_continue", "_reviewStep", "_selectedTitle"));
            if (managedYouTube(step.code())) candidate.put("tabId", "00000000-0000-0000-0000-000000000000");
            if (ToolCatalog.arguments(step.code(), candidate) == null) {
                reject(row, "TASK_ARGUMENTS_INVALID", "Tham số trong kế hoạch không hợp lệ.");
                return;
            }
        }
        // Consumes a deferred plan atomically with persistence of its steps.
        runs.stage(row.id(), "EXECUTING");
        if (offset == 0) jdbc.sql("INSERT INTO agent_tasks(id,state,deadline,deterministic) VALUES (?,'READY',clock_timestamp()+? * interval '1 second',?)")
                .params(row.id(), timeoutSeconds, plan.deterministic()).update();
        UUID dependency = offset == 0 ? null : steps(row.id()).getLast().id();
        for (int position = 0; position < resolved.size(); position++) {
            var step = resolved.get(position);
            if (step.args().has("_fromPosition")) ((ObjectNode)step.args()).put("_fromPosition", step.args().path("_fromPosition").asInt()+offset);
            if (offset > 0) ((ObjectNode)step.args()).put("_reviewStep",true);
            if (plan.continueAfterTools() && position == resolved.size()-1) ((ObjectNode)step.args()).put("_continue",true);
            UUID id = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO agent_task_steps(id,task_id,position,tool_code,arguments,dependency)
                    VALUES (?,?,?,?,CAST(? AS jsonb),?)
                    """).params(id, row.id(), position + offset, step.code(), step.args().toString()).param(dependency).update();
            dependency = id;
        }
        LOG.info("Task {} planning ms={} receivedToPlanMs={}", row.id(), (System.nanoTime()-planning)/1_000_000,
                java.time.Duration.between(row.createdAt(), OffsetDateTime.now()).toMillis());
        advance(row);
    }

    private void reject(ChatStore.Row row, String code, String reason) {
        runs.stage(row.id(), "DONE");
        if (exists(row.id())) {
            finish(row, "FAILED", code);
            return;
        }
        chat.message(row.id(), row.conversation(), "REPLY", reason);
        chat.state(row, ChatStore.State.FAILED, code, null);
    }

    void advance(ChatStore.Row row) {
        if (expired(row.id())) {
            cancel(row, "TIMED_OUT");
            return;
        }
        var steps = steps(row.id());
        var next = steps.stream().filter(step -> step.state().equals("READY")).findFirst().orElseThrow();
        if (next.dependency() != null && steps.stream().noneMatch(step -> step.id().equals(next.dependency())
                && step.state().equals("SUCCEEDED"))) {
            updateStep(next, "FAILED", null, null, "DEPENDENCY_UNVERIFIED");
            finish(row, "FAILED", "DEPENDENCY_UNVERIFIED");
            return;
        }
        ObjectNode arguments = (ObjectNode) next.arguments().deepCopy();
        String reference = arguments.path("_reference").asText();
        String selector = arguments.path("_select").asText();
        int fromPosition = arguments.path("_fromPosition").asInt(-1);
        String evidenceId = arguments.path("_evidenceId").asText();
        arguments.remove(List.of("_select", "_reference", "_inheritBrowser", "_browser", "_playbackRequested", "_fromPosition", "_recentVideo", "_evidenceId", "_continue", "_reviewStep", "_selectedTitle"));
        String contextError = resolveIntelligence(row, steps, arguments, reference, selector, fromPosition, evidenceId);
        JsonNode selectedTitle = arguments.remove("_selectedTitle");
        if (contextError != null) {
            updateStep(next, "FAILED", null, null, contextError);
            finish(row, "FAILED", contextError);
            return;
        }
        if (managedYouTube(next.code())) {
            JsonNode context = context(row, steps, next.code());
            if (context == null) {
                updateStep(next, "FAILED", null, null, "BROWSER_CONTEXT_REQUIRED");
                finish(row, "FAILED", "BROWSER_CONTEXT_REQUIRED");
                return;
            }
            arguments.put("tabId", context.path("tabId").asText());
            if (next.code().equals("youtube_media") && arguments.path("action").asText().equals("play"))
                arguments.put("url", context.path("url").asText());
        }
        if (next.arguments().path("_reviewStep").asBoolean() && steps.stream().anyMatch(previous ->
                previous.position() < next.position() && previous.code().equals(next.code())
                && previous.state().equals("SUCCEEDED") && previous.requestId()!=null
                && history.get(row.owner(),previous.requestId()).arguments().equals(arguments))) {
            updateStep(next, "FAILED", null, null, "REPEATED_VERIFIED_STEP");
            finish(row, "FAILED", "REPEATED_VERIFIED_STEP");
            return;
        }
        boolean deterministic = jdbc.sql("SELECT deterministic FROM agent_tasks WHERE id=?").param(row.id()).query(Boolean.class).single();
        var trustSource = deterministic ? ToolRequests.TrustSource.DIRECT : ToolRequests.TrustSource.AI_AUTO;
        String verifiedTabUrl = !deterministic && "browser_read_page".equals(next.code())
                ? verifiedTabUrl(row, steps, arguments) : null;
        long policyStarted = System.nanoTime();
        var proposed = requests.propose(row.owner(), next.id(), row.device(), next.code(), arguments, trustSource, verifiedTabUrl);
        LOG.info("Task {} step {} policyAndQueueMs={} denial={}", row.id(), next.id(),
                (System.nanoTime()-policyStarted)/1_000_000, proposed.errorCode());
        if (proposed.request() == null) {
            updateStep(next, "FAILED", null, null, proposed.errorCode());
            finish(row, "FAILED", proposed.errorCode());
            return;
        }
        var tool = proposed.request();
        if (!evidenceId.isEmpty()) LOG.info("Task {} toolRequest={} videoEvidence={}", row.id(), tool.id(), evidenceId);
        LOG.info("Semantic turn {} POLICY_EVALUATED request {}", row.id(), tool.id());
        boolean approval = tool.status() == ToolState.PENDING_APPROVAL;
        String state = approval ? "WAITING_APPROVAL" : "RUNNING";
        if (next.arguments().path("_continue").asBoolean()) arguments.put("_continue",true);
        if (next.arguments().has("_playbackRequested")) {
            arguments.set("_playbackRequested", next.arguments().get("_playbackRequested"));
        }
        if (next.code().equals("youtube_entities") && next.arguments().has("_browser")) {
            arguments.set("_browser", next.arguments().get("_browser"));
        }
        if (selectedTitle != null && selectedTitle.isTextual()) {
            arguments.set("_selectedTitle", selectedTitle);
        }
        jdbc.sql("""
                UPDATE agent_task_steps SET request_id=?,arguments=CAST(? AS jsonb),state=?,permission=?,updated_at=clock_timestamp()
                WHERE id=?
                """).params(tool.id(), arguments.toString(), state, tool.trusted() ? "TRUSTED_SCOPE" : "APPROVAL", next.id()).update();
        state(row.id(), state);
        LOG.info("Task {} step {} tool {} request {} state {} permission {}", row.id(), next.id(),
                next.code(), tool.id(), state, tool.trusted() ? "TRUSTED_SCOPE" : "APPROVAL");
        chat.state(row, ChatStore.State.WAITING_TOOL, null, tool.id());
    }

    void reconcile(ChatStore.Row row, ToolHistory.View tool) {
        var steps = steps(row.id());
        var current = steps.stream().filter(step -> tool.id().equals(step.requestId())).findFirst().orElseThrow();
        if (!tool.status().terminal()) {
            if (current.state().equals("WAITING_APPROVAL") && tool.status() != ToolState.PENDING_APPROVAL) {
                updateStep(current, "RUNNING", "APPROVED", null, null);
                state(row.id(), "RUNNING");
                chat.changed(row.owner(), row.conversation());
            }
            if (expired(row.id())) cancel(row, "TIMED_OUT");
            return;
        }
        LOG.info("Semantic turn {} APPROVAL_RESOLVED request {} status {}", row.id(), tool.id(), tool.status());
        if (tool.execution() != null) LOG.info("Semantic turn {} TOOL_DISPATCHED request {}", row.id(), tool.id());
        boolean verified = ChatText.verified(tool);
        if (verified) LOG.info("Semantic turn {} TOOL_RESULT_VERIFIED request {}", row.id(), tool.id());
        String code = verified ? null : tool.errorCode() == null ? tool.status().name() : tool.errorCode();
        LOG.info("Task {} step {} request {} status {} verified {} error {} elapsedMs {}", row.id(), current.id(),
                tool.id(), tool.status(), verified, code,
                java.time.Duration.between(current.updatedAt(), OffsetDateTime.now()).toMillis());
        updateStep(current, verified ? "SUCCEEDED" : tool.status() == ToolState.UNCERTAIN ? "REQUIRES_RECONCILIATION" : "FAILED",
                tool.trusted() ? "TRUSTED_SCOPE" : tool.status() == ToolState.DENIED ? "DENIED" : "APPROVED",
                verified ? safeResult(current, tool) : null, code);
        if (!verified) {
            finish(row, tool.status() == ToolState.UNCERTAIN ? "REQUIRES_RECONCILIATION" : "FAILED", code);
        } else if (current.position() + 1 == steps.size()) {
            finish(row, "SUCCEEDED", null);
        } else {
            state(row.id(), "READY");
            chat.state(row, ChatStore.State.QUEUED, null, null);
        }
    }

    void reconcileCurrent(ChatStore.Row row) { reconcile(row, history.get(row.owner(), row.tool())); }
    void finalizeReview(ChatStore.Row row) {
        runs.stage(row.id(), "DONE");
        chat.state(row, ChatStore.State.SUCCEEDED, null, row.tool());
    }

    private static final java.util.Set<String> FULL_RESULT_TOOLS = java.util.Set.of(
            "get_system_metrics", "get_battery_information", "get_disk_information",
            "get_process_memory", "youtube_entities", "list_open_windows", "focus_window", "media_control",
            "lock_screen", "read_text_file", "write_clipboard", "close_application");

    static JsonNode safeResult(StepView step, ToolHistory.View tool) {
        var output = (ObjectNode) tool.execution().output().deepCopy();
        if (FULL_RESULT_TOOLS.contains(tool.toolCode())) {
            if (step.arguments() != null && step.arguments().has("_browser")) {
                output.set("_browser", step.arguments().get("_browser"));
            }
            return output;
        }
        // Persist only the facts used by orchestration and final summaries.
        output.retain(List.of("tabId", "url", "videoId", "state", "advancedMs", "processId",
                "applicationId", "cpuPercent", "usedBytes", "currentVolume", "muted", "name", "drive", "usableBytes", "status", "browser", "launchPid"));
        if ("browser_open_in".equals(tool.toolCode()) && step.arguments() != null && step.arguments().has("_selectedTitle")) {
            output.set("_selectedTitle", step.arguments().get("_selectedTitle"));
        }
        return output;
    }

    private static boolean managedYouTube(String code) {
        return code.equals("youtube_find") || code.equals("youtube_media");
    }

    private String resolveIntelligence(ChatStore.Row row, List<StepView> steps, ObjectNode args, String reference, String selector, int fromPosition, String evidenceId) {
        var pinned = evidenceId.isEmpty() ? Optional.<VerifiedVideoLists.Evidence>empty() : videoLists.find(row,UUID.fromString(evidenceId));
        if (!selector.isEmpty()) {
            var local = steps.reversed().stream().filter(step -> step.code().equals("youtube_entities") && step.position() == fromPosition)
                    .findFirst();
            var result = local.isPresent() ? local.get().verifiedResult() : pinned.map(VerifiedVideoLists.Evidence::result).orElse(null);
            String exclude = null;
            if (selector.equals("randomOther")) {
                exclude = pinned.flatMap(evidence -> videoLists.lastOpened(row,evidence))
                        .map(previous -> previous.path("url").asText(null)).orElse(null);
            }
            var chosen = fromPosition >= 0 && local.isEmpty() ? null : YouTubeSelection.resolveItem(result, selector, exclude);
            String url = chosen == null ? null : chosen.url();
            if (url == null || !(ToolCatalog.videoUrl(url) || dev.jarvis.shared.protocol.BrowserDestination.channelUrl(url))) {
                return !evidenceId.isEmpty() && pinned.isEmpty() ? "YOUTUBE_CONTEXT_EXPIRED" : "YOUTUBE_SELECTION_REQUIRED";
            }
            args.put("url", url);
            if (chosen.title() != null && !chosen.title().isBlank()) {
                args.put("_selectedTitle", chosen.title());
            }
        }
        switch (reference) {
            case "channel" -> {
                var context = pinned.map(VerifiedVideoLists.Evidence::result).orElse(null);
                String id = context == null ? "" : context.path("channel").path("id").asText();
                if (!id.matches("UC[A-Za-z0-9_-]{22}")) return "YOUTUBE_CHANNEL_CONTEXT_REQUIRED";
                args.put("channel", id);
            }
            case "memory", "process" -> {
                var context = reference.equals("memory") ? steps.reversed().stream()
                        .filter(step -> step.code().equals("get_system_metrics") && step.verifiedResult() != null)
                        .map(StepView::verifiedResult).findFirst().orElse(null) : null;
                if (context == null) context = recentEvidence(row, "get_process_memory",
                        reference.equals("memory") ? "get_system_metrics" : "get_process_memory");
                if (context == null) return "SYSTEM_CONTEXT_REQUIRED";
                if (reference.equals("process")) {
                    if (context.path("processes").size() != 1) return "SYSTEM_CONTEXT_REQUIRED";
                    args.set("name", context.path("processes").path(0).path("name"));
                }
            }
            default -> { }
        }
        return null;
    }

    private JsonNode recentEvidence(ChatStore.Row row, String code, String alternative) {
        return jdbc.sql("""
                SELECT result FROM (
                    SELECT s.verified_result AS result,s.updated_at
                      FROM agent_task_steps s JOIN ai_requests a ON a.id=s.task_id
                      WHERE a.conversation_id=? AND a.device_id=? AND a.id<>? AND s.tool_code IN (?,?)
                    UNION ALL
                    SELECT CASE WHEN r.status='SUCCEEDED' AND e.accepted_at IS NOT NULL THEN e.output END,r.created_at
                      FROM ai_requests a JOIN tool_requests r ON r.id=a.tool_request_id
                      JOIN tools t ON t.id=r.tool_id LEFT JOIN tool_executions e ON e.request_id=r.id
                      WHERE a.conversation_id=? AND a.device_id=? AND a.id<>? AND t.code IN (?,?)
                        AND NOT EXISTS(SELECT 1 FROM agent_tasks task WHERE task.id=a.id)
                ) scoped WHERE updated_at>=clock_timestamp()-interval '15 minutes'
                ORDER BY updated_at DESC LIMIT 1
                """).params(row.conversation(), row.device(), row.id(), code, alternative,
                            row.conversation(), row.device(), row.id(), code, alternative)
                .query((rs, n) -> read(rs.getString(1))).optional().orElse(null);
    }

    private JsonNode context(ChatStore.Row row, List<StepView> steps, String code) {
        JsonNode local = null;
        for (var step : steps.reversed()) {
            var result = step.verifiedResult();
            if (result != null && result.hasNonNull("tabId")) {
                local = result;
                break;
            }
        }
        JsonNode value = local == null ? recent(row) : local;
        if (value == null || !value.path("url").asText().startsWith("https://www.youtube.com/")) return null;
        if (code.equals("youtube_media") && !ToolCatalog.videoUrl(value.path("url").asText())) return null;
        return value;
    }

    private JsonNode recent(ChatStore.Row row) {
        return jdbc.sql("""
                SELECT result FROM (
                    SELECT s.verified_result AS result,s.updated_at FROM agent_task_steps s JOIN ai_requests a ON a.id=s.task_id
                    WHERE a.conversation_id=? AND a.device_id=? AND a.id<>? AND s.state='SUCCEEDED'
                      AND jsonb_exists(s.verified_result,'tabId')
                    UNION ALL
                    SELECT e.output,e.finished_at FROM ai_requests a JOIN tool_requests r ON r.id=a.tool_request_id
                    JOIN tools t ON t.id=r.tool_id JOIN tool_executions e ON e.request_id=r.id
                    WHERE a.conversation_id=? AND a.device_id=? AND a.id<>? AND a.status='SUCCEEDED'
                      AND r.status='SUCCEEDED' AND e.accepted_at IS NOT NULL AND t.code='browser_open_url'
                      AND NOT EXISTS(SELECT 1 FROM agent_tasks task WHERE task.id=a.id)
                ) recent WHERE updated_at>=clock_timestamp()-interval '15 minutes'
                ORDER BY updated_at DESC LIMIT 1
                """).params(row.conversation(), row.device(), row.id(), row.conversation(), row.device(), row.id())
                .query((rs, n) -> read(rs.getString(1))).optional().orElse(null);
    }

    private String verifiedTabUrl(ChatStore.Row row, List<StepView> steps, JsonNode arguments) {
        return resolveVerifiedTabUrl(steps, arguments, tabId -> recentTabUrl(row, tabId));
    }

    static String resolveVerifiedTabUrl(List<StepView> steps, JsonNode arguments,
                                        java.util.function.Function<String, String> recentLookup) {
        String requestedTabId = arguments != null && arguments.hasNonNull("tabId") && arguments.path("tabId").isTextual()
                ? arguments.path("tabId").asText() : null;
        if (steps != null) {
            var closedTabs = new java.util.HashSet<String>();
            for (var step : steps.reversed()) {
                if (!"SUCCEEDED".equals(step.state())) {
                    continue;
                }
                if ("browser_close_tab".equals(step.code()) && step.arguments() != null
                        && step.arguments().path("tabId").isTextual()) {
                    String closed = step.arguments().path("tabId").asText();
                    closedTabs.add(closed);
                    if (closed.equals(requestedTabId)) {
                        return null;
                    }
                    continue;
                }
                var result = step.verifiedResult();
                if (result == null) {
                    continue;
                }
                if (requestedTabId != null) {
                    if (requestedTabId.equals(result.path("tabId").asText()) && result.path("url").isTextual()) {
                        return result.path("url").asText();
                    }
                    if ("browser_list_tabs".equals(step.code()) && result.path("tabs").isArray()) {
                        for (JsonNode tab : result.path("tabs")) {
                            if (requestedTabId.equals(tab.path("tabId").asText()) && tab.path("url").isTextual()) {
                                return tab.path("url").asText();
                            }
                        }
                    }
                } else if (result.hasNonNull("tabId") && result.path("url").isTextual()
                        && !closedTabs.contains(result.path("tabId").asText())) {
                    return result.path("url").asText();
                }
            }
        }
        return recentLookup == null ? null : recentLookup.apply(requestedTabId);
    }

    private String recentTabUrl(ChatStore.Row row, String tabId) {
        if (tabId == null) {
            return jdbc.sql("""
                    SELECT result->>'url' FROM (
                        SELECT s.verified_result AS result, s.updated_at
                          FROM agent_task_steps s JOIN ai_requests a ON a.id = s.task_id
                         WHERE a.conversation_id = ? AND a.device_id = ? AND a.id <> ? AND s.state = 'SUCCEEDED'
                           AND jsonb_exists(s.verified_result, 'tabId')
                        UNION ALL
                        SELECT e.output AS result, e.finished_at AS updated_at
                          FROM ai_requests a JOIN tool_requests r ON r.id = a.tool_request_id
                          JOIN tools t ON t.id = r.tool_id JOIN tool_executions e ON e.request_id = r.id
                         WHERE a.conversation_id = ? AND a.device_id = ? AND a.id <> ? AND a.status = 'SUCCEEDED'
                           AND r.status = 'SUCCEEDED' AND e.accepted_at IS NOT NULL
                           AND t.code IN ('browser_open_url','browser_open_tab','browser_search_web','browser_open_in','browser_read_page','youtube_find','youtube_media')
                           AND NOT EXISTS(SELECT 1 FROM agent_tasks task WHERE task.id = a.id)
                    ) recent WHERE updated_at >= clock_timestamp() - interval '15 minutes'
                    ORDER BY updated_at DESC LIMIT 1
                    """).params(row.conversation(), row.device(), row.id(),
                            row.conversation(), row.device(), row.id())
                    .query(String.class).optional().orElse(null);
        }
        return jdbc.sql("""
                SELECT result->>'url' FROM (
                    SELECT s.verified_result AS result, s.updated_at
                      FROM agent_task_steps s JOIN ai_requests a ON a.id = s.task_id
                     WHERE a.conversation_id = ? AND a.device_id = ? AND a.id <> ? AND s.state = 'SUCCEEDED'
                       AND s.verified_result->>'tabId' = ?
                    UNION ALL
                    SELECT e.output AS result, e.finished_at AS updated_at
                      FROM ai_requests a JOIN tool_requests r ON r.id = a.tool_request_id
                      JOIN tools t ON t.id = r.tool_id JOIN tool_executions e ON e.request_id = r.id
                     WHERE a.conversation_id = ? AND a.device_id = ? AND a.id <> ? AND a.status = 'SUCCEEDED'
                       AND r.status = 'SUCCEEDED' AND e.accepted_at IS NOT NULL
                       AND t.code IN ('browser_open_url','browser_open_tab','browser_search_web','browser_open_in','browser_read_page','youtube_find','youtube_media')
                       AND e.output->>'tabId' = ?
                       AND NOT EXISTS(SELECT 1 FROM agent_tasks task WHERE task.id = a.id)
                ) recent WHERE updated_at >= clock_timestamp() - interval '15 minutes'
                ORDER BY updated_at DESC LIMIT 1
                """).params(row.conversation(), row.device(), row.id(), tabId,
                        row.conversation(), row.device(), row.id(), tabId)
                .query(String.class).optional().orElse(null);
    }

    boolean expired(UUID id) {
        return jdbc.sql("SELECT deadline<=clock_timestamp() FROM agent_tasks WHERE id=?").param(id)
                .query(Boolean.class).optional().orElse(false);
    }

    void cancel(ChatStore.Row row, String terminal) {
        boolean safe = row.tool() == null || requests.cancelTaskStep(row.owner(), row.tool());
        jdbc.sql("""
                UPDATE agent_task_steps SET state=CASE WHEN request_id IS NOT NULL AND NOT ? THEN 'REQUIRES_RECONCILIATION'
                    ELSE 'CANCELLED' END,updated_at=clock_timestamp()
                WHERE task_id=? AND state IN ('READY','RUNNING','WAITING_APPROVAL')
                """).params(safe,row.id()).update();
        finish(row, safe ? terminal : "REQUIRES_RECONCILIATION", safe ? null : "EXECUTION_UNCERTAIN");
    }

    private void finish(ChatStore.Row row, String terminal, String error) {
        var steps = steps(row.id());
        if (terminal.equals("SUCCEEDED") && steps.stream().anyMatch(step ->
                step.arguments().path("_playbackRequested").asBoolean() && step.verifiedResult() != null
                && step.verifiedResult().has("launchPid"))) {
            terminal = "FAILED";
            error = "PLAYBACK_NOT_VERIFIED";
        }
        long verified = steps.stream().filter(step -> step.state().equals("SUCCEEDED")).count();
        String finalState = terminal.equals("FAILED") && verified > 0 ? "PARTIALLY_SUCCEEDED" : terminal;
        jdbc.sql("UPDATE agent_task_steps SET state='SKIPPED',updated_at=clock_timestamp() WHERE task_id=? AND state='READY'")
                .param(row.id()).update();
        state(row.id(), finalState);
        var summary = new ArrayList<String>(successSummary(steps, this::describe));
        if (!finalState.equals("SUCCEEDED")) {
            boolean notFound = steps.stream().anyMatch(s -> "youtube_entities".equals(s.code())
                    && s.verifiedResult() != null && "NOT_FOUND".equals(s.verifiedResult().path("status").asText()));
            boolean ambiguousChannel = steps.stream().anyMatch(s -> "youtube_entities".equals(s.code())
                    && s.verifiedResult() != null && "AMBIGUOUS_CHANNEL".equals(s.verifiedResult().path("status").asText()));
            summary.add(switch (finalState) {
                case "CANCELLED" -> "Đã hủy các bước còn lại.";
                case "TIMED_OUT" -> "Tác vụ đã hết thời gian.";
                case "REQUIRES_RECONCILIATION" -> "Chưa xác định được kết quả bước đã gửi. Các bước sau đã dừng.";
                default -> "PERMISSION_REQUIRED".equals(error)
                        ? "Công cụ chưa được bật trên thiết bị này. Hãy bật quyền trong Tools rồi gửi lại yêu cầu."
                        : "YOUTUBE_SELECTION_REQUIRED".equals(error)
                        ? (notFound ? "Không tìm thấy video phù hợp trên YouTube để mở."
                            : ambiguousChannel ? "Cần xác định đúng kênh YouTube trước khi mở video."
                            : "Chưa mở video hoặc kênh. Hãy chọn một mục trong kết quả YouTube đã xác minh.")
                        : "YOUTUBE_CONTEXT_EXPIRED".equals(error)
                        ? "Danh sách video đã hết hạn. Hãy tìm lại trước khi chọn video."
                        : "YOUTUBE_CHANNEL_CONTEXT_REQUIRED".equals(error)
                        ? "Chưa có kênh YouTube đã xác minh trong cuộc trò chuyện này. Hãy nêu tên kênh."
                        : "CONTENT_NOT_READY".equals(error)
                        ? "Không đọc được danh sách video từ trang YouTube (trang yêu cầu đăng nhập/xác nhận độ tuổi hoặc cấu trúc kết quả chưa sẵn sàng)."
                        : "SYSTEM_CONTEXT_REQUIRED".equals(error)
                        ? "Hãy nêu rõ RAM hoặc tên tiến trình cần kiểm tra."
                        : List.of("PLAYBACK_BLOCKED", "PLAYBACK_TIMEOUT", "TARGET_CLOSED", "PLAYBACK_NOT_VERIFIED").contains(error)
                        ? "Chưa xác minh được video đã phát. Bạn có thể mở liên kết YouTube đã tìm thấy trong trình duyệt thường."
                        : "Bước tiếp theo chưa hoàn tất" + (error == null ? "." : " (" + error + ").");
            });
        }
        chat.taskSummary(row.id(), row.conversation(), String.join(" ", summary));
        var chatState = finalState.equals("SUCCEEDED") ? ChatStore.State.SUCCEEDED
                : finalState.equals("CANCELLED") ? ChatStore.State.CANCELLED : ChatStore.State.FAILED;
        if (chatState == ChatStore.State.SUCCEEDED && steps.getLast().arguments().path("_continue").asBoolean()
                && runs.exists(row.id()) && java.util.Set.of("qwen","gemini").contains(row.provider())) {
            runs.stage(row.id(), "REVIEW");
            chat.state(row, ChatStore.State.QUEUED, null, row.tool());
        } else {
            runs.stage(row.id(), "DONE");
            chat.state(row, chatState, error, row.tool());
            LOG.info("Semantic turn {} FINAL_RESPONSE_CREATED", row.id());
        }
        LOG.info("Task {} final {} elapsedMs={}", row.id(), finalState,
                java.time.Duration.between(row.createdAt(), OffsetDateTime.now()).toMillis());
    }

    /**
     * Describes succeeded steps. When a video selected from a YouTube lookup was sent to the browser, the owner asked
     * for that video only, so the candidate list is omitted from the reply; the evidence stays stored for follow-ups.
     * If the open step did not succeed, the list is kept so the owner can still see the candidates.
     */
    static List<String> successSummary(List<StepView> steps, java.util.function.Function<StepView, String> describe) {
        boolean openedSelection = steps.stream().anyMatch(step -> step.code().equals("browser_open_in")
                && step.state().equals("SUCCEEDED") && step.verifiedResult() != null
                && !step.verifiedResult().path("_selectedTitle").asText("").isBlank());
        var summary = new ArrayList<String>();
        for (var step : steps) {
            if (!step.state().equals("SUCCEEDED")) continue;
            if (openedSelection && step.code().equals("youtube_entities")) continue;
            summary.add(describe.apply(step));
        }
        return summary;
    }

    private String describe(StepView step) {
        var result = step.verifiedResult();
        String intelligence = IntelligenceAnswer.format(step.code(), result);
        if (intelligence != null) return intelligence;
        return switch (step.code()) {
            case "browser_open_in", "browser_open_url" -> IntelligenceAnswer.browserNavigation(result);
            case "youtube_find" -> "Đã tìm thấy video công khai.";
            case "youtube_media" -> switch (result.path("state").asText()) {
                case "PLAYING_VERIFIED" -> "Đã xác minh video đang phát.";
                case "RESUMED_VERIFIED" -> "Đã xác minh video phát tiếp.";
                case "PAUSED", "PAUSED_VERIFIED" -> "Đã xác minh video tạm dừng.";
                case "MUTED" -> "Đã tắt tiếng video.";
                default -> "Đã bật tiếng video.";
            };
            case "open_application" -> "Agent đã khởi chạy ứng dụng, mã tiến trình " + result.path("processId").asLong() + ".";
            case "set_system_volume", "get_system_volume" -> "Âm lượng Windows là " + result.path("currentVolume").asInt() + "%.";
            default -> registry.list().stream().filter(tool -> tool.code().equals(step.code())).findFirst()
                    .map(tool -> "Đã xác minh bước " + tool.name() + ".").orElse("Đã xác minh một bước.");
        };
    }

    private void state(UUID id, String state) {
        jdbc.sql("UPDATE agent_tasks SET state=?,updated_at=clock_timestamp() WHERE id=?").params(state,id).update();
    }

    private void updateStep(StepView step, String state, String permission, JsonNode result, String error) {
        jdbc.sql("""
                UPDATE agent_task_steps SET state=?,permission=COALESCE(?,permission),verified_result=CAST(? AS jsonb),
                    error_code=?,updated_at=clock_timestamp() WHERE id=?
                """).param(state).param(permission).param(result == null ? null : result.toString()).param(error).param(step.id()).update();
    }

    TaskView view(UUID owner, UUID id) {
        return jdbc.sql("""
                SELECT t.*,a.conversation_id,m.content,r.content AS result
                FROM agent_tasks t JOIN ai_requests a ON a.id=t.id JOIN conversations c ON c.id=a.conversation_id
                JOIN messages m ON m.request_id=a.id AND m.kind='USER'
                LEFT JOIN messages r ON r.request_id=a.id AND r.kind='TOOL_RESULT'
                WHERE c.owner_id=? AND t.id=?
                """).params(owner,id).query((rs,n) -> new TaskView(id, rs.getObject("conversation_id",UUID.class),
                        rs.getString("content"), rs.getInt("plan_version"), rs.getString("state"), rs.getString("result"),
                        time(rs,"deadline"), time(rs,"created_at"), time(rs,"updated_at"), steps(id),runs.goal(id)))
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Task not found."));
    }

    private List<StepView> steps(UUID task) {
        return jdbc.sql("SELECT * FROM agent_task_steps WHERE task_id=? ORDER BY position").param(task)
                .query((rs,n) -> new StepView(rs.getObject("id", UUID.class), rs.getInt("position"),rs.getString("tool_code"),
                        read(rs.getString("arguments")),rs.getObject("dependency",UUID.class),rs.getString("state"),
                        rs.getObject("request_id",UUID.class),rs.getString("permission"),read(rs.getString("verified_result")),
                        rs.getString("error_code"),time(rs,"created_at"),time(rs,"updated_at"))).list();
    }

    private JsonNode read(String text) throws SQLException {
        try { return text == null ? null : json.readTree(text); }
        catch (java.io.IOException invalid) { throw new SQLException("Invalid task JSON", invalid); }
    }

    private static OffsetDateTime time(ResultSet row, String field) throws SQLException {
        return row.getObject(field, OffsetDateTime.class);
    }

    record TaskView(UUID id, UUID conversationId, String input, int planVersion, String state, String result,
                    OffsetDateTime deadline, OffsetDateTime createdAt, OffsetDateTime updatedAt, List<StepView> steps, JsonNode goal) {}
    record StepView(UUID id, int position, String code, JsonNode arguments, UUID dependency, String state,
                    UUID requestId, String permission, JsonNode verifiedResult, String errorCode,
                    OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
}

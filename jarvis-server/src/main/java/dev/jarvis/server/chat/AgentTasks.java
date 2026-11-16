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
    private final int maxSteps;
    private final int timeoutSeconds;

    AgentTasks(JdbcClient jdbc, ObjectMapper json, ChatStore chat, ApplicationCatalog applications,
            ToolRegistry registry, ToolRequests requests, ToolHistory history, dev.jarvis.server.devices.AgentConnections agents,
            @Value("${jarvis.tasks.max-steps:5}") int maxSteps, @Value("${jarvis.tasks.timeout-seconds:300}") int timeoutSeconds) {
        this.jdbc = jdbc;
        this.json = json;
        this.chat = chat;
        this.applications = applications;
        this.registry = registry;
        this.requests = requests;
        this.history = history;
        this.agents = agents;
        this.maxSteps = Math.clamp(maxSteps, 1, 5);
        this.timeoutSeconds = Math.clamp(timeoutSeconds, 30, 600);
    }

    boolean exists(UUID id) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM agent_tasks WHERE id=?)").param(id).query(Boolean.class).single();
    }

    void start(ChatStore.Row row, TaskIntent.Plan plan) {
        long planning = System.nanoTime();
        if (row.device() == null) {
            chat.state(row, ChatStore.State.FAILED, "DEVICE_REQUIRED", null);
            return;
        }
        if (plan.clarify() || plan.steps().isEmpty()) {
            reject(row, plan.deterministic() ? "TASK_INTENT_UNCLEAR" : "TASK_PLAN_SCHEMA_INVALID",
                    "Chưa nhận diện được một thao tác trong câu. Hãy nêu rõ thao tác và đích.");
            return;
        }
        if (plan.steps().size() > maxSteps) {
            reject(row, "TASK_STEP_LIMIT", "Mỗi tác vụ có tối đa " + maxSteps + " bước.");
            return;
        }
        if (plan.steps().stream().anyMatch(step -> step.code().equals("channel_unresolved"))) {
            reject(row, "CHANNEL_NOT_VERIFIED", "Chưa xác minh được kênh YouTube theo tên. Hãy gửi URL kênh chính xác.");
            return;
        }
        List<TaskIntent.Step> resolved = new ArrayList<>();
        for (var step : plan.steps()) {
            if (registry.list().stream().noneMatch(tool -> tool.code().equals(step.code()) && tool.enabled())) {
                reject(row, "TASK_TOOL_UNAVAILABLE", "Công cụ trong kế hoạch hiện không khả dụng.");
                return;
            }
            if (step.appQuery() != null || step.code().equals("browser_open_in")) {
                try {
                    var snapshot = step.appQuery() == null
                            ? applications.browserSnapshot(row.owner(), row.device(), step.args().path("browser").asText())
                            : applications.snapshot(row.owner(), row.device(), false, null);
                    if (snapshot.loading()) {
                        if (row.createdAt().isBefore(OffsetDateTime.now().minusSeconds(95)))
                            reject(row, "BROWSER_RESOLUTION_TIMEOUT", "Danh sách ứng dụng chưa sẵn sàng.");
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
                        resolved.add(new TaskIntent.Step(step.code(), json.createObjectNode()
                                .put("applicationId", app.id()).put("fingerprint", app.fingerprint()), null));
                    } else {
                        var args = (ObjectNode) step.args().deepCopy();
                        String browser = args.path("browser").asText();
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
                            boolean normal = plan.steps().size() == 1
                                    && dev.jarvis.shared.protocol.BrowserDestination.navigation(url);
                            if (normal && !"https://www.youtube.com/".equals(url)
                                    && agents.toolConnection(row.device(), ToolCatalog.BROWSER_NAVIGATION) == null) {
                                reject(row, "AGENT_UNSUPPORTED", "Cần cập nhật Windows Agent để mở địa chỉ này trong trình duyệt thường.");
                                return;
                            }
                            args.put("mode", normal ? "normal" : "managed");
                        }
                        resolved.add(new TaskIntent.Step(step.code(), args, null));
                    }
                } catch (ResponseStatusException unavailable) {
                    var code = unavailable.getBody().getProperties();
                    reject(row, code == null ? "AGENT_UNSUPPORTED" : String.valueOf(code.getOrDefault("code", "AGENT_UNSUPPORTED")),
                            "Không thể xác minh ứng dụng hoặc trình duyệt trên thiết bị.");
                    return;
                }
            } else resolved.add(step);
        }

        var previousContext = recent(row);
        if (resolved.getFirst().code().equals("youtube_find") && (previousContext == null
                || !previousContext.path("url").asText().startsWith("https://www.youtube.com/"))) {
            if (resolved.size() >= maxSteps) {
                reject(row, "TASK_STEP_LIMIT", "Tác vụ cần thêm bước mở YouTube và vượt giới hạn.");
                return;
            }
            resolved.addFirst(new TaskIntent.Step("browser_open_url", json.createObjectNode()
                    .put("url", "https://www.youtube.com/"), null));
        }
        for (var step : resolved) {
            var candidate = (ObjectNode) step.args().deepCopy();
            if (step.code().startsWith("youtube_")) candidate.put("tabId", "00000000-0000-0000-0000-000000000000");
            if (ToolCatalog.arguments(step.code(), candidate) == null) {
                reject(row, "TASK_ARGUMENTS_INVALID", "Tham số trong kế hoạch không hợp lệ.");
                return;
            }
        }
        jdbc.sql("INSERT INTO agent_tasks(id,state,deadline,deterministic) VALUES (?,'READY',clock_timestamp()+? * interval '1 second',?)")
                .params(row.id(), timeoutSeconds, plan.deterministic()).update();
        UUID dependency = null;
        for (int position = 0; position < resolved.size(); position++) {
            var step = resolved.get(position);
            UUID id = UUID.randomUUID();
            jdbc.sql("""
                    INSERT INTO agent_task_steps(id,task_id,position,tool_code,arguments,dependency)
                    VALUES (?,?,?,?,CAST(? AS jsonb),?)
                    """).params(id, row.id(), position, step.code(), step.args().toString()).param(dependency).update();
            dependency = id;
        }
        LOG.info("Task {} planning ms={} receivedToPlanMs={}", row.id(), (System.nanoTime()-planning)/1_000_000,
                java.time.Duration.between(row.createdAt(), OffsetDateTime.now()).toMillis());
        advance(row);
    }

    private void reject(ChatStore.Row row, String code, String reason) {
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
        if (next.code().startsWith("youtube_")) {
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
        boolean deterministic = jdbc.sql("SELECT deterministic FROM agent_tasks WHERE id=?").param(row.id()).query(Boolean.class).single();
        long policyStarted = System.nanoTime();
        var proposed = requests.propose(row.owner(), next.id(), row.device(), next.code(), arguments, deterministic);
        LOG.info("Task {} step {} policyAndQueueMs={} denial={}", row.id(), next.id(),
                (System.nanoTime()-policyStarted)/1_000_000, proposed.errorCode());
        if (proposed.request() == null) {
            updateStep(next, "FAILED", null, null, proposed.errorCode());
            finish(row, "FAILED", proposed.errorCode());
            return;
        }
        var tool = proposed.request();
        boolean approval = tool.status() == ToolState.PENDING_APPROVAL;
        String state = approval ? "WAITING_APPROVAL" : "RUNNING";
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
        boolean verified = ChatText.verified(tool);
        String code = verified ? null : tool.errorCode() == null ? tool.status().name() : tool.errorCode();
        LOG.info("Task {} step {} request {} status {} verified {} error {} elapsedMs {}", row.id(), current.id(),
                tool.id(), tool.status(), verified, code,
                java.time.Duration.between(current.updatedAt(), OffsetDateTime.now()).toMillis());
        updateStep(current, verified ? "SUCCEEDED" : tool.status() == ToolState.UNCERTAIN ? "REQUIRES_RECONCILIATION" : "FAILED",
                tool.trusted() ? "TRUSTED_SCOPE" : tool.status() == ToolState.DENIED ? "DENIED" : "APPROVED",
                verified ? safeResult(tool) : null, code);
        if (!verified) {
            finish(row, tool.status() == ToolState.UNCERTAIN ? "REQUIRES_RECONCILIATION" : "FAILED", code);
        } else if (current.position() + 1 == steps.size()) {
            finish(row, "SUCCEEDED", null);
        } else {
            state(row.id(), "READY");
            chat.state(row, ChatStore.State.QUEUED, null, null);
        }
    }

    private static JsonNode safeResult(ToolHistory.View tool) {
        var output = (ObjectNode) tool.execution().output().deepCopy();
        // Persist only the facts used by orchestration and final summaries.
        output.retain(List.of("tabId", "url", "videoId", "state", "advancedMs", "processId",
                "applicationId", "cpuPercent", "usedBytes", "currentVolume", "drive", "usableBytes", "status", "browser", "launchPid"));
        return output;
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
        long verified = steps.stream().filter(step -> step.state().equals("SUCCEEDED")).count();
        String finalState = terminal.equals("FAILED") && verified > 0 ? "PARTIALLY_SUCCEEDED" : terminal;
        jdbc.sql("UPDATE agent_task_steps SET state='SKIPPED',updated_at=clock_timestamp() WHERE task_id=? AND state='READY'")
                .param(row.id()).update();
        state(row.id(), finalState);
        var summary = new ArrayList<String>();
        for (var step : steps) {
            if (step.state().equals("SUCCEEDED")) summary.add(describe(step));
        }
        if (!finalState.equals("SUCCEEDED")) {
            summary.add(switch (finalState) {
                case "CANCELLED" -> "Đã hủy các bước còn lại.";
                case "TIMED_OUT" -> "Tác vụ đã hết thời gian.";
                case "REQUIRES_RECONCILIATION" -> "Chưa xác định được kết quả bước đã gửi. Các bước sau đã dừng.";
                default -> List.of("PLAYBACK_BLOCKED", "PLAYBACK_TIMEOUT", "TARGET_CLOSED").contains(error)
                        ? "Chưa xác minh được video đã phát. Bạn có thể mở liên kết YouTube đã tìm thấy trong trình duyệt thường."
                        : "Bước tiếp theo chưa hoàn tất" + (error == null ? "." : " (" + error + ").");
            });
        }
        chat.message(row.id(), row.conversation(), "TOOL_RESULT", String.join(" ", summary));
        var chatState = finalState.equals("SUCCEEDED") ? ChatStore.State.SUCCEEDED
                : finalState.equals("CANCELLED") ? ChatStore.State.CANCELLED : ChatStore.State.FAILED;
        chat.state(row, chatState, error, row.tool());
        LOG.info("Task {} final {} elapsedMs={}", row.id(), finalState,
                java.time.Duration.between(row.createdAt(), OffsetDateTime.now()).toMillis());
    }

    private String describe(StepView step) {
        var result = step.verifiedResult();
        return switch (step.code()) {
            case "browser_open_in", "browser_open_url" -> result.has("launchPid")
                    ? "Đã gửi địa chỉ trang tới "  + result.path("browser").asText() + "."
                    : "Đã xác minh điều hướng trang web"
                    + (result.has("browser") ? " bằng " + result.path("browser").asText() : "") + ".";
            case "youtube_find" -> "Đã tìm thấy video công khai.";
            case "youtube_media" -> switch (result.path("state").asText()) {
                case "PLAYING_VERIFIED" -> "Đã xác minh video đang phát.";
                case "RESUMED_VERIFIED" -> "Đã xác minh video phát tiếp.";
                case "PAUSED", "PAUSED_VERIFIED" -> "Đã xác minh video tạm dừng.";
                case "MUTED" -> "Đã tắt tiếng video.";
                default -> "Đã bật tiếng video.";
            };
            case "open_application" -> "Agent đã khởi chạy ứng dụng, mã tiến trình " + result.path("processId").asLong() + ".";
            case "get_system_metrics" -> String.format(java.util.Locale.ROOT, "RAM đang dùng %.1f GB, CPU %.0f%%.",
                    result.path("usedBytes").asLong() / 1073741824.0, result.path("cpuPercent").asDouble());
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
                        time(rs,"deadline"), time(rs,"created_at"), time(rs,"updated_at"), steps(id)))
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
                    OffsetDateTime deadline, OffsetDateTime createdAt, OffsetDateTime updatedAt, List<StepView> steps) {}
    record StepView(UUID id, int position, String code, JsonNode arguments, UUID dependency, String state,
                    UUID requestId, String permission, JsonNode verifiedResult, String errorCode,
                    OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
}

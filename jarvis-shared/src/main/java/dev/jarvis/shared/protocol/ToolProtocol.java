package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class ToolProtocol {

    public static final String OPEN_APPLICATION = "open_application";
    public static final String NOTEPAD = "notepad";
    public static final Map<String, String> NOTEPAD_ARGUMENTS = Map.of("appKey", NOTEPAD);

    private ToolProtocol() {
    }

    public static final String TASK_SCOPE_CAPABILITY = "task_scope_v1";
    public static final String WINDOW_SCOPE_CAPABILITY = "window_scope_v1";
    public static final String ACQUIRE_WINDOW = "acquire";
    /** Server-owned task identity. An optional first observation is a restriction, never a permit or a model field. */
    public record ExecutionTask(UUID id, String startedAt, @JsonInclude(JsonInclude.Include.NON_NULL) String windowAnchor,
            @JsonInclude(JsonInclude.Include.NON_NULL) UUID interruptedRequest) {
        public ExecutionTask(UUID id, String startedAt) { this(id,startedAt,null,null); }
        public ExecutionTask(UUID id, String startedAt,String anchor) { this(id,startedAt,anchor,null); }
        public ExecutionTask {
            Objects.requireNonNull(id);
            if(startedAt==null||startedAt.length()>35)throw new IllegalArgumentException("Invalid task time");
            Instant.parse(startedAt);
            if (windowAnchor != null && !ACQUIRE_WINDOW.equals(windowAnchor) && !windowAnchor.matches("win_[0-9a-f]{16}"))
                throw new IllegalArgumentException("Invalid window anchor");
        }
    }
    public record Execute(UUID requestId, String toolCode, Map<String, String> arguments, String expiresAt,
            @JsonInclude(JsonInclude.Include.NON_NULL) ExecutionTask task) implements AgentProtocol.Message {
        public Execute(UUID requestId,String toolCode,Map<String,String> arguments,String expiresAt) {
            this(requestId,toolCode,arguments,expiresAt,null);
        }
        public Execute {
            Objects.requireNonNull(requestId);
            if (toolCode == null || !toolCode.matches("[a-z][a-z0-9_]{0,63}") || arguments == null
                    || arguments.size() > 16 || expiresAt == null || expiresAt.length() > 35) {
                throw new IllegalArgumentException("Invalid tool execution frame");
            }
            arguments = Map.copyOf(arguments);
            Instant expiry=Instant.parse(expiresAt);
            if(task!=null&&Instant.parse(task.startedAt()).isAfter(expiry))throw new IllegalArgumentException("Task starts after request expiry");
        }
    }

    public record Accepted(UUID requestId) implements AgentProtocol.Message {
        public Accepted {
            Objects.requireNonNull(requestId);
        }
    }

    public record Cancel(UUID requestId) implements AgentProtocol.Message {
        public Cancel {
            Objects.requireNonNull(requestId);
        }
    }

    /** Same-process quiescence. Counts can only describe an interruption, never a successful tool result. */
    public record Halted(java.util.List<UUID> requestIds,
                         @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<UUID,JsonNode> interruptions)
            implements AgentProtocol.Message {
        public Halted(java.util.List<UUID> ids) { this(ids,Map.of()); }
        public Halted {
            requestIds = java.util.List.copyOf(requestIds);
            if (requestIds.isEmpty() || requestIds.size() > 64 || requestIds.stream().distinct().count() != requestIds.size())
                throw new IllegalArgumentException("Invalid halt confirmation");
            var evidence=new java.util.HashMap<UUID,JsonNode>();
            if (interruptions!=null) for (var e:interruptions.entrySet()) {
                if (!requestIds.contains(e.getKey()) || !InputInterruption.valid(e.getValue()))
                    throw new IllegalArgumentException("Invalid interrupted request");
                evidence.put(e.getKey(),e.getValue().deepCopy());
            }
            interruptions=Map.copyOf(evidence);
        }
    }

    public record HaltRecorded(java.util.List<UUID> requestIds) implements AgentProtocol.Message {
        public HaltRecorded { requestIds = new Halted(requestIds).requestIds(); }
    }

    public record Result(UUID requestId, Output output, Error errorCode,
                         @JsonInclude(JsonInclude.Include.NON_NULL) JsonNode interruption) implements AgentProtocol.Message {
        public Result(UUID id, Output out, Error error) { this(id,out,error,null); }
        public Result {
            if (interruption!=null) {
                if ((errorCode!=Error.CANCELLED && errorCode!=Error.STOP_UNQUIESCED) || !InputInterruption.valid(interruption))
                    throw new IllegalArgumentException("Invalid interrupted result");
                interruption=interruption.deepCopy();
            }
            Objects.requireNonNull(requestId);
            if ((output == null) == (errorCode == null)) {
                throw new IllegalArgumentException("Tool result needs exactly one outcome");
            }
        }
    }

    public record Output(@JsonInclude(JsonInclude.Include.NON_NULL) String appKey,
                         boolean started, long processId,
                         @JsonInclude(JsonInclude.Include.NON_NULL) JsonNode data) {
        public Output(String appKey, boolean started, long processId) {
            this(appKey, started, processId, null);
        }

        public Output(JsonNode data) {
            this(null, false, 0, data);
        }

        public Output {
            if (data == null) {
                if (!ToolCatalog.valid(OPEN_APPLICATION, Map.of("appKey", Objects.requireNonNull(appKey)))
                        || !started || processId <= 0) {
                    throw new IllegalArgumentException("Invalid process-start result");
                }
            } else if (!data.isObject() || appKey != null || started || processId != 0) {
                throw new IllegalArgumentException("Invalid structured result");
            }
        }
    }

    public enum Error {
        VIDEO_NOT_FOUND, PLAYBACK_BLOCKED, PLAYBACK_TIMEOUT, TARGET_CLOSED, BROWSER_IDENTITY_CHANGED, CONTENT_NOT_READY,
        UNSUPPORTED_TOOL, INVALID_ARGUMENTS, DEADLINE_EXCEEDED, CANCELLED, STOP_UNQUIESCED,
        UNSUPPORTED_PLATFORM, EXECUTABLE_UNAVAILABLE, LAUNCH_FAILED, AUDIO_UNAVAILABLE, NATIVE_ERROR,
        PATH_BLOCKED, FILE_NOT_FOUND, ACCESS_DENIED, FILE_TYPE_BLOCKED, ALREADY_EXISTS,
        URL_BLOCKED, BROWSER_UNAVAILABLE, TAB_NOT_FOUND, TAB_LIMIT, NAVIGATION_FAILED, RESPONSE_TOO_LARGE,
        WINDOW_NOT_FOUND, APP_NOT_RUNNING, CLIPBOARD_UNAVAILABLE,
        UPLOAD_UNCONFIGURED, UPLOAD_UNAUTHORIZED, UPLOAD_FORBIDDEN, UPLOAD_FAILED
    }
}

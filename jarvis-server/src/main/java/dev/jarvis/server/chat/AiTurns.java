package dev.jarvis.server.chat;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.LoggerFactory;
import java.util.*;

import static dev.jarvis.server.chat.ChatStore.State.*;

@Service
class AiTurns {
    private LoopCoordinator loop;
    @org.springframework.beans.factory.annotation.Autowired void nativeLoop(LoopCoordinator loop) { this.loop=loop; }
    private final CloudConsents consents;
    private final ChatStore store;
    private final AiProviders providers;
    private final AiSettings.Limits limits;
    private final AiUsage usage;
    private final DeepSeekCloudProvider deepseek;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    private final dev.jarvis.server.speech.SpeechService speech;
    private final dev.jarvis.server.tools.ToolPermissions toolPermissions;
    private static final String NEXA_CONFIRM = "confirm:";
    private final org.springframework.context.ApplicationEventPublisher events;
    private static final Set<String> NEXA_UI = Set.of("open_settings", "open_memory", "open_history", "ambient", "workspace", "copy_reply");

    AiTurns(CloudConsents consents, ChatStore store,AiProviders providers,AiSettings settings,AiUsage usage,DeepSeekCloudProvider deepseek,
            com.fasterxml.jackson.databind.ObjectMapper json,dev.jarvis.server.speech.SpeechService speech,
            dev.jarvis.server.tools.ToolPermissions toolPermissions,org.springframework.context.ApplicationEventPublisher events) {
        this.consents=consents;this.store=store;this.providers=providers;this.limits=settings.limits();this.usage=usage;this.deepseek=deepseek;
        this.json=json;this.speech=speech;this.toolPermissions=toolPermissions;this.events=events;
    }

    @Transactional public ChatStore.Conversation create(UUID owner,String title) {
        store.lockOwner(owner);
        var conversation=store.create(owner,title.strip());
        store.changed(owner,null);
        return conversation;
    }
    @Transactional public void delete(UUID owner,UUID conversation) {
        store.lockOwner(owner); store.requireConversation(owner,conversation);
        if(store.busy(conversation)) throw new ResponseStatusException(HttpStatus.CONFLICT,"Cancel or finish the active turn first.");
        store.delete(owner,conversation); store.changed(owner,null);
    }
    @Transactional public ChatStore.Turn send(UUID owner,UUID conversation,UUID key,String input,String providerId,
            String model,UUID device,boolean consent) {
        return submit(owner,conversation,key,input,providerId,model,device,consent,null,null);
    }

    private ChatStore.Row boundControl(UUID owner, UUID id, UUID device) {
        if (device == null || !store.ownsDevice(owner,device))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Task not found");
        store.lockOwner(owner);
        var row = store.find(id).filter(r -> owner.equals(r.owner()) && device != null && device.equals(r.device()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Task not found"));
        if (!store.ownsDevice(owner,device) || loop == null || !loop.handles(id))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Task not found");
        return row;
    }

    @Transactional public CoordinatorProjection pause(UUID owner, UUID id, UUID device) {
        var row = boundControl(owner,id,device);
        loop.pauseByOwner(row);
        return loop.projection(owner,row.conversation());
    }

    @Transactional public ChatStore.Turn resume(UUID owner, UUID id, UUID device, UUID key, boolean consent) {
        return continueWith(owner,id,device,key,consent,null);
    }

    @Transactional public ChatStore.Turn chooseWindow(UUID owner,UUID id,UUID device,UUID key,boolean consent,
                                                    ExistingWindowIntent.Choice choice) {
        if (choice==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Window choice required");
        return continueWith(owner,id,device,key,consent,choice);
    }

    private ChatStore.Turn continueWith(UUID owner,UUID id,UUID device,UUID key,boolean consent,ExistingWindowIntent.Choice choice) {
        var row = boundControl(owner,id,device);
        var replay = store.replay(row.conversation(),key);
        if (replay.isPresent()) {
            if (!loop.matchesContinuation(replay.get().id(),id,choice))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"Different operation for idempotency key");
            return store.view(replay.get());
        }
        if (!loop.canContinue(row,choice) || !consents.valid(id) || store.busy(row.conversation()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Task cannot resume");
        // No replacement command. Re-authorize the provider and preserve the exact original instruction.
        return submit(owner,row.conversation(),key,row.input(),row.provider(),row.model(),device,consent,id,choice);
    }

    private ChatStore.Turn submit(UUID owner,UUID conversation,UUID key,String input,String providerId,
            String model,UUID device,boolean consent,UUID continuation,ExistingWindowIntent.Choice choice) {
        store.lockOwner(owner); store.requireConversation(owner,conversation);
        input=input.strip();
        if(ChatText.containsCredential(input)||deepseek.containsConfiguredKey(input))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Remove credentials before sending a chat message.");
        var provider=providers.select(providerId,model);
        var prior=store.replay(conversation,key);
        if(prior.isPresent()) {
            var row=prior.get();
            if(!input.equals(row.input())||!provider.id().equals(row.provider())||
                    (model!=null&&!model.equals(row.model()))||!Objects.equals(device,row.device()))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"Idempotency key is bound to another message.");
            return store.view(row);
        }
        if(providerId==null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Select the cloud provider explicitly before consenting to processing.");
        var grant = consents.authorize(owner,provider.id(),consent);
        if(grant!=null) consent=true;
        if(device!=null&&!store.ownsDevice(owner,device)) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Device not found.");
        UUID controlTarget = null;
        LoopStore.Run superseded = null;
        if (store.busy(conversation)) {
            UUID activeTarget = store.controlTarget(owner, conversation, device).orElseThrow(() ->
                    new ResponseStatusException(HttpStatus.CONFLICT, "This conversation has a turn in progress."));
            if (loop != null && loop.handles(activeTarget)) {
                superseded = loop.steerActiveRunInTx(activeTarget, owner);
            } else {
                controlTarget = activeTarget;
            }
        }
        // A WAITING_USER loop is not busy, but its chat row can still occupy the unique active
        // conversation slot. Retire only that chat row under the lock before the replacement insert.
        // The loop and its receipts remain available for carryover. A failed send rolls back both changes.
        if (controlTarget == null && superseded == null && loop != null) loop.releaseWaitingSlot(owner,conversation);
        if(store.pending(owner)>=8) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Too many AI turns are queued.");
        UUID id=store.enqueue(conversation,key,provider.id(),provider.model(),device,input,consent,controlTarget);
        if(grant!=null) consents.bind(id,grant.revision());
        if(controlTarget==null) {
            if(loop==null)throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Native execution unavailable.");
            var current = store.find(id).orElseThrow();
            if (continuation != null) loop.continuePaused(current,continuation,choice);
            else if (superseded == null) loop.create(current);
            else loop.create(current, superseded);
        }
        store.changed(owner,conversation);
        return store.view(store.find(id).orElseThrow());
    }
    @Transactional public ChatStore.Turn cancel(UUID owner,UUID id) {
        store.lockOwner(owner);
        var row=store.find(id).filter(item->owner.equals(item.owner()))
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"AI turn not found."));
        if(loop!=null&&loop.handles(id)) {
            var target = loop.stopTarget(row);
            loop.cancelByOwner(target);
            return store.view(store.find(target.id()).orElseThrow());
        }
        if(row.status()==QUEUED||row.status()==RUNNING||row.status()==CANCELLED) {
            if(row.status()!=CANCELLED) store.state(row,CANCELLED,null,row.tool());
        } else throw new ResponseStatusException(HttpStatus.CONFLICT,"Only active turns can be cancelled.");
        return store.view(store.find(id).orElseThrow());
    }

    @Transactional public Work claim(UUID id) {
        var row=locked(id);
        if(row==null||row.status()!=QUEUED) return null;
        // A durable native run owns this turn, including during recovery.
        if(loop!=null && loop.handles(id)) return null;
        // A missing native run must never create a second plan or replay a queued action.
        if(row.nexaTarget()==null){failQueued(row,"NATIVE_RUN_REQUIRED");return null;}
        if(!"deepseek".equals(row.provider())){failQueued(row,"PROVIDER_RETIRED");return null;}
        if(!deepseek.status(DeepSeekCloudProvider.MODEL).available()){failQueued(row,"PROVIDER_UNAVAILABLE");return null;}
        String input="An existing task is running. Identify only an explicit interruption request in the quoted data. "
                +"Reply with exactly cancel_task, stop_speech or none. Other goals and ambiguity mean none. Data: "
                +json.valueToTree(row.input());
        if(ChatText.containsCredential(input)||deepseek.containsConfiguredKey(input)){failQueued(row,"SENSITIVE_CONTENT");return null;}
        var body=deepseek.buildNativeRequest(List.of(NativeMessage.user(input)),Set.of());
        int bytes=ChatText.bytes(body.toString());
        if(bytes>limits.maxContextBytes()){failQueued(row,"NATIVE_CONTEXT_LIMIT");return null;}
        String error=usage.reserve(row,DeepSeekCloudProvider.MODEL,bytes+limits.maxOutputTokens());
        if(error!=null){failQueued(row,error);return null;}
        store.state(row,RUNNING,null,row.tool());
        return new Work(id,DeepSeekCloudProvider.MODEL,List.of(new AiProvider.ContextMessage("user",input)),row.provider());
    }

    NativeReply respond(Work work) throws InterruptedException {
        consents.requireValid(work.id());
        if(!"deepseek".equals(work.provider()))throw new AiProvider.Failure("PROVIDER_RETIRED");
        if(work.context().size()!=1)throw new AiProvider.Failure("NATIVE_CONTEXT_LIMIT");
        var reply=deepseek.requestNative(List.of(NativeMessage.user(work.context().getFirst().content())),Set.of());
        store.actualModel(work.id(),DeepSeekCloudProvider.MODEL);
        return reply;
    }

    static String interruption(NativeReply reply){
        if(!reply.toolCalls().isEmpty())return "none";
        return switch(Objects.toString(reply.content(),"").strip()){
            case "cancel_task" -> "cancel_task";
            case "stop_speech" -> "stop_speech";
            default -> "none";
        };
    }
    @Transactional public void complete(Work work,NativeReply reply) {
        var row=locked(work.id());
        if(row==null)return;
        usage.record(work.id(),reply.usage());
        if(row.status()!=RUNNING)return;
        if(!consents.valid(row.id())){markFailed(row,"CLOUD_CONSENT_REVOKED");return;}
        if(row.nexaTarget()==null){markFailed(row,"NATIVE_RUN_REQUIRED");return;}
        String action=interruption(reply);
        if("none".equals(action))
            finishControl(row,"control_only","Đang có tác vụ chạy. Bạn có thể dừng tác vụ hoặc dừng đọc.");
        else if(!toolPermissions.allowsNexaControl(row.owner(),row.device()))
            finishControl(row,"control_blocked","Quyền điều khiển NEXA đang bị chặn hoặc chưa có thiết bị.");
        else finishControl(row,NEXA_CONFIRM+action,"Xác nhận trên giao diện để thực hiện lệnh NEXA.");
    }

    private void executeControl(ChatStore.Row row, String action) {
        if (row.nexaTarget() != null && !Set.of("cancel_task", "stop_speech").contains(action)) {
            finishControl(row, "control_only", "Chỉ có thể dừng tác vụ hoặc dừng đọc trong khi tác vụ khác đang chạy.");
            return;
        }
        if (NEXA_UI.contains(action)) {
            if ("copy_reply".equals(action) && store.previousAnswer(row).isEmpty()) {
                finishControl(row, "no_reply", "Chưa có câu trả lời trước đó của thiết bị trong cuộc trò chuyện này.");
                return;
            }
            finishControl(row, action, "Yêu cầu đã sẵn sàng trên giao diện NEXA.");
            return;
        }
        if (row.device() == null || !store.ownsDevice(row.owner(), row.device())) {
            finishControl(row, "no_device", "Hãy chọn thiết bị của cuộc trò chuyện trước.");
            return;
        }
        String answer = switch (action) {
            case "cancel_task" -> {
                var target = row.nexaTarget() == null ? Optional.<ChatStore.Row>empty() : store.find(row.nexaTarget());
                var cancellable = target.filter(t -> sameScope(row, t)
                        && Set.of(QUEUED, RUNNING, WAITING_TOOL).contains(t.status()));
                if (cancellable.isEmpty()) yield "Không còn tác vụ đang chạy trên thiết bị trong cuộc trò chuyện này.";
                var cancelled = cancel(row.owner(), cancellable.get().id());
                events.publishEvent(new ControlCancelled(cancelled.id()));
                yield cancelled.status() == CANCELLED ? "Đã hủy tác vụ trong cuộc trò chuyện này."
                        : "Đã yêu cầu hủy. Kết quả thao tác đã gửi có thể chưa xác định.";
            }
            case "stop_speech" -> {
                speech.stop(row.owner(), row.device());
                yield "Đã gửi yêu cầu dừng đọc tới thiết bị đã chọn.";
            }
            case "replay_reply" -> {
                var previous = store.previousAnswer(row);
                if (previous.isEmpty()) yield "Chưa có câu trả lời trước đó để đọc lại trên thiết bị này.";
                try {
                    speech.replayCached(row.owner(), row.device(), previous.get());
                    yield "Đã gửi yêu cầu đọc lại câu trả lời trước.";
                } catch (ResponseStatusException unavailable) {
                    yield "Âm thanh câu trả lời trước hiện không sẵn có để phát lại.";
                }
            }
            default -> throw new AiProvider.Failure("NEXA_CONTROL_SCOPE");
        };
        finishControl(row, action, answer);
    }

    private static boolean sameScope(ChatStore.Row command, ChatStore.Row target) {
        return command.owner().equals(target.owner()) && command.conversation().equals(target.conversation())
                && command.device() != null && command.device().equals(target.device());
    }

    private void finishControl(ChatStore.Row row, String action, String reply) {
        store.nexaAction(row.id(), action);
        store.controlReply(row, reply);
        store.state(row, SUCCEEDED, null, null);
    }

    @Transactional public UiAction takeUiAction(UUID owner, UUID conversation, UUID device, UUID id, boolean allow) {
        store.lockOwner(owner);
        var row = store.find(id).filter(t -> owner.equals(t.owner()) && conversation.equals(t.conversation())
                && Objects.equals(device, t.device())).orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.NOT_FOUND, "NEXA command not found."));
        String pending = Objects.toString(row.nexaAction(), "");
        if (!pending.startsWith(NEXA_CONFIRM) || !store.claimNexaUi(id)) return null;
        if (!allow) {
            finishControl(row, "control_denied", "Đã từ chối lệnh NEXA.");
            return null;
        }
        if (!consents.valid(id) || !toolPermissions.allowsNexaControl(owner, device)) {
            finishControl(row, "control_blocked", "Quyền điều khiển NEXA hoặc đồng ý Cloud đã thay đổi.");
            return null;
        }
        String action = pending.substring(NEXA_CONFIRM.length());
        executeControl(row, action);
        if (!NEXA_UI.contains(action)) return null;
        if (!"copy_reply".equals(action)) return new UiAction(action, null);
        String text = store.previousAnswer(row).flatMap(store::find).filter(t -> sameScope(row, t))
                .map(t -> t.reply() == null || t.reply().isBlank() ? t.result() : t.reply()).orElse("");
        String cleaned = dev.jarvis.shared.protocol.ToolCatalog.redact(text);
        if (cleaned.isBlank() || ChatText.containsCredential(cleaned) || deepseek.containsConfiguredKey(cleaned)) return null;
        return new UiAction(row.nexaAction(), cleaned);
    }

    record UiAction(String action, String text) {}
    record ControlCancelled(UUID id) {}

    private void failQueued(ChatStore.Row row,String error) {
        store.message(row.id(),row.conversation(),"REPLY",
                ("CLOUD_TOKEN_BUDGET".equals(error)
                    ? "Ngân sách token còn lại trong ngày không đủ cho phần dự trù của lượt này (CLOUD_TOKEN_BUDGET)."
                    : "Không thể xử lý bằng AI ("+error+").") + " Chưa gửi thao tác mới đến Windows.");
        store.state(row,FAILED,error,row.tool());
        log(row.id(),"FINAL_RESPONSE_CREATED");
    }

    @Transactional public void fail(UUID id,String code) {
        var row=locked(id);
        if(row!=null&&(row.status()==RUNNING||row.status()==QUEUED)) {
            markFailed(row,code);
        }
    }
    @Transactional public void fail(UUID id, String code, String diagnostic) {
        var row = locked(id);
        if (row != null && (row.status() == RUNNING || row.status() == QUEUED)) {
            store.failureDetails(id, diagnostic, null);
            markFailed(row, code, diagnostic);
        }
    }
    private void markFailed(ChatStore.Row row, String code) {
        markFailed(row, code, null);
    }

    private void markFailed(ChatStore.Row row, String code, String diagnostic) {
        String message = "AI chưa hoàn tất yêu cầu (" + code + ").";
        if("deepseek".equals(row.provider())) {
            message=switch(code){case "PROVIDER_AUTH"->"DeepSeek từ chối xác thực. Kiểm tra API key trên Server.";case "PROVIDER_QUOTA"->"DeepSeek báo không đủ số dư hoặc hạn mức.";case "PROVIDER_RATE_LIMIT"->"DeepSeek đang giới hạn tốc độ. Vui lòng thử lại sau.";case "PROVIDER_RETIRED"->"Model cũ đã ngừng sử dụng. Chọn DeepSeek V4.1 Flash.";default->message;};
        }
        store.message(row.id(), row.conversation(), "REPLY", message);
        store.state(row, FAILED, code, row.tool());
        log(row.id(), "FINAL_RESPONSE_CREATED");
    }
    private ChatStore.Row locked(UUID id) {
        var row=store.find(id).orElse(null);
        if(row==null) return null;
        store.lockOwner(row.owner());
        return store.find(id).orElse(null);
    }
    private static void log(UUID id,String event) {
        LoggerFactory.getLogger(AiTurns.class).info("Semantic turn {} {}",id,event);
    }
    record Work(UUID id,String model,List<AiProvider.ContextMessage> context,String provider) {}

    // Session 13A Contract F (Trace v1) pure static sanitizer; never emits prompts, URLs, credentials, paths, or titles.
    static final Set<String> TRACE_STAGES = Set.of(
            "AI_REQUEST_CREATED", "AI_RESPONSE_RECEIVED", "VALIDATION_FAILED", "POLICY_REJECTED",
            "CLARIFICATION_REQUIRED", "PLAN_COMPILED", "STEP_DISPATCHED", "STEP_SUCCEEDED",
            "STEP_FAILED", "EVIDENCE_VERIFIED", "FINAL_RESPONSE_CREATED", "RECONCILED", "DONE");
    static final Set<String> TRACE_EVIDENCE_KINDS = Set.of(
            "SUBMITTED", "NAVIGATION_VERIFIED", "RESULTS_VERIFIED",
            "MEDIA_PROGRESS_VERIFIED", "STATE_READBACK", "NONE");
    private static final java.util.regex.Pattern TRACE_RELEASE_PATTERN =
            java.util.regex.Pattern.compile("(?:nexa|session)-[a-z0-9-]{2,48}");
    private static final java.util.regex.Pattern TRACE_STEP_PATTERN =
            java.util.regex.Pattern.compile("(?:step[_-][a-z0-9_-]{1,24}|s[0-9]{1,3})");
    private static final java.util.regex.Pattern TRACE_REASON_PATTERN =
            java.util.regex.Pattern.compile("[A-Z0-9_]{2,48}(?:@/[a-zA-Z0-9_./-]{1,64})?");

    record TraceEvent(
            String releaseId,
            UUID turnId,
            int planVersion,
            String stepId,
            UUID requestId,
            String stage,
            String reason,
            String evidenceKind,
            Long elapsedMs) {}

    static TraceEvent trace(
            String releaseId,
            UUID turnId,
            int planVersion,
            String stepId,
            UUID requestId,
            String stage,
            String reason,
            String evidenceKind,
            Long elapsedMs) {
        String safeRelease = sanitizeToken(releaseId, TRACE_RELEASE_PATTERN, "<invalid>");
        UUID safeTurn = Objects.requireNonNull(turnId, "turnId");
        int safeVersion = Math.max(0, planVersion);
        String safeStep = sanitizeOptionalToken(stepId, TRACE_STEP_PATTERN, "<redacted>");
        String safeStage = (stage != null && TRACE_STAGES.contains(stage)) ? stage : "<invalid>";
        String safeReason = sanitizeOptionalToken(reason, TRACE_REASON_PATTERN, "<redacted>");
        String safeEvidence = sanitizeOptionalEnum(evidenceKind, TRACE_EVIDENCE_KINDS, "<invalid>");
        Long safeElapsed = (elapsedMs != null && elapsedMs >= 0L && elapsedMs <= 86_400_000L) ? elapsedMs : null;
        return new TraceEvent(safeRelease, safeTurn, safeVersion, safeStep, requestId, safeStage, safeReason, safeEvidence, safeElapsed);
    }

    static String traceJson(com.fasterxml.jackson.databind.ObjectMapper mapper, TraceEvent event) {
        var node = Objects.requireNonNull(mapper, "mapper").createObjectNode();
        node.put("releaseId", event.releaseId());
        node.put("turnId", event.turnId().toString());
        node.put("planVersion", event.planVersion());
        if (event.stepId() != null) node.put("stepId", event.stepId());
        if (event.requestId() != null) node.put("requestId", event.requestId().toString());
        node.put("stage", event.stage());
        if (event.reason() != null) node.put("reason", event.reason());
        if (event.evidenceKind() != null) node.put("evidenceKind", event.evidenceKind());
        if (event.elapsedMs() != null) node.put("elapsedMs", event.elapsedMs());
        try {
            return mapper.writeValueAsString(node);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize TraceEvent", ex);
        }
    }

    private static boolean looksLikeSensitiveToken(String value) {
        if (ChatText.containsCredential(value)) return true;
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.startsWith("aiza")
                || lower.startsWith("sk-")
                || lower.startsWith("ghp_")
                || lower.contains("secret")
                || lower.contains("fake_session")
                || lower.contains("session=")
                || lower.contains("jsessionid")
                || lower.contains("password")
                || lower.contains("bearer")
                || lower.contains("cookie")
                || value.contains(":")
                || value.contains("=");
    }

    private static String sanitizeToken(String value, java.util.regex.Pattern allowed, String fallback) {
        if (value == null || value.isBlank() || looksLikeSensitiveToken(value) || !allowed.matcher(value).matches()) {
            return fallback;
        }
        return value;
    }

    private static String sanitizeOptionalToken(String value, java.util.regex.Pattern allowed, String fallback) {
        if (value == null || value.isBlank()) return null;
        if (looksLikeSensitiveToken(value) || !allowed.matcher(value).matches()) {
            return fallback;
        }
        return value;
    }

    private static String sanitizeOptionalEnum(String value, Set<String> allowed, String fallback) {
        if (value == null || value.isBlank()) return null;
        return allowed.contains(value) ? value : fallback;
    }
}

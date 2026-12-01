package dev.jarvis.server.chat;

import dev.jarvis.server.tools.ToolRegistry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.LoggerFactory;
import java.util.*;

import static dev.jarvis.server.chat.ChatStore.State.*;

@Service
class AiTurns {
    private final CloudConsents consents;
    private final ChatStore store;
    private final AiProviders providers;
    private final AiSettings.Limits limits;
    private final AiUsage usage;
    private final QwenCloudProvider qwen;
    private final ToolRegistry registry;
    private final AgentTasks tasks;
    private final SemanticPlans plans;
    private final SemanticRuns runs;
    private final String plannerModel;
    private final VerifiedVideoLists videoLists;
    private final GeminiModelRouter gemini;
    private final GeminiPreferences geminiPreferences;
    private final GeminiSettings geminiSettings;
    private final com.fasterxml.jackson.databind.ObjectMapper json;

    AiTurns(CloudConsents consents, ChatStore store,AiProviders providers,AiSettings settings,AiUsage usage,QwenCloudProvider qwen,
            ToolRegistry registry,AgentTasks tasks,SemanticPlans plans,SemanticRuns runs,VerifiedVideoLists videoLists,
            GeminiModelRouter gemini,GeminiPreferences geminiPreferences,GeminiSettings geminiSettings,com.fasterxml.jackson.databind.ObjectMapper json,
            @org.springframework.beans.factory.annotation.Value("${jarvis.ai.planner-model:}") String plannerModel) {
        this.consents=consents; this.store=store; this.providers=providers; this.limits=settings.limits(); this.usage=usage; this.qwen=qwen;
        this.registry=registry; this.tasks=tasks; this.plans=plans; this.runs=runs; this.plannerModel=plannerModel.strip(); this.videoLists=videoLists;
        this.gemini=gemini;this.geminiPreferences=geminiPreferences;this.geminiSettings=geminiSettings;this.json=json;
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
        store.lockOwner(owner); store.requireConversation(owner,conversation);
        input=input.strip();
        if(ChatText.containsCredential(input)||qwen.containsConfiguredKey(input)||geminiSettings.containsKey(input))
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
        if(providerId==null && "gemini".equals(provider.id()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Select Gemini explicitly before consenting to Google processing.");
        var grant = "mock".equals(provider.id()) ? null : consents.authorize(owner,provider.id(),consent);
        if(grant!=null) consent=true;
        if(device!=null&&!store.ownsDevice(owner,device)) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Device not found.");
        if(store.busy(conversation)) throw new ResponseStatusException(HttpStatus.CONFLICT,"This conversation has a turn in progress.");
        if(store.pending(owner)>=8) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Too many AI turns are queued.");
        GeminiPreferences.Scope scope;
        try{scope="gemini".equals(provider.id()) ? geminiPreferences.scope(provider.model()) : null;}
        catch(AiProvider.Failure denied){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,denied.code());}
        UUID id=store.enqueue(conversation,key,provider.id(),provider.model(),device,input,consent);
        if(grant!=null) consents.bind(id,grant.revision());
        if(scope!=null) store.geminiScope(id,scope,json);
        store.changed(owner,conversation);
        return store.view(store.find(id).orElseThrow());
    }
    @Transactional public ChatStore.Turn cancel(UUID owner,UUID id) {
        store.lockOwner(owner);
        var row=store.find(id).filter(item->owner.equals(item.owner()))
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"AI turn not found."));
        if((row.status()==QUEUED||row.status()==WAITING_TOOL||row.status()==RUNNING)&&tasks.exists(id)) {
            tasks.cancel(row,"CANCELLED");
        } else if(row.status()==QUEUED||row.status()==RUNNING||row.status()==CANCELLED) {
            if(row.status()!=CANCELLED) store.state(row,CANCELLED,null,row.tool());
        } else throw new ResponseStatusException(HttpStatus.CONFLICT,"Only active turns can be cancelled.");
        runs.stage(id,"DONE");
        return store.view(store.find(id).orElseThrow());
    }

    @Transactional public Work claim(UUID id) {
        var row=locked(id);
        if(row==null||row.status()!=QUEUED) return null;
        var pending = runs.pendingPlan(id);
        if (pending.isPresent()) { tasks.start(row,pending.get()); return null; }
        if (tasks.exists(id) && !runs.review(id)) {
            if (runs.exists(id)) tasks.advance(row);
            else tasks.cancel(row,"CANCELLED");
            return null;
        }
        if(!Set.of("qwen","gemini").contains(row.provider())) { failQueued(row,"SEMANTIC_PROVIDER_REQUIRED"); return null; }
        if(!row.consent() || !consents.valid(id)) { failQueued(row,"CLOUD_CONSENT_REQUIRED"); return null; }
        GeminiPreferences.Scope scope="gemini".equals(row.provider()) ? store.geminiScope(id,json) : null;
        String model = scope!=null ? scope.models().getFirst() : plannerModel.isBlank() ? row.model() : plannerModel;
        if(scope==null&&!qwen.status(model).available()) { failQueued(row,"PROVIDER_UNAVAILABLE"); return null; }
        var video = videoLists.latest(row);
        String context=runs.context(row, video.map(videoLists::context).orElse(null)).toString();
        String catalog=plans.catalog(registry.list()).toString();
        if(ChatText.containsCredential(context)||qwen.containsConfiguredKey(context)||geminiSettings.containsKey(context)) { failQueued(row,"SENSITIVE_CONTENT"); return null; }
        if(ChatText.bytes(context)>limits.maxContextBytes()) { failQueued(row,"SEMANTIC_CONTEXT_LIMIT"); return null; }
        String error=usage.reserve(row,model,ChatText.bytes(context)+ChatText.bytes(catalog)+ChatText.bytes(SemanticPrompt.SYSTEM)+(scope==null?limits.maxOutputTokens():geminiSettings.maxOutputTokens()));
        if(error!=null) { failQueued(row,error); return null; }
        if(!runs.reserve(id)) { failQueued(row,"SEMANTIC_ROUND_LIMIT"); return null; }
        store.state(row,RUNNING,null,row.tool());
        LoggerFactory.getLogger(AiTurns.class).info("Semantic turn {} AI_REQUEST_CREATED schema={} hash={} catalogBytes={} contextBytes={} videoEvidence={} conversation={}",
                id, SemanticPrompt.VERSION, SemanticPrompt.digest(catalog), ChatText.bytes(catalog), ChatText.bytes(context),
                video.map(VerifiedVideoLists.Evidence::id).orElse(null), row.conversation());
        return new Work(id,model,List.of(new AiProvider.ContextMessage("user",context)),catalog,video.map(VerifiedVideoLists.Evidence::id).orElse(null),row.provider(),scope);
    }

    AiProvider.Reply respond(Work work) throws InterruptedException {
        consents.requireValid(work.id());
        AiProvider.Reply reply;
        String actualModel=work.model();
        if(work.provider().equals("gemini")){
            var route=gemini.interpret(work.id(),work.scope(),work.context().getFirst().content(),work.catalog());
            reply=route.reply();
            // A separately configured conversation model is used only after a validated CHAT decision.
            SemanticPlans.Decision initial;
            try{initial=plans.proposal(reply.text(),registry.list());}catch(AiProvider.Failure invalid){initial=null;}
            if(initial!=null&&initial.type().equals("CHAT")&&!tasks.exists(work.id())&&!work.scope().chatModel().equals(route.model())){
                consents.requireValid(work.id());
                var conversation=gemini.converse(work.id(),work.scope(),work.context().getFirst().content());
                var checked=plans.parse(conversation.reply().text(),registry.list());
                if(!checked.type().equals("CHAT")||checked.plan()!=null)throw new AiProvider.Failure("SEMANTIC_PROPOSAL_INVALID");
                var a=reply.usage();var b=conversation.reply().usage();
                var combined=a==null||b==null?null:new AiProvider.Usage(Math.addExact(a.inputTokens(),b.inputTokens()),Math.addExact(a.outputTokens(),b.outputTokens()));
                reply=new AiProvider.Reply(conversation.reply().text(),null,combined,"stop");route=conversation;
            }
            actualModel=route.model();store.actualModel(work.id(),actualModel);
        }else reply=qwen.interpret(work.model(),work.context(),work.catalog());
        org.slf4j.LoggerFactory.getLogger(AiTurns.class).info("Semantic turn {} AI_RESPONSE_RECEIVED provider={} requestedModel={} actualModel={} finish={} usage={}",
                work.id(), work.provider(), work.model(),actualModel,reply.finishReason(), reply.usage());
        return reply;
    }

    @Transactional public void complete(Work work,AiProvider.Reply reply) {
        UUID id=work.id();
        var row=locked(id);
        if(row==null) return;
        usage.record(id,reply.usage());
        if(row.status()!=RUNNING) return;
        if(!consents.valid(id)) { markFailed(row,"CLOUD_CONSENT_REVOKED"); return; }
        SemanticPlans.Decision decision;
        try {
            if (reply.proposal()!=null) throw SemanticPlans.invalid("TRANSPORT_PROPOSAL");
            decision=plans.proposal(reply.text(),registry.list(),row.input());
            if(decision.plan()!=null&&!runs.bindGoal(id,decision.goal()))throw SemanticPlans.invalid("GOAL_SCOPE_CHANGED");
        } catch (AiProvider.Failure invalid) {
            org.slf4j.LoggerFactory.getLogger(AiTurns.class).info("Semantic turn {} validation code={} diagnostic={}",
                    id, invalid.code(), invalid.diagnostic());
            LoggerFactory.getLogger(AiTurns.class).info("Semantic turn {} redactedProposal={}",id,plans.diagnosticShape(reply.text(),registry.list()));
            markFailed(row, invalid.code(), invalid.diagnostic());
            return;
        }
        log(id,"STRUCTURED_PROPOSAL_PARSED");
        log(id,"JAVA_VALIDATION_COMPLETED");
        if(decision.plan()!=null) {
            runs.stage(id,"EXECUTING");
            // Only validated AI proposals can reach orchestration.
            for (var step : decision.plan().steps()) {
                if (!step.args().path("_recentVideo").asBoolean()) continue;
                if (work.videoEvidence() == null) {
                    store.message(id,row.conversation(),"REPLY","Chưa có danh sách video hợp lệ trong cuộc trò chuyện này. Bạn muốn tìm video nào?");
                    store.state(row,FAILED,"YOUTUBE_CONTEXT_REQUIRED",row.tool());
                    runs.stage(id,"DONE");
                    return;
                }
                ((com.fasterxml.jackson.databind.node.ObjectNode) step.args()).put("_evidenceId", work.videoEvidence().toString());
            }
            tasks.start(row,decision.plan());
            return;
        }
        if(tasks.exists(id)) {
            // Verified tool facts stay authoritative; never replace them with model-invented readings.
            tasks.finalizeReview(row);
        } else {
            if(ChatText.claimsDeviceAction(decision.message())||ChatText.promisesDeviceAction(decision.message()))
                throw new AiProvider.Failure("UNVERIFIED_ACTION_CLAIM");
            store.message(id,row.conversation(),"REPLY",decision.message());
            store.state(row,SUCCEEDED,null,null);
        }
        runs.stage(id,"DONE");
        log(id,"FINAL_RESPONSE_CREATED");
    }

    private void failQueued(ChatStore.Row row,String error) {
        store.message(row.id(),row.conversation(),"REPLY",
                ("CLOUD_TOKEN_BUDGET".equals(error)
                    ? "Ngân sách token còn lại trong ngày không đủ cho phần dự trù của lượt này (CLOUD_TOKEN_BUDGET)."
                    : "Không thể xử lý bằng AI ("+error+").") + " Chưa gửi thao tác mới đến Windows.");
        store.state(row,FAILED,error,row.tool());
        runs.stage(row.id(),"DONE");
        log(row.id(),"FINAL_RESPONSE_CREATED");
    }

    @Transactional public void fail(UUID id,String code) {
        var row=locked(id);
        if(row!=null&&(row.status()==RUNNING||row.status()==QUEUED)) {
            markFailed(row,code);
        }
    }
    private void markFailed(ChatStore.Row row, String code) {
        markFailed(row, code, null);
    }

    private void markFailed(ChatStore.Row row, String code, String diagnostic) {
        String message = "AI chưa hoàn tất yêu cầu (" + code + ").";
        if ("SEMANTIC_PROPOSAL_INVALID".equals(code)) {
            String diag = diagnostic == null ? "" : diagnostic;
            message = switch (diag) {
                case "CAPABILITY_UNSUPPORTED" -> "NEXA hiện chỉ hỗ trợ tự động chọn và mở kết quả trực tiếp trên YouTube. Với tìm kiếm Google, NEXA có thể mở trang kết quả tìm kiếm trong trình duyệt.";
                case "UNKNOWN_TOOL", "TASK_TOOL_UNAVAILABLE" -> "Kế hoạch AI đề xuất công cụ chưa được hỗ trợ trong danh mục của NEXA.";
                case "BROWSER_IDENTITY_CONFLICT", "BROWSER_NOT_PINNED", "BROWSER_FALLBACK_FORBIDDEN" -> "Kế hoạch AI đề xuất trình duyệt không khớp với trình duyệt đã chỉ định.";
                case "SEARCH_DESTINATION" -> "Đích tìm kiếm không nằm trong danh sách website được hỗ trợ.";
                case "GOAL_AMBIGUOUS" -> "Yêu cầu hiện chưa đủ rõ ràng về đích thực hiện. Bạn vui lòng nêu cụ thể hơn.";
                default -> diag.startsWith("RESULT_REFERENCE_REQUIRED@")
                        ? "AI chưa chỉ rõ video cần mở trong kết quả YouTube. Chưa gửi thao tác tới Windows (" + diag + ")."
                        : "Kế hoạch do AI đề xuất chưa hợp lệ với quy tắc kiểm tra an toàn (" + (diag.isEmpty() ? code : diag) + ").";
            };
        } else if (row.provider().equals("gemini")) {
            message = switch (code) {
                case "GEMINI_ALL_MODELS_UNAVAILABLE" -> gemini.recoveryMessage(store.geminiScope(row.id(), json));
                case "AUTHENTICATION_FAILED" -> "Google từ chối xác thực. Kiểm tra credential Gemini trên Server.";
                case "RPM_LIMIT_EXCEEDED", "TPM_LIMIT_EXCEEDED", "RATE_LIMIT_UNKNOWN" -> "Gemini đang giới hạn tốc độ tạm thời. Thử lại sau; đây chưa phải xác nhận hết quota ngày.";
                case "PROVIDER_OVERLOADED" -> "Gemini đang quá tải. Chưa có xác nhận hết quota ngày; vui lòng thử lại sau.";
                default -> message;
            };
        }
        store.message(row.id(), row.conversation(), "REPLY", message);
        store.state(row, FAILED, code, row.tool());
        runs.stage(row.id(), "DONE");
        log(row.id(), "FINAL_RESPONSE_CREATED");
    }
    @Transactional public void reconcile(UUID id) {
        var row=locked(id);
        if(row!=null&&row.status()==WAITING_TOOL&&tasks.exists(id)) tasks.reconcileCurrent(row);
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
    record Work(UUID id,String model,List<AiProvider.ContextMessage> context,String catalog,UUID videoEvidence,String provider,GeminiPreferences.Scope scope) {}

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

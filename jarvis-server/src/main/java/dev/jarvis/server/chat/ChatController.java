package dev.jarvis.server.chat;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class ChatController {
    private final ChatStore store;
    private final AiTurns turns;
    private final AiProviders providers;
    private final AiWorker worker;
    private final TaskHistory tasks;
    private final ExecutionModeRegistry executionModes;
    private final LoopCoordinator loops;

    ChatController(ChatStore store, AiTurns turns, AiProviders providers, AiWorker worker, TaskHistory tasks,
            ExecutionModeRegistry executionModes) {
        this(store, turns, providers, worker, tasks, executionModes, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    ChatController(ChatStore store, AiTurns turns, AiProviders providers, AiWorker worker, TaskHistory tasks,
            ExecutionModeRegistry executionModes, LoopCoordinator loops) {
        this.store = store;
        this.turns = turns;
        this.providers = providers;
        this.worker = worker;
        this.tasks = tasks;
        this.executionModes = executionModes;
        this.loops = loops;
    }

    @GetMapping("/ai/projection")
    org.springframework.http.ResponseEntity<CoordinatorProjection> projection(
            Authentication authentication,
            @RequestParam(required = false) UUID conversationId,
            @RequestParam(required = false) String projectionSchema) {
        UUID ownerId = owner(authentication);
        var body = loops == null
                ? CoordinatorProjection.idle(conversationId, executionModes.get(ownerId))
                : loops.projection(ownerId, conversationId);
        return org.springframework.http.ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(body.forClient(projectionSchema));
    }

    @GetMapping("/ai/tasks/{id}")
    org.springframework.http.ResponseEntity<TaskHistory.TaskView> task(Authentication authentication, @PathVariable UUID id) {
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(tasks.view(owner(authentication), id));
    }

    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    ChatStore.Conversation create(Authentication authentication, @Valid @RequestBody Create request) {
        return turns.create(owner(authentication), request.title());
    }

    @GetMapping("/conversations")
    List<ChatStore.Conversation> list(Authentication authentication) {
        return store.conversations(owner(authentication));
    }

    @GetMapping("/conversations/{id}/messages")
    List<ChatStore.Turn> messages(Authentication authentication, @PathVariable UUID id) {
        return store.turns(owner(authentication), id);
    }

    @PostMapping("/conversations/{id}/messages")
    @ResponseStatus(HttpStatus.ACCEPTED)
    ChatStore.Turn send(Authentication authentication, @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody Send request) {
        UUID ownerId = owner(authentication);
        if (request.executionMode() != null && !request.executionMode().isBlank()) {
            executionModes.set(ownerId, request.executionMode());
        }
        return turns.send(ownerId, id, key, request.content(), request.provider(), request.model(),
                request.deviceId(), request.cloudConsent());
    }

    @GetMapping("/ai/execution-mode")
    ExecutionModeView getExecutionMode(Authentication authentication) {
        return new ExecutionModeView(executionModes.get(owner(authentication)));
    }

    @PutMapping("/ai/execution-mode")
    ExecutionModeView setExecutionMode(Authentication authentication, @Valid @RequestBody ExecutionModeUpdate request) {
        return new ExecutionModeView(executionModes.set(owner(authentication), request.mode()));
    }

    @DeleteMapping("/conversations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Authentication authentication, @PathVariable UUID id) {
        turns.delete(owner(authentication), id);
    }

    @GetMapping("/ai/providers/status")
    AiProviders.Catalog providers() {
        return providers.catalog();
    }

    record Pause(@jakarta.validation.constraints.NotNull UUID deviceId) {}
    record Resume(@jakarta.validation.constraints.NotNull UUID deviceId, boolean cloudConsent) {}

    @PostMapping("/ai/turns/{id}/pause")
    CoordinatorProjection pause(Authentication authentication, @PathVariable UUID id, @Valid @RequestBody Pause request,
            @RequestParam(required = false) String projectionSchema) {
        var paused = turns.pause(owner(authentication), id, request.deviceId());
        worker.interrupt(id);
        return paused.forClient(projectionSchema);
    }

    @PostMapping("/ai/turns/{id}/resume")
    @ResponseStatus(HttpStatus.ACCEPTED)
    ChatStore.Turn resume(Authentication authentication, @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody Resume request) {
        return turns.resume(owner(authentication), id, request.deviceId(), key, request.cloudConsent());
    }

    record WindowChoice(@jakarta.validation.constraints.NotNull UUID deviceId,
                        @jakarta.validation.constraints.NotNull ExistingWindowIntent.Choice choice, boolean cloudConsent) {}

    @PostMapping("/ai/turns/{id}/window-choice")
    @ResponseStatus(HttpStatus.ACCEPTED)
    ChatStore.Turn chooseWindow(Authentication authentication, @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody WindowChoice request) {
        return turns.chooseWindow(owner(authentication), id, request.deviceId(), key, request.cloudConsent(), request.choice());
    }

    @PostMapping("/ai/turns/{id}/cancel")
    ChatStore.Turn cancel(Authentication authentication, @PathVariable UUID id) {
        var ownerId = owner(authentication);
        org.slf4j.LoggerFactory.getLogger("dev.jarvis.server.stop").info("NEXA STOP_HTTP turn={} atMs={}",id,System.currentTimeMillis());
        var cancelled = turns.cancel(ownerId, id);
        worker.interrupt(id);
        if (!id.equals(cancelled.id())) worker.interrupt(cancelled.id());
        return cancelled;
    }

    @PostMapping("/conversations/{conversation}/messages/{id}/nexa-action")
    org.springframework.http.ResponseEntity<AiTurns.UiAction> takeNexaAction(Authentication authentication,
            @PathVariable UUID conversation, @PathVariable UUID id, @RequestBody NexaAction request) {
        var action = turns.takeUiAction(owner(authentication), conversation, request.deviceId(), id, request.allow());
        return org.springframework.http.ResponseEntity.status(action == null ? 204 : 200)
                .cacheControl(org.springframework.http.CacheControl.noStore()).body(action);
    }

    record NexaAction(UUID deviceId, boolean allow) {}

    private static UUID owner(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }

    record Create(@NotBlank @Size(max = 100) String title) {
    }

    record ExecutionModeView(String mode) {}
    record ExecutionModeUpdate(@NotBlank @Size(max = 16) String mode) {}

    record Send(@NotBlank @Size(max = 1500) String content, @Size(max = 16) String provider,
                @Size(max = 64) String model, UUID deviceId,
                boolean cloudConsent, @Size(max = 16) String executionMode) {
        Send(String content, String provider, String model, UUID deviceId, boolean cloudConsent) {
            this(content, provider, model, deviceId, cloudConsent, null);
        }
    }
}

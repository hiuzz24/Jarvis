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
    private final AgentTasks tasks;

    ChatController(ChatStore store, AiTurns turns, AiProviders providers, AiWorker worker, AgentTasks tasks) {
        this.store = store;
        this.turns = turns;
        this.providers = providers;
        this.worker = worker;
        this.tasks = tasks;
    }

    @GetMapping("/ai/tasks/{id}")
    AgentTasks.TaskView task(Authentication authentication, @PathVariable UUID id) {
        return tasks.view(owner(authentication), id);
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
        return turns.send(owner(authentication), id, key, request.content(), request.provider(), request.model(),
                request.deviceId(), request.cloudConsent());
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

    @PostMapping("/ai/turns/{id}/cancel")
    ChatStore.Turn cancel(Authentication authentication, @PathVariable UUID id) {
        var cancelled = turns.cancel(owner(authentication), id);
        worker.interrupt(id);
        return cancelled;
    }

    private static UUID owner(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }

    record Create(@NotBlank @Size(max = 100) String title) {
    }

    record Send(@NotBlank @Size(max = 1500) String content, @Size(max = 8) String provider,
                @Size(max = 32) String model, UUID deviceId,
                boolean cloudConsent) {
    }
}

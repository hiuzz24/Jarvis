package dev.jarvis.server.chat;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

class OpenRouterModelRouter {
    record State(String model, String reason, Instant retryAt) {}
    record Route(AiProvider.Reply reply, String model) {}
    private final OpenRouterSettings settings;
    private final OpenRouterPreferences preferences;
    private final OpenRouterTransport transport;
    private final CloudConsents consents;
    private final Clock clock;
    private final OpenRouterQuota quota;
    private final Map<String, State> blocked = new ConcurrentHashMap<>();
    private volatile State accountBlock;
    private volatile String currentModel;
    @Autowired OpenRouterModelRouter(OpenRouterSettings settings, OpenRouterPreferences preferences, OpenRouterTransport transport, CloudConsents consents, OpenRouterQuota quota) {
        this(settings, preferences, transport, consents, quota, Clock.systemUTC());
    }
    OpenRouterModelRouter(OpenRouterSettings settings, OpenRouterPreferences preferences, OpenRouterTransport transport, CloudConsents consents, OpenRouterQuota quota, Clock clock) {
        this.settings = settings; this.preferences = preferences; this.transport = transport; this.consents = consents; this.quota = quota; this.clock = clock;
    }
    AiProvider.Status status(String id) {
        var c = preferences.get();
        String reason = !settings.configured() ? "PROVIDER_CONFIG_INVALID" : !c.enabled() || !c.dataPolicyAccepted() ? "OPENROUTER_DISABLED"
                : c.models().stream().noneMatch(m -> m.enabled() && m.id().equals(id)) ? "OPENROUTER_MODEL_DISABLED" : null;
        return new AiProvider.Status("openrouter", id, reason == null, reason);
    }
    int maxOutputTokens() { return settings.maxOutputTokens(); }
    boolean containsKey(String value) { return settings.containsKey(value); }
    String currentModel() { return currentModel; }
    List<State> states() {
        var states = new ArrayList<>(blocked.values());
        if (accountBlock != null) states.add(accountBlock);
        return states.stream().filter(s -> s.retryAt().isAfter(clock.instant())).sorted(Comparator.comparing(State::model)).toList();
    }
    Route interpret(UUID turn, OpenRouterPreferences.Scope scope, String context, String catalog) throws InterruptedException {
        if (scope == null || scope.models().isEmpty() || scope.models().size() > 8
                || scope.models().stream().anyMatch(m -> m == null || !m.enabled() || !OpenRouterPreferences.freeId(m.id()) || m.format() == null)
                || scope.models().stream().map(OpenRouterPreferences.Model::id).distinct().count() != scope.models().size())
            throw new AiProvider.Failure("CLOUD_CONSENT_REQUIRED");
        if (!settings.configured()) throw new AiProvider.Failure("PROVIDER_CONFIG_INVALID");
        State account = accountBlock;
        if (account != null && account.retryAt().isAfter(clock.instant())) throw new AiProvider.Failure(account.reason());
        long deadline = System.nanoTime() + Duration.ofSeconds(settings.timeoutSeconds()).toNanos();
        for (var model : scope.models()) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            var c = preferences.get();
            if (!c.enabled() || !c.dataPolicyAccepted()) throw new AiProvider.Failure("OPENROUTER_DISABLED");
            // Snapshot fixes the consented recipient set. Later changes may disable, never expand this turn.
            if (!c.autoFallback() && !model.id().equals(scope.models().getFirst().id())) break;
            if (c.models().stream().noneMatch(m -> m.enabled() && m.equals(model))) continue;
            blocked.keySet().removeIf(id -> c.models().stream().noneMatch(m -> m.id().equals(id)));
            State state = blocked.get(model.id());
            if (state != null && state.retryAt().isAfter(clock.instant())) continue;
            long remaining = (deadline - System.nanoTime()) / 1_000_000;
            if (remaining < 100) throw new AiProvider.Failure("PROVIDER_TIMEOUT");
            consents.requireValid(turn);
            try {
                var reply = transport.call(model, context, catalog, Duration.ofMillis(remaining));
                quota.observe(model.id(), reply.usage(), null);
                blocked.remove(model.id()); currentModel = model.id();
                return new Route(reply, model.id());
            } catch (OpenRouterTransport.Fault unavailable) {
                quota.observe(model.id(), null, unavailable.code);
                State failure = new State(model.id(), unavailable.code, unavailable.retryAt);
                if (unavailable.code.equals("OPENROUTER_ACCOUNT_QUOTA")) accountBlock = new State("account", unavailable.code, unavailable.retryAt);
                if (!unavailable.fallback) throw new AiProvider.Failure(unavailable.code);
                blocked.put(model.id(), failure);
            } catch (AiProvider.Failure invalid) {
                quota.observe(model.id(), null, invalid.code()); throw invalid;
            } catch (InterruptedException interrupted) {
                quota.observe(model.id(), null, "PROCESSING_INTERRUPTED"); throw interrupted;
            }
            // Schema, refusal, malformed output, cancellation and auth failures deliberately do not fall through.
        }
        throw new AiProvider.Failure("OPENROUTER_ALL_MODELS_UNAVAILABLE");
    }
}

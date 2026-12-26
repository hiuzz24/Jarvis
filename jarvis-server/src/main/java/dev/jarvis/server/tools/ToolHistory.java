package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class ToolHistory {

    private final ToolRequestStore store;
    private final java.util.LinkedHashMap<UUID, TemporaryResult> transientResults = new java.util.LinkedHashMap<>();

    // Accessible only via a verified call in the current run, never through detail() or history().
    private final java.util.LinkedHashMap<UUID, LocalSource> sources = new java.util.LinkedHashMap<>();
    private record LocalSource(UUID owner, UUID device, String binding, String snapshot, String hostHash,
                               String address, long created) {
        @Override public String toString() { return "[local source]"; }
    }

    synchronized void rememberSource(UUID owner, UUID device, UUID id, JsonNode data, String address) {
        expireTemporaryResults();
        if (sources.size() >= 64) sources.pollFirstEntry();
        sources.put(id, new LocalSource(owner, device, data.path("bindingId").asText(), data.path("snapshotId").asText(),
                data.path("pageHostHash").asText(), address, System.nanoTime()));
    }

    public synchronized String source(UUID owner, UUID device, UUID id, JsonNode data) {
        expireTemporaryResults();
        var s = sources.get(id);
        return s != null && s.owner().equals(owner) && s.device().equals(device)
                && s.binding().equals(data.path("bindingId").asText()) && s.snapshot().equals(data.path("snapshotId").asText())
                && s.hostHash().equals(data.path("pageHostHash").asText()) ? s.address() : null;
    }

    synchronized void rememberTemporaryResult(UUID id, JsonNode output) {
        expireTemporaryResults();
        if (transientResults.size() >= 32) transientResults.pollFirstEntry();
        transientResults.put(id, new TemporaryResult(output.deepCopy(), System.nanoTime()));
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 30_000)
    synchronized void expireTemporaryResults() {
        long now = System.nanoTime();
        sources.values().removeIf(s -> now - s.created() >= java.time.Duration.ofMinutes(10).toNanos());
        transientResults.values().removeIf(value -> now - value.created() >= java.time.Duration.ofMinutes(2).toNanos());
    }

    public View detail(UUID owner, UUID id) {
        View view = get(owner, id);
        if (!dev.jarvis.shared.protocol.ToolCatalog.temporaryResult(view.toolCode(), view.arguments())
                || view.status() != ToolState.SUCCEEDED) return view;
        return withTemporaryResult(view);
    }

    private synchronized View withTemporaryResult(View view) {
        expireTemporaryResults();
        var value = transientResults.get(view.id());
        if (value == null || view.execution() == null) return view;
        var ex = view.execution();
        return new View(view.id(), view.deviceId(), view.deviceName(), view.toolCode(), view.arguments(),
                view.riskLevel(), view.status(), view.errorCode(), view.createdAt(), view.updatedAt(), view.approval(),
                new Execution(ex.dispatchedAt(), ex.acceptedAt(), ex.finishedAt(), value.output().deepCopy()),
                view.trusted(), view.application());
    }

    private record TemporaryResult(JsonNode output, long created) {}

    ToolHistory(ToolRequestStore store) {
        this.store = store;
    }

    public View get(UUID owner, UUID id) {
        return store.view(owner, id);
    }

    /** Owner-scoped ledger correlation; request IDs are not execution IDs. */
    public java.util.Optional<UUID> executionId(UUID owner, UUID request) {
        return store.executionId(owner, request);
    }

    public List<View> list(UUID owner) {
        return store.history(owner);
    }

    public record View(UUID id, UUID deviceId, String deviceName, String toolCode, JsonNode arguments, String riskLevel,
                       ToolState status, String errorCode, OffsetDateTime createdAt, OffsetDateTime updatedAt,
                       Approval approval, Execution execution, boolean trusted,
                       dev.jarvis.shared.protocol.ApplicationProtocol.Entry application) {
    }

    public record Approval(UUID id, ApprovalDecision status, OffsetDateTime expiresAt, OffsetDateTime decidedAt) {
    }

    public record Execution(OffsetDateTime dispatchedAt, OffsetDateTime acceptedAt,
                            OffsetDateTime finishedAt, JsonNode output) {
    }
}

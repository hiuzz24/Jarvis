package dev.jarvis.server.tools;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Single-use, server-owned execution permits for Phase 11 verified Windows input actions.
 * Binds each dispatched input to (owner, device, run, call, target, UIA binding/snapshot/ref,
 * action, effectClass, loop epoch, and deadline). Revoked on cancel, failure, completion, or expiry.
 */
@Component
public final class InputPermitRegistry {
    private static final int MAX_ACTIVE_PERMITS = 64;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    public record Permit(
            String permitId,
            UUID ownerId,
            UUID deviceId,
            UUID runId,
            String callId,
            String targetRef,
            String bindingId,
            String snapshotId,
            String ref,
            String action,
            String effectClass,
            long epoch,
            Instant expiresAt) {}

    private final ConcurrentHashMap<String, com.fasterxml.jackson.databind.JsonNode> routine = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, com.fasterxml.jackson.databind.JsonNode> boundPayloads = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Object lock = new Object();
    private final ConcurrentHashMap<String, Permit> active = new ConcurrentHashMap<>();

    public InputPermitRegistry() {
        this(Clock.systemUTC());
    }

    InputPermitRegistry(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public Permit issue(
            UUID ownerId,
            UUID deviceId,
            UUID runId,
            String callId,
            String targetRef,
            String bindingId,
            String snapshotId,
            String ref,
            String action,
            String effectClass,
            long epoch,
            Instant expiresAt) {
        Objects.requireNonNull(ownerId);
        Objects.requireNonNull(deviceId);
        Objects.requireNonNull(runId);
        Objects.requireNonNull(callId);
        Objects.requireNonNull(targetRef);
        Objects.requireNonNull(expiresAt);
        synchronized (lock) {
            sweepExpired();
            if (active.size() >= MAX_ACTIVE_PERMITS) {
                throw new IllegalStateException("INPUT_PERMIT_CAPACITY_EXCEEDED");
            }
            byte[] raw = new byte[16];
            RANDOM.nextBytes(raw);
            String id = "inp_" + HEX.formatHex(raw);
            var permit = new Permit(id, ownerId, deviceId, runId, callId, targetRef,
                    bindingId, snapshotId, ref, action, effectClass, epoch, expiresAt);
            active.put(id, permit);
            return permit;
        }
    }

    public boolean isActiveFor(
            String permitId,
            UUID ownerId,
            UUID deviceId,
            UUID runId,
            String callId,
            String targetRef,
            long epoch) {
        if (permitId == null || permitId.isBlank()) return false;
        synchronized (lock) {
            sweepExpired();
            Permit p = active.get(permitId);
            if (p == null) return false;
            return p.expiresAt().isAfter(clock.instant())
                    && p.ownerId().equals(ownerId)
                    && p.deviceId().equals(deviceId)
                    && p.runId().equals(runId)
                    && p.callId().equals(callId)
                    && p.targetRef().equals(targetRef)
                    && p.epoch() == epoch;
        }
    }

    public boolean bindPayload(String permitId, com.fasterxml.jackson.databind.JsonNode arguments) {
        if (permitId == null || permitId.isBlank() || arguments == null) return false;
        synchronized (lock) {
            sweepExpired();
            if (!active.containsKey(permitId)) return false;
            return boundPayloads.putIfAbsent(permitId, arguments.deepCopy()) == null;
        }
    }

    public boolean matchesBoundPayload(String permitId, com.fasterxml.jackson.databind.JsonNode arguments) {
        if (permitId == null || permitId.isBlank() || arguments == null) return false;
        synchronized (lock) {
            sweepExpired();
            if (!active.containsKey(permitId)) return false;
            var expected = boundPayloads.get(permitId);
            return expected != null && expected.equals(arguments);
        }
    }

    public boolean authorizeRoutine(String permitId, com.fasterxml.jackson.databind.JsonNode snapshot,
            com.fasterxml.jackson.databind.JsonNode arguments) {
        if(arguments==null)return false;
        synchronized(lock) {
            sweepExpired();
            Permit p=active.get(permitId);
            if(p==null||!permitId.equals(arguments.path("permit_id").asText())||!java.util.Set.of("DRIVE","BACKGROUND").contains(arguments.path("execution_mode").asText())
                    ||!"ROUTINE".equals(arguments.path("input_policy").asText())
                    ||!p.bindingId().equals(arguments.path("binding_id").asText())
                    ||!p.snapshotId().equals(arguments.path("snapshot_id").asText())
                    ||!p.ref().equals(arguments.path("ref").asText())
                    ||!p.action().equals(arguments.path("action").asText())
                    ||!p.effectClass().equals(arguments.path("effect_class").asText())
                    ||dev.jarvis.shared.protocol.WindowInputSafety.classify(snapshot,arguments)
                        !=dev.jarvis.shared.protocol.WindowInputSafety.Tier.ROUTINE)return false;
            var existing = boundPayloads.get(permitId);
            if (existing != null && !existing.equals(arguments)) return false;
            boundPayloads.putIfAbsent(permitId, arguments.deepCopy());
            routine.put(permitId, arguments.deepCopy());
            return true;
        }
    }
    public boolean routineFor(UUID owner,UUID device,com.fasterxml.jackson.databind.JsonNode arguments) {
        if(arguments==null)return false;
        synchronized(lock) {
            sweepExpired();
            String id=arguments.path("permit_id").asText();
            Permit p=active.get(id);
            return p!=null&&p.ownerId().equals(owner)&&p.deviceId().equals(device)&&arguments.equals(routine.get(id));
        }
    }

    public boolean consume(String permitId) {
        if (permitId == null || permitId.isBlank()) return false;
        synchronized (lock) {
            routine.remove(permitId);
            boundPayloads.remove(permitId);
            return active.remove(permitId) != null;
        }
    }

    public void revokeForRun(UUID runId) {
        if (runId == null) return;
        synchronized (lock) {
            active.values().removeIf(p -> runId.equals(p.runId()));
            routine.keySet().retainAll(active.keySet());
            boundPayloads.keySet().retainAll(active.keySet());
        }
    }

    int activeCount() {
        synchronized (lock) {
            sweepExpired();
            return active.size();
        }
    }

    private void sweepExpired() {
        Instant now = clock.instant();
        active.values().removeIf(p -> !p.expiresAt().isAfter(now));
        routine.keySet().retainAll(active.keySet());
        boundPayloads.keySet().retainAll(active.keySet());
    }
}

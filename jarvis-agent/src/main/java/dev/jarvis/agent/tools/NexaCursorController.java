package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolveResult;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolveStatus;
import dev.jarvis.agent.tools.WindowsUiaInspector.ResolvedControl;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Coordinates NEXA's virtual cursor and three explicit desktop execution modes:
 * GUIDE, BACKGROUND, and DRIVE.
 *
 * Security invariants:
 * - Every action is bound to a verified live (bindingId, snapshotId, ref) and active session.
 * - Production BACKGROUND input is refused; it never silently escalates to DRIVE.
 *   Historical UIA-pattern helpers are not reachable through executeByMode.
 * - DRIVE delegates to permit-bound WindowInputController and yields on Owner input or emergency stop.
 */
final class NexaCursorController {
    private final WindowsUiaInspector uia;
    private final ScreenAnnotator annotator;
    private final WindowInputController input;

    private final java.util.Set<String> usedBackgroundPermits=java.util.concurrent.ConcurrentHashMap.newKeySet();
    NexaCursorController(WindowsUiaInspector uia, ScreenAnnotator annotator, WindowInputController input) {
        this.uia = uia;
        this.annotator = annotator;
        this.input = input;
    }

    JsonNode executeGuide(
            String bindingId, String snapshotId, String ref, String label, int durationSeconds,
            BooleanSupplier requestPermit, BooleanSupplier sessionAuthorized) throws Exception {
        WindowsTools.check(requestPermit);if(sessionAuthorized!=null)WindowsTools.check(sessionAuthorized);
        Map<String, String> args = new LinkedHashMap<>();
        args.put("action", "show");
        args.put("binding_id", bindingId == null ? "" : bindingId);
        args.put("snapshot_id", snapshotId == null ? "" : snapshotId);
        args.put("ref", ref == null ? "" : ref);
        args.put("style", "arrow");
        args.put("color", "cyan");
        args.put("label", (label == null || label.isBlank()) ? "Hướng dẫn" : label);
        args.put("step", "1");
        args.put("duration_seconds", Integer.toString(Math.max(2, Math.min(30, durationSeconds))));
        args.put("cursor_mode", ExecutionMode.GUIDE.name());
        args.put("cursor_state", "POINTING");
        JsonNode overlay = annotator.execute(args, requestPermit, null, sessionAuthorized);
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("mode", ExecutionMode.GUIDE.name());
        out.put("status", overlay.path("status").asText("OVERLAY_UNAVAILABLE"));
        out.put("cursorVisible", overlay.path("visible").asBoolean(false));
        out.put("effectOccurred", "false");
        if (overlay.hasNonNull("reason")) out.put("reason", overlay.path("reason").asText());
        return out;
    }

    JsonNode executeBackground(
            String bindingId, String snapshotId, String ref, String action, String textOrDirection,
            BooleanSupplier requestPermit, BooleanSupplier sessionAuthorized) throws Exception {
        if (!requestPermit.getAsBoolean() || (sessionAuthorized != null && !sessionAuthorized.getAsBoolean())) {
            return modeResult(ExecutionMode.BACKGROUND, "CANCELLED", false, false, "", "CANCELLED");
        }
        ResolveResult resolved = uia.resolveForInput(bindingId, snapshotId, ref);
        if (resolved == null || resolved.status() == ResolveStatus.STALE_TARGET) {
            return modeResult(ExecutionMode.BACKGROUND, "STALE_TARGET", false, false, "",
                    resolved == null ? "BINDING_EXPIRED_OR_STALE" : resolved.reason());
        }
        if (resolved.status() == ResolveStatus.UAC_SECURE_DESKTOP) {
            return modeResult(ExecutionMode.BACKGROUND, "UAC_SECURE_DESKTOP", false, false, "", resolved.reason());
        }
        ResolvedControl control = resolved.control();
        ExecutionMode.CapabilityReport cap = ExecutionMode.evaluateBackground(control.kind(), action, control.patterns());
        if (!cap.supportedInBackground()) {
            // Strict fail-closed: never silently escalate BACKGROUND to DRIVE.
            ObjectNode out = modeResult(ExecutionMode.BACKGROUND, "BACKGROUND_UNSUPPORTED", false, true, "", cap.reason());
            out.put("requiresMode", ExecutionMode.DRIVE.name());
            return out;
        }

        // Optional non-activating virtual cursor indicator showing Background execution at verified control.
        showCursorHint(bindingId, snapshotId, ref, ExecutionMode.BACKGROUND, "ACTING", "emerald", requestPermit, sessionAuthorized);
        String value = "value".equals(cap.selectedPattern()) ? textOrDirection : null;
        String direction = "scroll".equals(cap.selectedPattern())
                ? ("scroll_up".equalsIgnoreCase(action) || "up".equalsIgnoreCase(textOrDirection) ? "up" : "down")
                : null;
        JsonNode inv = uia.invokeBackground(bindingId, snapshotId, ref, cap.selectedPattern(), value, direction, requestPermit);
        String status = inv.path("status").asText("UNVERIFIED");
        boolean applied = inv.path("applied").asBoolean(false);
        ObjectNode out = modeResult(ExecutionMode.BACKGROUND, status, applied, false, cap.selectedPattern(),
                inv.hasNonNull("reason") ? inv.path("reason").asText() : null);
        out.put("effectOccurred", applied ? "true" : "false");
        return out;
    }

    JsonNode executeDrive(
            Map<String, String> inputArgs,
            BooleanSupplier requestPermit,
            BooleanSupplier sessionAuthorized) throws Exception {
        if (!requestPermit.getAsBoolean() || (sessionAuthorized != null && !sessionAuthorized.getAsBoolean())) {
            return modeResult(ExecutionMode.DRIVE, "CANCELLED", false, false, "", "CANCELLED");
        }
        JsonNode res = input.execute(inputArgs, requestPermit);
        ObjectNode out = (ObjectNode) res.deepCopy();
        out.put("mode", ExecutionMode.DRIVE.name());
        return out;
    }

    /**
     * Real runtime entry point for ToolCatalog.WINDOW_INPUT_ACTION dispatched via WindowsTools.
     * Routes strictly by server-injected trusted execution_mode (GUIDE / BACKGROUND / DRIVE)
     * and returns output strictly compliant with ToolCatalog.validWindowInputOutput.
     */
    JsonNode executeByMode(
            Map<String, String> args,
            BooleanSupplier requestPermit,
            BooleanSupplier sessionAuthorized) throws Exception {
        String rawMode = args.getOrDefault("execution_mode", ExecutionMode.BACKGROUND.name());
        ExecutionMode mode;
        try {
            mode = ExecutionMode.valueOf(rawMode.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw new ToolFailure(dev.jarvis.shared.protocol.ToolProtocol.Error.INVALID_ARGUMENTS);
        }
        String bindingId = args.getOrDefault("binding_id", "");
        String snapshotId = args.getOrDefault("snapshot_id", "");
        String ref = args.getOrDefault("ref", "");
        String action = args.getOrDefault("action", "");
        String effectClass = args.getOrDefault("effect_class", "");
        String text = args.getOrDefault("text", "");

        if (mode == ExecutionMode.DRIVE) {
            return input.execute(args, requestPermit);
        }
        if (mode == ExecutionMode.GUIDE) {
            JsonNode guided = executeGuide(bindingId, snapshotId, ref, "Hướng dẫn thao tác", 8, requestPermit, sessionAuthorized);
            String st = guided.path("status").asText("STALE_TARGET");
            String mappedStatus = "SHOWN".equals(st) ? "GUIDE_SHOWN"
                    : java.util.Set.of("PRIVATE", "UAC_SECURE_DESKTOP", "STALE_TARGET", "CANCELLED").contains(st) ? st : "STALE_TARGET";
            String reason = "GUIDE_SHOWN".equals(mappedStatus) ? null : guided.path("reason").asText("OVERLAY_UNAVAILABLE");
            ObjectNode result=wireWindowInputResult(mappedStatus,bindingId,snapshotId,ref,action,effectClass,"false","NONE",reason);
            if(guided.has("cursorSurface"))for(String field:java.util.List.of("cursorVisible","cursorState","cursorSurface"))result.set(field,guided.get(field));return result;
        }

        String permitId = args.getOrDefault("permit_id", "");
        if (!permitId.matches("inp_[0-9a-f]{32}"))
            return wireWindowInputResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "PERMIT_REQUIRED");
        if (usedBackgroundPermits.size() >= 10000 || !usedBackgroundPermits.add(permitId))
            return wireWindowInputResult("STALE_TARGET", bindingId, snapshotId, ref, action, effectClass, "false", "NONE", "PERMIT_REPLAYED");
        // Strict physical-input architecture: background remains observation/guidance only.
        // Never silently elevate the Owner's stored mode or invoke a hidden UIA mutation.
        return wireWindowInputResult("BACKGROUND_UNSUPPORTED", bindingId, snapshotId, ref,
                action, effectClass, "false", "NONE", "REQUIRES_DRIVE_MODE");
    }

    private static ObjectNode wireWindowInputResult(
            String status, String bindingId, String snapshotId, String ref,
            String action, String effectClass, String effectOccurred, String verification, String reason) {
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("status", status);
        out.put("bindingId", bindingId);
        out.put("snapshotId", snapshotId);
        out.put("ref", ref);
        out.put("action", action);
        out.put("effectClass", effectClass);
        out.put("effectOccurred", effectOccurred);
        out.put("verification", verification);
        if (reason != null) out.put("reason", reason);
        return out;
    }

    private void showCursorHint(
            String bindingId, String snapshotId, String ref, ExecutionMode mode, String state, String color,
            BooleanSupplier requestPermit, BooleanSupplier sessionAuthorized) {
        try {
            Map<String, String> args = new LinkedHashMap<>();
            args.put("action", "show");
            args.put("binding_id", bindingId);
            args.put("snapshot_id", snapshotId);
            args.put("ref", ref);
            args.put("style", "box");
            args.put("color", color);
            args.put("label", mode == ExecutionMode.BACKGROUND ? "Nền · NEXA" : "Điều khiển");
            args.put("step", "0");
            args.put("duration_seconds", "3");
            args.put("cursor_mode", mode.name());
            args.put("cursor_state", state);
            JsonNode hint=annotator.execute(args, requestPermit, null, sessionAuthorized);
            System.out.println("NEXA cursor overlay mode="+mode+" status="+hint.path("status").asText()+" visible="+hint.path("visible").asBoolean());
        } catch (Exception ignored) {
            System.out.println("NEXA cursor overlay mode="+mode+" status=UNAVAILABLE reason="+ignored.getClass().getSimpleName());
            // Cursor overlay is purely visual guidance; never blocks verified UIA execution.
        }
    }

    private static ObjectNode modeResult(
            ExecutionMode mode, String status, boolean applied, boolean requiresDrive, String pattern, String reason) {
        ObjectNode out = WindowsTools.JSON.objectNode();
        out.put("mode", mode.name());
        out.put("status", status);
        out.put("applied", applied);
        out.put("requiresDrive", requiresDrive);
        out.put("pattern", pattern == null ? "" : pattern);
        out.put("effectOccurred", applied ? "true" : "false");
        if (reason != null) out.put("reason", reason);
        return out;
    }
}

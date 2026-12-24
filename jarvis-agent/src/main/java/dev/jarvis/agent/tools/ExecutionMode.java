package dev.jarvis.agent.tools;

import java.util.Set;

/**
 * Three explicit NEXA desktop execution modes inspired by Freefall (commit 4ddb9ab5, MIT),
 * adapted to NEXA's fail-closed UIA/permit architecture:
 * - GUIDE: click-through NEXA virtual cursor + annotation pointing to verified control; no input.
 * - BACKGROUND: UIA/DOM pattern execution on authorized target without moving Owner cursor or stealing focus;
 *   never silently escalates to DRIVE.
 * - DRIVE: permit-bound Win32 system input for supported scope; stops and yields immediately on Owner input.
 */
enum ExecutionMode {
    GUIDE,
    BACKGROUND,
    DRIVE;

    record CapabilityReport(
            boolean supportedInBackground,
            String selectedPattern,
            boolean requiresDrive,
            String reason) {
        static CapabilityReport supported(String pattern) {
            return new CapabilityReport(true, pattern, false, null);
        }

        static CapabilityReport unsupported(String reason) {
            return new CapabilityReport(false, "", true, reason);
        }
    }

    /**
     * Evaluates whether (controlKind, requestedAction, availablePatterns) can execute safely in BACKGROUND
     * mode via UIA patterns (Invoke, Toggle, SelectionItem, Value, Scroll).
     * Never silently falls back to DRIVE.
     */
    static CapabilityReport evaluateBackground(String controlKind, String requestedAction, Set<String> availablePatterns) {
        String kind = controlKind == null ? "" : controlKind.strip().toLowerCase(java.util.Locale.ROOT);
        String action = requestedAction == null ? "" : requestedAction.strip().toLowerCase(java.util.Locale.ROOT);
        Set<String> pats = availablePatterns == null ? Set.of() : availablePatterns;

        return switch (action) {
            case "click", "activate" -> {
                if ("checkbox".equals(kind) && pats.contains("toggle")) yield CapabilityReport.supported("toggle");
                if (Set.of("radio", "listitem", "tab", "treeitem", "menuitem").contains(kind) && pats.contains("select")) {
                    yield CapabilityReport.supported("select");
                }
                if (pats.contains("invoke")) yield CapabilityReport.supported("invoke");
                if (pats.contains("toggle")) yield CapabilityReport.supported("toggle");
                if (pats.contains("select")) yield CapabilityReport.supported("select");
                yield CapabilityReport.unsupported("UIA_PATTERN_UNAVAILABLE_FOR_CLICK");
            }
            case "toggle" -> pats.contains("toggle")
                    ? CapabilityReport.supported("toggle")
                    : CapabilityReport.unsupported("UIA_TOGGLE_PATTERN_UNAVAILABLE");
            case "select" -> pats.contains("select")
                    ? CapabilityReport.supported("select")
                    : CapabilityReport.unsupported("UIA_SELECTION_PATTERN_UNAVAILABLE");
            case "type", "set_value" -> {
                if (!Set.of("edit", "combo", "document").contains(kind)) {
                    yield CapabilityReport.unsupported("CONTROL_NOT_EDITABLE_IN_BACKGROUND");
                }
                yield pats.contains("value")
                        ? CapabilityReport.supported("value")
                        : CapabilityReport.unsupported("UIA_VALUE_PATTERN_UNAVAILABLE");
            }
            case "scroll", "scroll_up", "scroll_down" -> pats.contains("scroll")
                    ? CapabilityReport.supported("scroll")
                    : CapabilityReport.unsupported("UIA_SCROLL_PATTERN_UNAVAILABLE");
            case "hotkey" -> CapabilityReport.unsupported("HOTKEY_REQUIRES_FOREGROUND_DRIVE");
            default -> CapabilityReport.unsupported("ACTION_REQUIRES_DRIVE_MODE");
        };
    }
}

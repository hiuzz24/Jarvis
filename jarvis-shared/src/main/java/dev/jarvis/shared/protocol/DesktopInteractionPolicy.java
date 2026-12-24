package dev.jarvis.shared.protocol;

import java.util.Set;

/** The production computer-use boundary: observations plus generic, permit-bound UI actions.
 * Historical catalog entries remain readable for audit, but are not executable capabilities.
 * This policy never grants a tool permission, a target scope or an execution-mode change.
 */
public final class DesktopInteractionPolicy {
    public static final Set<String> TOOLS = Set.of(
            "surface_snapshot", "surface_pointer", "list_open_windows", "uia_snapshot", "window_vision_read", "window_input_action", "screen_annotate");
    public static boolean allows(String code) { return code != null && TOOLS.contains(code); }
    private DesktopInteractionPolicy() {}
}

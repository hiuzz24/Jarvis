package dev.jarvis.shared.protocol;

import java.util.Set;

/** The production computer-use boundary: observations, generic permit-bound UI actions, and the direct launch of one
 * installed application or one public https address (Owner approval of 2026-12-26). Never a command, path or argument.
 * Historical catalog entries remain readable for audit, but are not executable capabilities.
 * This policy never grants a tool permission, a target scope or an execution-mode change.
 */
public final class DesktopInteractionPolicy {
    public static final Set<String> TOOLS = Set.of(
            "surface_snapshot", "surface_pointer", "list_open_windows", "uia_snapshot", "window_vision_read", "window_input_action", "screen_annotate",
            "open_application", "browser_open_in");
    /** A single-window request can only use tools whose target the Agent can bind to that window. */
    public static final Set<String> WINDOW_TOOLS = Set.of(
            "uia_snapshot", "window_vision_read", "window_input_action", "screen_annotate");

    public static boolean inWindowScope(String anchor, String code, String app) {
        if (anchor == null) return true;
        if (!WINDOW_TOOLS.contains(code)) return false;
        if (ToolProtocol.ACQUIRE_WINDOW.equals(anchor) && !"uia_snapshot".equals(code)) return false;
        if (!"uia_snapshot".equals(code) && !"window_vision_read".equals(code)) return true;
        return app != null && !app.isBlank() && !"DESKTOP_SHELL".equalsIgnoreCase(app.strip())
                && !"DESKTOP".equalsIgnoreCase(app.strip());
    }

    /** Launches change the desktop, so like input they need DRIVE. */
    public static final Set<String> LAUNCHES = Set.of("open_application", "browser_open_in");
    private static final java.util.regex.Pattern RUNS_COMMANDS = java.util.regex.Pattern.compile(
            "terminal|shell|\\bcmd\\b|command prompt|regist?ry editor|regedit|setup|install|unins|elevat"
            + "|\\bwsl|ubuntu|debian|kali|suse|fedora|linux|python|task scheduler", java.util.regex.Pattern.CASE_INSENSITIVE);
    /** Consoles, Linux shells, installers and system editors are never opened directly, by display name or identity. */
    public static boolean runsCommands(String nameOrIdentity) {
        return nameOrIdentity == null || RUNS_COMMANDS.matcher(nameOrIdentity).find();
    }
    public static boolean allows(String code) { return code != null && TOOLS.contains(code); }
    private DesktopInteractionPolicy() {}
}

package dev.jarvis.agent.tools;

/** A private benchmark profile can coexist with personal windows of the same application.
 * This local upper bound rejects any other root, even before the first UIA binding. */
record WindowBoundary(long pid, long started, long hwnd) {
    WindowBoundary {
        if (pid <= 0 || pid > Integer.MAX_VALUE || started <= 0 || hwnd <= 0)
            throw new IllegalArgumentException("Window identity required");
    }

    static WindowBoundary parse(String value) {
        if (value == null) return null;
        if (!value.matches("[1-9][0-9]{0,9}:[1-9][0-9]{0,18}:[1-9][0-9]{0,18}"))
            throw new IllegalArgumentException("Invalid window boundary");
        String[] parts = value.split(":");
        return new WindowBoundary(Long.parseLong(parts[0]), Long.parseLong(parts[1]), Long.parseLong(parts[2]));
    }

    boolean contains(WindowsUiaInspector.WindowCandidate w) {
        return w != null && w.pid() == pid && w.processStartEpochMs() == started && w.hwnd() == hwnd;
    }

    boolean permits(boolean limited, String tool) {
        // Never take the broader route if no owner-imposed window scope was recognized.
        return limited && switch (tool) {
            case "uia_snapshot", "window_input_action", "window_vision_read", "screen_annotate" -> true;
            default -> false;
        };
    }
}

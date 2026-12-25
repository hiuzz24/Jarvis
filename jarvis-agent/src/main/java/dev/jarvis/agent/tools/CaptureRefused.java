package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolProtocol.Error;

/**
 * A capture layer refused to produce pixels. Nothing was captured or uploaded. {@code reason} names the layer
 * (a {@code [A-Z0-9_]} code that fits the window_vision_read receipt) so the loop and the logs can tell
 * "the app asked not to be captured" from "we could not check" from "full-desktop scope not granted",
 * instead of one bare ACCESS_DENIED that stops the batch.
 */
final class CaptureRefused extends ToolFailure {
    /** App set WDA_MONITOR / WDA_EXCLUDEFROMCAPTURE on the window. */
    static final String CAPTURE_PROTECTED = "CAPTURE_PROTECTED";
    /** GetWindowDisplayAffinity failed, so protection could not be ruled out after a black client frame. */
    static final String DISPLAY_AFFINITY_UNKNOWN = "DISPLAY_AFFINITY_UNKNOWN";
    /** The target resolved to the desktop surface but no explicit full-desktop grant exists. */
    static final String FULL_DESKTOP_SCOPE_NOT_GRANTED = "FULL_DESKTOP_SCOPE_NOT_GRANTED";
    /** A full-desktop frame would include an elevated or private window. */
    static final String DESKTOP_CONTAINS_PRIVATE_SURFACE = "DESKTOP_CONTAINS_PRIVATE_SURFACE";

    final String reason;
    final String evidence;

    CaptureRefused(String reason, String evidence) {
        super(Error.ACCESS_DENIED, reason);
        this.reason = reason;
        this.evidence = evidence == null ? "" : evidence;
    }
}

package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;

final class DesktopControlResult {
    private DesktopControlResult() {}

    static JsonNode receipt(String action, boolean verified, String detail, Integer percent) {
        var result = WindowsTools.JSON.objectNode().put("action", action).put("verified", verified).put("detail", detail);
        if (percent == null) result.putNull("percent");
        else result.put("percent", percent);
        return result;
    }
}

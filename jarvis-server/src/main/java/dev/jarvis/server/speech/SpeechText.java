package dev.jarvis.server.speech;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Locale;
import java.util.regex.Pattern;

final class SpeechText {
    private static final Pattern PRIVATE = Pattern.compile("(?i)(sk-[a-z0-9_-]{8,}|bearer\\s+\\S+|"
            + "-----BEGIN|api.?key|password|credential|access.?token|mật khẩu|secret|"
            + "[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}|(?:\\+?84|0)[0-9 .-]{8,}|\\b[A-Z]:[\\\\/])");
    private SpeechText() {}

    static String prepare(String text, String... configuredKeys) {
        if (text == null || PRIVATE.matcher(text).find()) return null;
        for (String key : configuredKeys) if (key != null && key.length() >= 12 && text.contains(key)) return null;
        String clean = text.replaceAll("(?s)```.*?```", " ").replaceAll("`[^`]*`", " ")
                .replaceAll("(?m)^\\s*(?:at |Caused by:|Exception|Traceback).*", " ")
                .replaceAll("https?://\\S+", "trang web")
                .replaceAll("(?s)\\{.*?}", " ").replaceAll("<[^>]*>", " ")
                .replaceAll("\\[([^]\\n]+)]\\([^)]*\\)", "$1")
                .replaceAll("[\\[\\]#*_~|]", " ").replace("%", " phần trăm")
                .replaceAll("\\s+", " ").strip();
        if (clean.isBlank()) return null;
        if (clean.length() > 600) clean = clean.substring(0, 597).replaceFirst("\\s+\\S*$", "") + "…";
        return clean;
    }

    static String tool(String state, String code, JsonNode output) {
        if ("PENDING_APPROVAL".equals(state)) return "Thao tác này cần bạn xác nhận trước khi thực hiện.";
        if ("DENIED".equals(state)) return "Yêu cầu đã bị từ chối.";
        if (!"SUCCEEDED".equals(state) || output == null) return "NEXA chưa thực hiện được yêu cầu này. Hãy xem trạng thái trong Chat.";
        return switch (code) {
            case "open_application" -> "Agent xác nhận đã mở " + output.path("name").asText(output.path("appKey").asText("ứng dụng")) + " cho bạn.";
            case "set_system_volume", "get_system_volume" -> "Âm lượng Windows hiện là " + output.path("currentVolume").asInt() + " phần trăm.";
            case "get_system_metrics" -> String.format(Locale.ROOT,
                    "CPU đang dùng %.0f phần trăm. RAM đang dùng khoảng %.1f GB, tương đương %.0f phần trăm.",
                    output.path("cpuPercent").asDouble(), output.path("usedBytes").asDouble() / 1_073_741_824,
                    output.path("usedPercent").asDouble());
            case "get_disk_information" -> String.format(Locale.ROOT, "Ổ %s còn khoảng %.1f GB trống.",
                    output.path("drive").asText(), output.path("usableBytes").asDouble() / 1_073_741_824);
            case "browser_open_url", "browser_open_tab" -> "Agent xác nhận đã mở trang web bạn yêu cầu.";
            default -> "Agent xác nhận đã hoàn tất yêu cầu. Bạn có thể xem chi tiết trong Chat.";
        };
    }
}

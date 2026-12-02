package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Locale;

final class IntelligenceAnswer {
    private static final Locale VI = Locale.forLanguageTag("vi-VN");
    private IntelligenceAnswer() {}

    static String format(String code, JsonNode result) {
        return switch (code) {
            case "get_system_metrics" -> String.format(VI,
                    "Máy đang dùng %.1f GiB RAM trên tổng %.1f GiB (%.1f%%). Còn khả dụng %.1f GiB. CPU đang dùng %.1f%%.",
                    gib(result, "usedBytes"), gib(result, "totalBytes"), result.path("usedPercent").asDouble(),
                    gib(result, "availableBytes"), result.path("cpuPercent").asDouble());
            case "get_battery_information" -> battery(result);
            case "get_disk_information" -> disk(result);
            case "get_process_memory" -> processes(result);
            case "youtube_entities" -> youtube(result);
            case "list_open_windows", "focus_window", "media_control", "lock_screen", "read_text_file",
                    "write_clipboard", "close_application" -> windowTools(code, result);
            default -> null;
        };
    }

    private static String windowTools(String code, JsonNode r) {
        if (r == null || !r.isObject()) return null;
        return switch (code) {
            case "list_open_windows" -> {
                var items = new ArrayList<String>();
                for (JsonNode w : r.path("windows")) {
                    items.add(w.path("app").asText() + " (" + w.path("title").asText() + ")");
                }
                yield items.isEmpty() ? "Hiện không thấy cửa sổ ứng dụng nào đang mở."
                        : "Đang mở " + items.size() + " cửa sổ: " + String.join("; ", items) + ".";
            }
            case "focus_window" -> r.path("focused").asBoolean()
                    ? "Đã đưa cửa sổ " + r.path("app").asText() + " lên trước."
                    : "Đã gọi cửa sổ " + r.path("app").asText() + " nhưng Windows chưa cho chuyển lên trước; biểu tượng đang nhấp nháy trên thanh tác vụ.";
            case "media_control" -> switch (r.path("action").asText()) {
                case "play_pause" -> "Đã gửi lệnh phát/tạm dừng nhạc.";
                case "next" -> "Đã gửi lệnh bài tiếp theo.";
                case "previous" -> "Đã gửi lệnh bài trước.";
                default -> "Đã gửi lệnh dừng phát.";
            };
            case "lock_screen" -> "Đã khóa màn hình.";
            case "write_clipboard" -> "Đã chép " + r.path("length").asInt() + " ký tự vào clipboard.";
            case "close_application" -> r.path("waitingForUser").asBoolean()
                    ? "Đã gửi lệnh đóng, nhưng ứng dụng đang chờ bạn lưu hoặc xác nhận trước khi đóng hẳn."
                    : "Đã đóng ứng dụng.";
            default -> {
                int chunk = r.path("chunk").asInt() + 1, total = Math.max(1, r.path("totalChunks").asInt());
                String more = r.path("truncated").asBoolean() ? " Còn đoạn tiếp theo." : "";
                yield "Nội dung " + r.path("path").asText() + " (đoạn " + chunk + "/" + total + "): "
                        + r.path("text").asText().strip() + more;
            }
        };
    }

    static String browserNavigation(JsonNode receipt) {
        String browser = receipt.path("browser").asText();
        boolean submitted = receipt.has("launchPid");
        String url = receipt.path("url").asText();
        String name = switch (browser) {
            case "brave" -> "Brave";
            case "edge" -> "Edge";
            case "chrome" -> "Chrome";
            case "firefox" -> "Firefox";
            default -> browser;
        };
        if (dev.jarvis.shared.protocol.BrowserDestination.searchResults(url)) {
            var uri = java.net.URI.create(url);
            String site = uri.getHost().equals("www.youtube.com") ? "YouTube" : "Google";
            String parameter = uri.getRawQuery();
            String query = java.net.URLDecoder.decode(parameter.substring(parameter.indexOf('=') + 1),
                    java.nio.charset.StandardCharsets.UTF_8);
            if (submitted) return "Đã gửi trang tìm kiếm " + site + " với từ khóa ‘" + query + "’ tới " + name + ".";
            return "Đã xác minh trang tìm kiếm " + site + " với từ khóa ‘" + query + "’"
                    + (name.isEmpty() ? "" : " trên " + name) + ".";
        }
        String selectedTitle = receipt.path("_selectedTitle").asText("");
        if (!selectedTitle.isBlank()) {
            if (submitted) return "Đã gửi video “" + selectedTitle + "” tới " + name + ".";
            return "Đã mở video “" + selectedTitle + "”" + (name.isEmpty() ? "" : " trên " + name) + ".";
        }
        if (submitted) return "Đã gửi địa chỉ trang tới " + browser + ".";
        return "Đã xác minh điều hướng trang web" + (browser.isEmpty() ? "" : " bằng " + browser) + ".";
    }

    private static double gib(JsonNode node, String key) { return gib(node.path(key).asLong()); }
    private static double gib(long bytes) { return bytes / 1073741824.0; }

    private static String disk(JsonNode result) {
        if (result == null || !result.isObject()) return null;
        Long used = nonNegativeBytes(result, "usedBytes");
        Long usable = nonNegativeBytes(result, "usableBytes");
        if (used == null || usable == null) return null;

        boolean approximateTotal = !result.hasNonNull("totalBytes");
        long total;
        if (approximateTotal) {
            if (used > Long.MAX_VALUE - usable) return null;
            total = used + usable;
        } else {
            Long parsedTotal = nonNegativeBytes(result, "totalBytes");
            if (parsedTotal == null) return null;
            total = parsedTotal;
        }
        if (total <= 0) return null;

        double usedPercent;
        if (result.hasNonNull("usedPercent")) {
            Double parsedPercent = validPercent(result, "usedPercent");
            if (parsedPercent == null) return null;
            usedPercent = parsedPercent;
        } else {
            usedPercent = used * 100.0 / total;
            if (!Double.isFinite(usedPercent) || usedPercent < 0.0 || usedPercent > 100.0) return null;
        }

        String drive = sanitizeDrive(result.get("drive"));
        return String.format(VI,
                approximateTotal
                        ? "%s đã dùng %.1f GiB trên tổng khoảng %.1f GiB (%.1f%%). Còn trống %.1f GiB."
                        : "%s đã dùng %.1f GiB trên tổng %.1f GiB (%.1f%%). Còn trống %.1f GiB.",
                drive, gib(used), gib(total), usedPercent, gib(usable));
    }

    private static String sanitizeDrive(JsonNode driveNode) {
        if (driveNode != null && driveNode.isTextual()) {
            String raw = driveNode.textValue();
            if (raw.matches("[A-Z]:?")) return "Ổ " + raw.charAt(0) + ":";
        }
        return "Ổ đĩa";
    }

    private static Long nonNegativeBytes(JsonNode node, String key) {
        JsonNode value = node.get(key);
        if (value == null || !value.isNumber()) return null;
        if (value.isFloatingPointNumber()) {
            double d = value.doubleValue();
            if (!Double.isFinite(d) || d < 0.0 || d > Long.MAX_VALUE) return null;
            return Math.round(d);
        }
        if (!value.canConvertToLong()) return null;
        long bytes = value.longValue();
        return bytes < 0 ? null : bytes;
    }

    private static Double validPercent(JsonNode node, String key) {
        JsonNode value = node.get(key);
        if (value == null || !value.isNumber()) return null;
        double pct = value.doubleValue();
        return Double.isFinite(pct) && pct >= 0.0 && pct <= 100.0 ? pct : null;
    }

    private static String battery(JsonNode result) {
        if ("NO_BATTERY".equals(result.path("reason").asText())) return "Windows không phát hiện pin hệ thống.";
        var summary = new ArrayList<String>();
        var percent = result.path("percent");
        summary.add(percent.isIntegralNumber() ? "Pin hiện còn " + percent.asInt() + "%." : "Windows chưa đọc được phần trăm pin.");
        if (result.path("charging").isBoolean()) {
            summary.add(result.path("charging").asBoolean() ? "Pin đang sạc." : "Pin hiện không sạc.");
        }
        if (result.path("acConnected").isBoolean()) {
            summary.add(result.path("acConnected").asBoolean() ? "Máy đang cắm nguồn." : "Máy đang không cắm nguồn.");
        }
        return String.join(" ", summary);
    }

    private static String processes(JsonNode result) {
        var rows = new ArrayList<String>();
        for (var process : result.path("processes")) {
            rows.add(String.format(VI, "%s (PID %d) dùng %.1f MiB", process.path("name").asText(),
                    process.path("pid").asLong(), process.path("bytes").asLong() / 1048576.0));
        }
        if (rows.isEmpty()) return "Windows không trả về số liệu cho tiến trình phù hợp.";
        return "RAM theo working set từng tiến trình, có thể gồm bộ nhớ dùng chung. " + String.join("; ", rows) + "."
                + (result.path("unreadableCount").asInt() > 0
                    ? " Một số tiến trình đã thoát hoặc Windows không cho đọc." : "");
    }

    private static String youtube(JsonNode result) {
        var state = result.path("status").asText();
        if (state.equals("UNSUPPORTED_ORDER")) return "Nguồn tìm YouTube chưa xác minh được thứ tự theo ngày.";
        if (state.equals("AMBIGUOUS_CHANNEL")) {
            var names = new ArrayList<String>();
            for (var channel : result.path("channels")) {
                names.add(channel.path("title").asText() + " (" + channel.path("url").asText() + ")");
            }
            return "Có nhiều kênh trùng tên. Hãy chọn đúng kênh bằng handle hoặc URL. " + String.join("; ", names) + ".";
        }
        var channel = result.path("channel");
        String prefix = channel.isEmpty() ? "" : "Đã xác minh kênh " + channel.path("title").asText()
                + " (" + channel.path("url").asText() + "). ";
        if (state.equals("NOT_FOUND")) return prefix + "Chưa tìm thấy kết quả phù hợp trong dữ liệu YouTube đọc được.";
        var videos = new ArrayList<String>();
        for (var video : result.path("videos")) {
            videos.add((videos.size() + 1) + ". " + video.path("title").asText()
                    + " (" + video.path("url").asText() + ")");
        }
        return videos.isEmpty() ? prefix.strip() : prefix + String.join("\n", videos);
    }
}

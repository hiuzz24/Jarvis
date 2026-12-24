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
            case "file_preview" -> "Đã tạo bản xem trước cho " + result.path("entries").size() + " tệp. Chưa đổi tên hoặc xóa tệp; chức năng này chỉ xem trước.";
            case "get_battery_information" -> battery(result);
            case "get_disk_information" -> disk(result);
            case "get_process_memory" -> processes(result);
            case "youtube_entities" -> youtube(result);
            case "system_info" -> machine(result);
            case "network_info" -> result.path("online").asBoolean()
                    ? "Windows báo máy có kết nối Internet." : "Windows chưa xác nhận kết nối Internet.";
            case "file_control" -> switch (result.path("action").asText()) {
                case "open_folder" -> "Đã gửi yêu cầu mở thư mục tới Explorer.";
                case "open_document" -> "Đã gửi yêu cầu mở tài liệu tới ứng dụng mặc định.";
                case "folder_size" -> String.format(VI, "Tệp đủ điều kiện trong thư mục có tổng dung lượng %,d byte.",
                        result.path("sizeBytes").asLong());
                default -> null;
            };
            case "site_search" -> "Đã gửi trang " + siteName(result.path("site").asText())
                    + " tới " + result.path("browser").asText() + ".";
            case "video_control" -> "Đã gửi lệnh tới tab YouTube của NEXA. Chưa xác minh trạng thái phát.";
            case "personal_tab" -> switch (result.path("state").asText()) {
                case "local" -> "Kết quả chỉ hiển thị trong tiện ích NEXA trên trình duyệt.";
                case "verified" -> switch (result.path("action").asText()) {
                    case "focus_playing" -> "Đã chuyển đến tab đang phát âm thanh.";
                    case "focus_playing_youtube" -> "Đã chuyển đến tab YouTube đang phát âm thanh.";
                    case "pause" -> "Đã xác minh video đang tạm dừng.";
                    case "resume" -> "Đã xác minh video đang phát.";
                    case "seek_forward","seek_forward_30" -> "Đã xác minh video đã tua tới.";
                    case "result_index","result_random","result_title","result_channel" -> "Đã xác minh video được chọn đang phát trên YouTube.";
                    case "seek_back","seek_back_30" -> "Đã xác minh video đã tua lùi.";
                    case "speed_up" -> "Đã xác minh tốc độ phát tăng.";
                    case "speed_down" -> "Đã xác minh tốc độ phát giảm.";
                    case "louder" -> "Đã xác minh mức âm lượng của video tăng.";
                    case "quieter" -> "Đã xác minh mức âm lượng của video giảm.";
                    case "fullscreen" -> "Đã xác minh thay đổi chế độ toàn màn hình.";
                    case "pip" -> "Đã xác minh thay đổi chế độ hình trong hình.";
                    default -> "Tiện ích NEXA đã xác minh thao tác trên tab.";
                };
                default -> "Đã gửi lệnh đến trình duyệt. Chưa xác minh được kết quả.";
            };
            case "browser_snapshot" -> {
                String status = result.path("status").asText();
                if ("PRIVATE".equals(status) || "WAITING_USER".equals(status)) {
                    yield "Trang hiện tại chứa nội dung nhạy cảm (mật khẩu, OTP hoặc thanh toán). NEXA đã dừng lại để bạn tự thao tác.";
                }
                int count = result.path("refs").size();
                String host = result.path("urlHost").asText("");
                yield "Đã chụp danh sách " + count + " thành phần tương tác" + (host.isEmpty() ? "." : " trên " + host + ".");
            }
            case "browser_click" -> {
                String status = result.path("status").asText();
                if ("PRIVATE".equals(status) || "WAITING_USER".equals(status)) {
                    yield "Mục cần bấm thuộc vùng nhạy cảm (mật khẩu, OTP hoặc thanh toán). NEXA đã dừng lại để bạn tự thao tác.";
                }
                yield result.path("navigated").asBoolean()
                        ? "Đã xác minh bấm thành phần và trang đã chuyển hướng."
                        : "Đã xác minh bấm thành phần trên trang.";
            }
            case "browser_type" -> {
                String status = result.path("status").asText();
                if ("PRIVATE".equals(status) || "WAITING_USER".equals(status)) {
                    yield "Ô nhập thuộc vùng nhạy cảm (mật khẩu, OTP hoặc thanh toán). NEXA đã không nhập liệu để bạn tự thao tác.";
                }
                yield "Đã xác minh nhập " + result.path("length").asInt() + " ký tự vào ô đích.";
            }
            case "browser_scroll" -> {
                String status = result.path("status").asText();
                if ("PRIVATE".equals(status) || "WAITING_USER".equals(status)) {
                    yield "Trang hiện tại là vùng nhạy cảm. NEXA đã dừng lại để bạn tự thao tác.";
                }
                yield result.path("scrolled").asBoolean()
                        ? "Đã xác minh cuộn trang trên trình duyệt."
                        : "Trang đã ở biên cuộn, vị trí không thay đổi.";
            }
            case "tab_titles" -> "Xem danh sách tên tab tạm thời trong chi tiết công cụ.";
            case "media_now_playing" -> result.path("title").asText().isBlank()
                    ? "Windows chưa báo tên nội dung đang phát."
                    : "Windows báo đang phát “" + result.path("title").asText() + "”"
                        + (result.path("artist").asText().isBlank() ? "." : " · " + result.path("artist").asText() + ".");
            case "window_control", "audio_control", "display_control" -> desktopControl(code, result);
            case "list_open_windows", "focus_window", "media_control", "lock_screen", "read_text_file",
                    "write_clipboard", "close_application" -> windowTools(code, result);
            default -> null;
        };
    }

    private static String machine(JsonNode result) {
        String action = result.path("action").asText();
        if ("uptime".equals(action)) {
            long seconds = result.path("uptimeSeconds").asLong();
            return String.format(VI, "Windows đã chạy %d ngày, %d giờ, %d phút.", seconds / 86400,
                    seconds / 3600 % 24, seconds / 60 % 60);
        }
        String summary = String.format(VI, "%s · %s (%d luồng) · %.1f GiB RAM. CPU %.1f%%, RAM %.1f%%, ổ hệ điều hành %.1f%% đã dùng.",
                result.path("os").asText(), result.path("cpuModel").asText(), result.path("logicalProcessors").asInt(),
                gib(result,"totalBytes"), result.path("cpuPercent").asDouble(), result.path("usedPercent").asDouble(),
                result.path("diskUsedPercent").asDouble());
        if (!"slow_check".equals(action)) return summary;
        if (result.path("diskUsedPercent").asDouble() >= 90) return summary + " Hãy kiểm tra dung lượng ổ hệ điều hành.";
        if (result.path("usedPercent").asDouble() >= 85) return summary + " Hãy xem ứng dụng đang dùng nhiều RAM.";
        if (result.path("cpuPercent").asDouble() >= 80) return summary + " Hãy xem tiến trình đang dùng nhiều CPU.";
        return summary + " Hãy đo lại lúc máy đang chậm để xác định nguyên nhân.";
    }

    private static String siteName(String site) {
        return switch (site) {
            case "youtube" -> "tìm kiếm YouTube";
            case "github" -> "tìm kiếm GitHub";
            case "facebook" -> "tìm kiếm Facebook";
            case "shopee" -> "tìm kiếm Shopee";
            case "wikipedia" -> "tìm kiếm Wikipedia";
            case "maps" -> "chỉ đường Google Maps";
            case "translate" -> "Google Dịch";
            case "spotify" -> "tìm kiếm playlist Spotify";
            case "youtube_music" -> "tìm kiếm playlist YouTube Music";
            default -> "kết quả";
        };
    }

    private static String desktopControl(String tool, JsonNode result) {
        if (result == null || !result.isObject()) return null;
        String action = result.path("action").asText();
        if (java.util.Set.of("wifi_settings", "bluetooth_settings", "printer_settings", "energy_settings").contains(action))
            return "Đã gửi yêu cầu mở trang Cài đặt Windows.";
        boolean verified = result.path("verified").asBoolean();
        String detail = result.path("detail").asText();
        int percent = result.path("percent").asInt();
        return switch (result.path("action").asText()) {
            case "list_devices" -> detail.isBlank() ? "Không thấy thiết bị âm thanh đang hoạt động."
                    : "Thiết bị âm thanh đang hoạt động: " + detail + ".";
            case "set_output" -> verified ? "Đầu ra âm thanh đa phương tiện hiện là " + detail + "."
                    : "Đã gửi lệnh đổi đầu ra nhưng chưa xác minh được thiết bị mặc định.";
            case "app_volume" -> verified ? "Âm lượng của " + detail + " hiện ở " + percent + "%."
                    : "Chưa xác minh được mức âm lượng mới của ứng dụng.";
            case "mute_mic" -> verified ? "Đã tắt tiếng micro mặc định." : "Chưa xác minh được micro đã tắt tiếng.";
            case "unmute_mic" -> verified ? "Đã bật tiếng micro mặc định." : "Chưa xác minh được micro đã bật tiếng.";
            case "brightness" -> verified ? "Độ sáng màn hình hiện ở " + percent + "%."
                    : "Chưa xác minh được độ sáng mới.";
            case "dark" -> verified ? "Đã lưu tùy chọn chế độ tối của Windows." : "Chưa xác minh được tùy chọn chế độ tối.";
            case "light" -> verified ? "Đã lưu tùy chọn chế độ sáng của Windows." : "Chưa xác minh được tùy chọn chế độ sáng.";
            case "display_off" -> "Đã gửi lệnh tắt màn hình.";
            case "open_settings" -> "Đã gửi lệnh mở cài đặt hiển thị.";
            case "night_light_settings" -> "Đã gửi lệnh mở cài đặt Night light.";
            case "scroll_up", "scroll_down" -> result.path("changed").asBoolean()
                    ? "Đã xác minh vị trí cuộn thay đổi." : "Chưa xác minh được cửa sổ đã cuộn.";
            case "tab_previous", "tab_next" -> result.path("changed").asBoolean()
                    ? "Đã xác minh thẻ mới được chọn." : "Chưa xác minh được thẻ đã đổi.";
            case "minimize_all" -> "Đã xác minh " + result.path("count").asInt() + " cửa sổ ở trạng thái thu nhỏ."
                    + (result.path("changed").asBoolean() ? "" : " Một số cửa sổ chưa được xác minh.");
            default -> !"window_control".equals(tool) ? null
                    : result.path("changed").asBoolean() ? "Đã xác minh thao tác trên cửa sổ."
                    : "Chưa xác minh được thao tác trên cửa sổ.";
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
            case "media_control" -> !r.path("sent").asBoolean() ? "Windows chưa nhận lệnh điều khiển video hoặc nhạc." : switch (r.path("action").asText()) {
                case "pause" -> "Windows đã xác nhận tạm dừng.";
                case "resume" -> "Windows đã xác nhận phát tiếp.";
                case "play_pause" -> "Đã gửi lệnh phát/tạm dừng video hoặc nhạc.";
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
        boolean submitted = receipt.has("launchPid") || "extension".equals(receipt.path("navigationReceipt").asText());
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

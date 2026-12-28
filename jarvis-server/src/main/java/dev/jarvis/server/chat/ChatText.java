package dev.jarvis.server.chat;

import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.server.tools.ToolState;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.text.Normalizer;
import java.util.regex.Pattern;

final class ChatText {
    private static final Pattern VIETNAMESE = Pattern.compile("[ăâđêôơưĂÂĐÊÔƠƯ\\u1ea0-\\u1ef9áàảãạéèẻẽẹíìỉĩịóòỏõọúùủũụýỳỷỹỵ]");
    private static final Pattern SECRET = Pattern.compile(
            "(?i)(?:\\b(?:sk-[a-z0-9_-]{8,}|gsk_[a-z0-9_-]{16,}|bearer\\s+[a-z0-9._~-]{8,})|"
                    + "-----BEGIN [A-Z ]*PRIVATE KEY-----|"
                    + "\\b(?:api[_ -]?key|password|credential|pairing[_ -]?code)\\s*[:=]\\s*\\S+)");
    private static final Pattern ACTION_CLAIM = Pattern.compile(
            "\\b(?:da (?:thuc hien|hoan tat|xu ly)|done|successfully (?:opened|set|adjusted|changed|ran)|"
                    + "(?:i|we|jarvis|nexa) (?:have |ve )?(?:opened|set|adjusted|changed|launched|ran|executed)|"
                    + "(?:has|have) been (?:opened|set|adjusted|changed|launched|executed)|"
                    + "da (?:duoc )?(?:mo|dat|chinh|dieu chinh|thay doi|khoi chay|chay))\\b");
    private static final Pattern DEVICE_TARGET = Pattern.compile(
            "\\b(?:am luong|volume|windows|youtube|trinh duyet|browser|website|tab|trang web|"
                    + "ung dung|app|application|notepad|intellij|file|folder|tep|thu muc|lenh|command|task manager|ram|pin|cpu|tien trinh)\\b");
    private static final Pattern ACTION_PROMISE = Pattern.compile(
            "\\b(?:(?:toi|minh|nexa|jarvis) (?:se|dang) (?:yeu cau|gui|mo|chinh|dieu chinh|thuc hien|kiem tra)|"
            + "(?:i will|i'll) (?:ask|send|open|set|adjust|run))\\b");
    private static final Pattern ANNOUNCEMENT = Pattern.compile(
            "^(?:(?:vang|duoc|da|ok|sure|okay)[,.! ]+)*(?:(?:toi|minh|em|nexa|jarvis) (?:se|dang) "
                    + "(?!can\\b|khong\\b|giai thich|huong dan|tra loi|tom tat|trinh bay|goi y)"
                    + "|(?:i will|i'll|i am going to|i'm going to|let me) (?!need\\b|not\\b|explain|answer|summari|know\\b))");
    private static final Pattern VOLUME_STATE_CLAIM = Pattern.compile(
            "\\b(?:am luong (?:cua ban )?(?:hien|bay gio)|(?:your |system )?volume (?:is now|is set|was set))\\b");
    private static final Pattern DIRECT_COMPLETION = Pattern.compile(
            "^(?:(?:toi |minh |jarvis |nexa )?da (?:thuc hien|hoan tat|mo|dat|chinh|dieu chinh|thay doi|chay)"
                    + "|(?:i |we |jarvis |nexa )(?:have |ve )?(?:opened|set|adjusted|launched|executed)|done)\\b");

    private ChatText() {
    }

    static boolean vietnamese(String text) {
        return VIETNAMESE.matcher(text).find();
    }

    static boolean containsCredential(String text) {
        return SECRET.matcher(text).find();
    }

    /** A short reply that only says what will be done next, whatever it names (1135 Edge run ab830f42). */
    static boolean announcesOnly(String text) {
        String plain = Normalizer.normalize(text.strip().toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replace('’', '\'');
        return text.codePointCount(0, text.length()) <= 300 && ANNOUNCEMENT.matcher(plain).find();
    }

    static boolean promisesDeviceAction(String text) {
        String plain = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD).replaceAll("\\p{M}+", "").replace('đ', 'd');
        return DEVICE_TARGET.matcher(plain).find() && ACTION_PROMISE.matcher(plain).find();
    }

    static boolean claimsDeviceAction(String text) {
        String plain = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd')
                .replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
        return VOLUME_STATE_CLAIM.matcher(plain).find()
                || DIRECT_COMPLETION.matcher(plain).find()
                || plain.matches("(?:da thuc hien|da hoan tat|thanh cong|done|completed|success)")
                || DEVICE_TARGET.matcher(plain).find() && ACTION_CLAIM.matcher(plain).find();
    }

    // An incomplete run can include useful facts, never an assertion that
    // an unconfirmed input succeeded. Keep this check local to partial replies.
    private static final Pattern INPUT_CLAIM = Pattern.compile(
            "\\b(?:da (?:duoc )?(?:bam|nhan|nhap|go|click|keo|tha|cuon|tua|tam dung|phat|hoan tat|xong)"
                    + "|(?:i|we|nexa) (?:have )?(?:clicked|typed|pressed|dragged|scrolled|paused|played|seeked)"
                    + "|(?:has been |was )(?:clicked|typed|pressed|paused|played))\\b");

    static boolean unverifiedPartialAction(String text) {
        String plain=Normalizer.normalize(text.toLowerCase(Locale.ROOT),Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+","").replace('đ','d').replaceAll("[^\\p{L}\\p{N}]+"," ").strip();
        return claimsDeviceAction(text) || promisesDeviceAction(text) || INPUT_CLAIM.matcher(plain).find();
    }

    static boolean verified(ToolHistory.View tool) {
        var execution = tool.execution();
        return tool.status() == ToolState.SUCCEEDED && execution != null
                && execution.acceptedAt() != null && execution.finishedAt() != null && execution.output() != null;
    }

    static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    static List<AiProvider.ContextMessage> context(List<AiProvider.ContextMessage> newestFirst, String input,
            AiSettings.Limits limits) {
        var selected = new ArrayList<AiProvider.ContextMessage>();
        selected.add(new AiProvider.ContextMessage("user", input));
        int remaining = limits.maxContextBytes() - bytes(input);
        // History is supplied as complete user/reply pairs, newest pair first.
        for (int index = 0; index + 1 < newestFirst.size() && selected.size() + 2 <= limits.maxContextMessages();
                index += 2) {
            var reply = newestFirst.get(index);
            var user = newestFirst.get(index + 1);
            int cost = bytes(reply.content()) + bytes(user.content());
            if (cost > remaining) {
                break;
            }
            selected.add(reply);
            selected.add(user);
            remaining -= cost;
        }
        return List.copyOf(selected.reversed());
    }

    static String proposal(String input) {
        return vietnamese(input) ? "Đề xuất mở Notepad. Hãy xác nhận trước khi NEXA thực thi."
                : "Open Notepad is proposed. Approve the request to continue.";
    }

    static String outcome(String input, ToolHistory.View tool) {
        boolean vi = vietnamese(input);
        if (tool.status() == ToolState.SUCCEEDED && !verified(tool)) {
            return vi ? "NEXA chưa nhận được kết quả xác nhận từ Agent."
                    : "NEXA has no verified result from the Agent.";
        }
        if (verified(tool)) {
            var output = tool.execution().output();
            if ("open_application".equals(tool.toolCode()) && tool.arguments().has("applicationId")) {
                return "Agent xác nhận đã khởi chạy " + output.path("name").asText() + " (PID "
                        + output.path("processId").asLong() + ").";
            }
            String intelligence = IntelligenceAnswer.format(tool.toolCode(), output);
            if (intelligence != null) return intelligence;
            if ("set_system_volume".equals(tool.toolCode())) {
                int percent = output.path("currentVolume").asInt();
                return vi ? "Windows xác nhận âm lượng " + percent + "%."
                        : "Windows confirms volume is " + percent + "%.";
            }
            if ("browser_open_url".equals(tool.toolCode()) || "browser_open_tab".equals(tool.toolCode())) {
                String detail = output.path("url").asText() + " (HTTP " + output.path("status").asInt() + ").";
                return (vi ? "Agent đã mở " : "The Agent opened ") + detail;
            }
        }
        if ("VOLUME_NOT_CONFIRMED".equals(tool.errorCode())) {
            int actual = tool.execution().output().path("currentVolume").asInt();
            return vi ? "Windows báo âm lượng " + actual + "%. Yêu cầu chưa đạt mức đã chọn."
                    : "Windows reports " + actual + "% volume. The requested level was not reached.";
        }
        if ("NAVIGATION_HTTP_ERROR".equals(tool.errorCode())) {
            int status = tool.execution().output().path("status").asInt();
            return vi ? "Trang web trả HTTP " + status + ". Agent chưa xác nhận mở trang thành công."
                    : "The site returned HTTP " + status + ". The Agent did not confirm successful navigation.";
        }
        if (!"notepad".equals(tool.arguments().path("appKey").asText())) {
            return switch (tool.status().name()) {
                case "SUCCEEDED" -> vi ? "Agent đã hoàn tất. Xem dữ liệu trả về bên dưới." : "Agent completed the tool. See its result below.";
                case "DENIED" -> vi ? "Bạn đã từ chối. NEXA chưa gửi yêu cầu đến Agent." : "You denied the request. It was not dispatched.";
                case "EXPIRED" -> vi ? "Yêu cầu đã hết hạn." : "The request expired.";
                case "UNCERTAIN" -> vi ? "Agent chưa xác nhận kết quả. Hãy kiểm tra thiết bị."
                        : "The Agent did not confirm the result. Check the device.";
                default -> (vi ? "Trạng thái công cụ: " : "Tool status: ") + tool.status() + " (" + tool.errorCode() + ")";
            };
        }
        return switch (tool.status().name()) {
            case "SUCCEEDED" -> {
                var output = tool.execution().output();
                long pid = output.path("processId").asLong();
                yield vi ? "Agent báo đã khởi tạo tiến trình Notepad (PID " + pid + ")."
                        : "The Agent reported that the Notepad process started (PID " + pid + ").";
            }
            case "DENIED" -> vi ? "Bạn đã từ chối. NEXA không gửi lệnh mở Notepad."
                    : "You denied the request. NEXA did not dispatch Notepad.";
            case "EXPIRED" -> vi ? "Yêu cầu hết hạn trước khi được gửi tới Agent."
                    : "The request expired before it reached the Agent.";
            case "CANCELLED" -> vi ? "NEXA đã hủy yêu cầu trước khi thực thi. Mã: " + tool.errorCode()
                    : "NEXA cancelled the request before execution. Code: " + tool.errorCode();
            case "FAILED" -> vi ? "Agent báo không thực thi được yêu cầu. Mã: " + tool.errorCode()
                    : "The Agent reported a failure. Code: " + tool.errorCode();
            case "UNCERTAIN" -> vi ? "Chưa xác định được kết quả. Hãy kiểm tra Notepad trước khi gửi yêu cầu mới."
                    : "The outcome is uncertain. Check Notepad before creating a new request.";
            default -> throw new IllegalArgumentException("Tool request is not terminal");
        };
    }
}

package dev.jarvis.server.chat;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure structural policy for Phase 5 Guided Help, clarification caps, and PRIVATE/UAC handoff.
 * Never reads the user's natural-language input to infer or route intent.
 */
final class NativeGuidancePolicy {
    static final int MAX_CLARIFICATIONS = 2;
    static final Set<String> HANDOFF_REASONS = Set.of("PRIVATE", "WAITING_USER", "UAC_SECURE_DESKTOP", "OWNER_PAUSED", ExistingWindowIntent.QUESTION);

    private static final Pattern STEP_ONE = Pattern.compile("(?m)^\\s*1[.)]\\s+\\S");
    private static final Pattern STEP_TWO = Pattern.compile("(?m)^\\s*2[.)]\\s+\\S");
    private static final Pattern BULLET_LINE = Pattern.compile("(?m)^\\s*[-*•]\\s+\\S");
    private static final Pattern GUIDANCE_MARKER = Pattern.compile(
            "(?iu)(?:^|\\n)\\s*(?:hướng dẫn tổng quát|hướng dẫn|cách thực hiện|general guidance)\\s*:");

    enum ReplyOutcome {
        COMPLETED_ACTION,
        COMPLETED_CHAT,
        GUIDED_HELP,
        CLARIFICATION,
        CLARIFICATION_LIMIT
    }

    private NativeGuidancePolicy() {}

    static boolean isHandoffCode(String code) {
        return code != null && HANDOFF_REASONS.contains(code);
    }

    static boolean looksLikeClarification(String reply) {
        if (reply == null) return false;
        String trimmed = reply.strip();
        if (trimmed.isEmpty() || trimmed.length() > 400) return false;
        if (STEP_ONE.matcher(trimmed).find() && STEP_TWO.matcher(trimmed).find()) return false;
        int end = trimmed.length() - 1;
        while (end >= 0 && "\"')]}»”’".indexOf(trimmed.charAt(end)) >= 0) {
            end--;
        }
        return end >= 0 && trimmed.charAt(end) == '?';
    }

    static boolean looksLikeGuidedHelp(String reply) {
        if (reply == null) return false;
        String trimmed = reply.strip();
        if (trimmed.isEmpty()) return false;
        if (GUIDANCE_MARKER.matcher(trimmed).find()) return true;
        if (STEP_ONE.matcher(trimmed).find() && STEP_TWO.matcher(trimmed).find()) return true;
        var m = BULLET_LINE.matcher(trimmed);
        int bullets = 0;
        while (m.find()) {
            bullets++;
            if (bullets >= 2 && trimmed.contains(":")) return true;
        }
        return false;
    }

    static ReplyOutcome classifyContentReply(String reply, List<LoopStore.Call> calls, int priorClarifications) {
        boolean hasVerifiedDeviceCall = false;
        boolean hasVerifiedMutation = false;
        boolean hasVerifiedWebSearch = false;
        if (calls != null) {
            for (var c : calls) {
                if (c.result() != null && "verified".equals(c.result().path("status").asText())) {
                    hasVerifiedMutation |= c.result().path("effectOccurred").asBoolean(false);
                    if ("web_search".equals(c.code())) hasVerifiedWebSearch = true;
                    else hasVerifiedDeviceCall = true;
                }
            }
        }
        if (hasVerifiedDeviceCall) {
            // Reading a window to explain it is guidance, not a completed action.
            if (!hasVerifiedMutation && looksLikeGuidedHelp(reply)) return ReplyOutcome.GUIDED_HELP;
            return ReplyOutcome.COMPLETED_ACTION;
        }
        if (hasVerifiedWebSearch) {
            return looksLikeGuidedHelp(reply) ? ReplyOutcome.GUIDED_HELP : ReplyOutcome.COMPLETED_CHAT;
        }
        if (looksLikeClarification(reply)) {
            return priorClarifications >= MAX_CLARIFICATIONS
                    ? ReplyOutcome.CLARIFICATION_LIMIT
                    : ReplyOutcome.CLARIFICATION;
        }
        if (looksLikeGuidedHelp(reply)) {
            return ReplyOutcome.GUIDED_HELP;
        }
        return ReplyOutcome.COMPLETED_CHAT;
    }

    static String buildResumeUserMessage(String userInput, LoopStore.Run prior) {
        String input = userInput == null ? "" : userInput;
        if (prior == null || prior.handoffReason() == null) return input;
        if (isHandoffCode(prior.handoffReason())) {
            return "[Trạng thái trước đó: đã chuyển quyền cho Owner vì " + prior.handoffReason()
                    + "; mọi bước chờ cũ đã bị hủy và không được chạy lại. Nếu Owner báo đã làm xong, "
                    + "bắt buộc quan sát lại bằng công cụ đọc mới trước khi tiếp tục; nếu Owner muốn hủy, "
                    + "đổi mục tiêu hoặc xin hướng dẫn thì làm theo yêu cầu mới.]\n" + input;
        }
        if ("CLARIFICATION".equals(prior.handoffReason())) {
            return "[Phản hồi làm rõ vòng " + prior.clarificationCount() + "/" + MAX_CLARIFICATIONS + "]\n" + input;
        }
        return input;
    }

    static String handoffMessage(String code) {
        if ("UAC_SECURE_DESKTOP".equals(code)) {
            return "NEXA đã dừng tự động hóa vì gặp hộp thoại quyền quản trị (UAC) hoặc màn hình bảo mật Windows. "
                    + "Vui lòng tự xác nhận trực tiếp trên màn hình, rồi nhắn tiếp để NEXA quan sát lại hoặc hủy.";
        }
        if ("PRIVATE".equals(code)) {
            return "NEXA đã dừng tự động hóa vì phát hiện trang nhạy cảm (mật khẩu, OTP hoặc thanh toán). "
                    + "Vui lòng tự thao tác trực tiếp trên trình duyệt; không nhập mật khẩu hay OTP vào khung chat. "
                    + "Khi xong, hãy nhắn để NEXA quan sát lại hoặc đổi yêu cầu.";
        }
        return "NEXA đã dừng lại và chuyển quyền cho bạn vì gặp trường hoặc nút nhạy cảm. "
                + "Vui lòng tự thao tác trực tiếp, rồi nhắn tiếp để NEXA quan sát lại hoặc hủy.";
    }

    static String clarificationLimitNotice(String reply) {
        String base = reply == null ? "" : reply.strip();
        String suffix = "NEXA đã dừng hỏi thêm để tránh lặp lại. Bạn có thể nêu rõ mục tiêu cụ thể, chuyển sang yêu cầu khác hoặc yêu cầu hướng dẫn tổng quát.";
        return base.isEmpty() ? suffix : base + "\n\n" + suffix;
    }
}

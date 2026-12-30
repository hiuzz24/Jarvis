package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Owner-requested consequence-based input approval policy (2026-12-22):
 * Ordinary desktop GUI actions default to ROUTINE. REVIEW is reserved strictly
 * for four high-risk consequence groups backed by observation, mechanical, or
 * proposal evidence. App names, unknown labels, and missing whitelists never
 * escalate to REVIEW. Missing target/observation returns OBSERVATION_REQUIRED;
 * PRIVATE/UAC returns BLOCKED (Approval never overrides either).
 *
 * Note: This is an explicit NEXA Owner policy, not evidence of Skydive's internal algorithm.
 */
public final class WindowInputSafety {

    public enum Tier {
        ROUTINE,
        REVIEW,
        OBSERVATION_REQUIRED,
        BLOCKED
    }

    public enum Consequence {
        NONE,
        DESTRUCTIVE,
        FINANCIAL,
        EXTERNAL_DISCLOSURE,
        DANGEROUS_SYSTEM
    }

    public record ObservedControl(String id, String kind, String label, String containerId) {
        public ObservedControl(String id, String kind, String label) {
            this(id, kind, label, "");
        }
    }

    private static final Set<String> VALID_ACTIONS = Set.of(
            "click", "double_click", "right_click", "hover", "drag", "scroll",
            "type", "type_and_submit", "hotkey");

    private static final Set<String> COMMIT_CONTROL_KINDS = Set.of(
            "button", "menuitem", "checkbox", "link");

    private static final Set<String> CONTEXT_PEER_KINDS = Set.of(
            "", "text", "label", "heading", "status", "dialog", "group", "pane",
            "edit", "combo", "checkbox", "radio");

    private static final Set<String> OBSERVED_OK_STATUSES = Set.of(
            "OK", "CAPTURED", "DESCRIBED", "VERIFIED");

    private static final Set<String> BLOCKED_SURFACE_STATUSES = Set.of(
            "PRIVATE", "UAC_SECURE_DESKTOP");

    // Context-level patterns requiring BOTH surface context AND affirmative commit control.
    private static final Pattern DESTRUCTIVE_CONTEXT = Pattern.compile(
            "(?iu)(permanently\\s+delete|cannot\\s+be\\s+undone|recycle\\s+bin|format\\s+(?:disk|drive|volume)|uninstall\\s+(?:program|app|this)|xóa\\s+vĩnh\\s+viễn|không\\s+thể\\s+hoàn\\s+tác|dọn\\s+sạch\\s+thùng\\s+rác|định\\s+dạng\\s+ổ|gỡ\\s+cài\\s+đặt)");
    private static final Pattern DESTRUCTIVE_ACTION = Pattern.compile(
            "(?iu)\\b(yes|ok|confirm|delete|empty|format|uninstall|erase|remove)\\b|xác\\s+nhận|đồng\\s+ý|xóa|gỡ|dọn\\s+sạch|định\\s+dạng");

    private static final Pattern FINANCIAL_CONTEXT = Pattern.compile(
            "(?iu)(checkout|order\\s+summary|payment\\s+method|total\\s+amount|bank\\s+transfer|card\\s+number|thanh\\s+toán|tổng\\s+tiền|chuyển\\s+khoản|chuyển\\s+tiền|đơn\\s+hàng|số\\s+thẻ)");
    private static final Pattern FINANCIAL_ACTION = Pattern.compile(
            "(?iu)\\b(pay|purchase|buy\\s+now|place\\s+order|transfer|confirm|submit\\s+order)\\b|thanh\\s+toán|mua\\s+ngay|đặt\\s+hàng|chuyển\\s+tiền|xác\\s+nhận");

    private static final Pattern EXTERNAL_CONTEXT = Pattern.compile(
            "(?iu)(recipients?|form\\s+submission|submit\\s+form|nộp\\s+đơn|gửi\\s+biểu\\s+mẫu|to\\s*:|cc\\s*:|bcc\\s*:|public\\s+post|anyone\\s+with\\s+the\\s+link|share\\s+settings|access\\s+permissions|email\\s+message|người\\s+nhận|đăng\\s+công\\s+khai|bất\\s+kỳ\\s+ai\\s+có\\s+liên\\s+kết|cấp\\s+quyền\\s+truy\\s+cập|chia\\s+sẻ\\s+với)");
    private static final Pattern EXTERNAL_ACTION = Pattern.compile(
            "(?iu)\\b(send|publish|post|share|invite|grant\\s+access|submit)\\b|nộp|gửi|đăng|xuất\\s+bản|chia\\s+sẻ|mời|cấp\\s+quyền");

    private static final Pattern DANGEROUS_SYSTEM_CONTEXT = Pattern.compile(
            "(?iu)(windows\\s+defender|real-time\\s+protection|firewall|registry\\s+editor|security\\s+permissions|access\\s+control\\s+list|run\\s+as\\s+administrator|tường\\s+lửa|bảo\\s+vệ\\s+thời\\s+gian\\s+thực|chỉnh\\s+sửa\\s+registry|quyền\\s+hệ\\s+thống|chạy\\s+với\\s+quyền\\s+quản\\s+trị)");
    private static final Pattern DANGEROUS_SYSTEM_ACTION = Pattern.compile(
            "(?iu)\\b(turn\\s+off|disable|allow|apply|delete|modify|yes|ok|run|execute)\\b|tắt|vô\\s+hiệu\\s+hóa|cho\\s+phép|áp\\s+dụng|xóa|chỉnh\\s+sửa|đồng\\s+ý|chạy");

    private WindowInputSafety() {}

    public static String stem(String executable) {
        String s = executable == null ? "" : executable.replace('\\', '/');
        s = s.substring(s.lastIndexOf('/') + 1);
        return s.toLowerCase(Locale.ROOT).replaceFirst("[.]exe$", "");
    }

    public static boolean blocked(String executable) {
        return false;
    }

    public static boolean routineControl(String executable, String kind, String action, String effect, String text) {
        return action != null && VALID_ACTIONS.contains(action);
    }

    public static boolean routineShellToggle(String executable, String role, String kind, String name,
                                             Set<String> patterns, String action, String effect, String text) {
        return Set.of("TASKBAR", "START_OR_SEARCH").contains(role) && "click".equals(action);
    }

    public static boolean routineShellSelection(String executable, String role, String kind, String name,
                                                Set<String> patterns, String action, String effect, String text) {
        return "START_OR_SEARCH".equals(role) && "click".equals(action);
    }

    public static Consequence parseConsequence(String raw) {
        if (raw == null || raw.isBlank()) return Consequence.NONE;
        return switch (raw.strip().toUpperCase(Locale.ROOT)) {
            case "DESTRUCTIVE" -> Consequence.DESTRUCTIVE;
            case "FINANCIAL" -> Consequence.FINANCIAL;
            case "EXTERNAL_DISCLOSURE", "SENSITIVE_TRANSFER" -> Consequence.EXTERNAL_DISCLOSURE;
            case "DANGEROUS_SYSTEM" -> Consequence.DANGEROUS_SYSTEM;
            default -> Consequence.NONE;
        };
    }

    public static boolean requiresReview(String consequence) {
        return parseConsequence(consequence) != Consequence.NONE;
    }

    /**
     * Mechanical risk detection derived purely from parsed input structure, never user language.
     * Exact Shift+Delete is always DESTRUCTIVE and cannot be downgraded by LOCAL_UI or consequence=NONE.
     */
    public static Consequence mechanicalConsequence(String action, String text) {
        if (!"hotkey".equals(action) || text == null || text.isBlank()) return Consequence.NONE;
        int[] keys = KeyboardChord.parse(text);
        if (keys != null && keys.length == 2) {
            boolean hasShift = (keys[0] == 0x10 || keys[1] == 0x10);
            boolean hasDelete = (keys[0] == 0x2E || keys[1] == 0x2E);
            if (hasShift && hasDelete) {
                return Consequence.DESTRUCTIVE;
            }
        }
        return Consequence.NONE;
    }

    /**
     * Escalate-only effective consequence combining observation root, target ref,
     * proposal declaration, and mechanical input evidence. A model-supplied NONE or
     * LOCAL_UI label can never downgrade observed or mechanical risk.
     */
    public static Consequence effectiveConsequence(JsonNode snapshot, JsonNode args) {
        if (snapshot != null) {
            Consequence root = parseConsequence(snapshot.path("consequence").asText(""));
            if (root != Consequence.NONE) return root;
            if (args != null) {
                String targetRef = args.path("ref").asText("");
                for (var ref : snapshot.path("refs")) {
                    if (targetRef.equals(ref.path("r").asText(""))) {
                        Consequence rc = parseConsequence(ref.path("consequence").asText(""));
                        if (rc != Consequence.NONE) return rc;
                        // Recheck the target plus its window title on older receipts. Sibling context
                        // stays with the Agent, which knows whether controls share a container.
                        Consequence paired = analyzeObservedContext(snapshot.path("title").asText(""),
                                ref.path("k").asText(""), ref.path("n").asText(""), java.util.List.of());
                        if (paired != Consequence.NONE) return paired;
                        break;
                    }
                }
            }
        }
        if (args != null) {
            Consequence declared = parseConsequence(args.path("consequence").asText(""));
            if (declared != Consequence.NONE) return declared;
            return mechanicalConsequence(args.path("action").asText(""), args.path("text").asText(""));
        }
        return Consequence.NONE;
    }

    /**
     * Context-based co-evidence analyzer for observed UI controls.
     * Never uses the target control itself as its own independent context evidence.
     * Never triggers on an app name alone or an isolated single button label.
     */
    public static Consequence analyzeObservedContext(
            String windowTitle, String controlKind, String controlName, Collection<String> siblingLabels) {
        var target = new ObservedControl("__target__", controlKind, controlName, "");
        Collection<ObservedControl> peers = null;
        if (siblingLabels != null) {
            var list = new java.util.ArrayList<ObservedControl>(siblingLabels.size());
            for (String s : siblingLabels) {
                if (s != null) {
                    list.add(new ObservedControl("", "", s, ""));
                }
            }
            peers = list;
        }
        return analyzeObservedContext(windowTitle, target, peers);
    }

    /**
     * Identity- and scope-aware co-evidence analyzer for observed UI controls.
     * Excludes the target control strictly by identity (object identity or matching non-blank id),
     * not by label string equality, and ignores unrelated control kinds or different containers.
     */
    public static Consequence analyzeObservedContext(
            String windowTitle, ObservedControl target, Collection<ObservedControl> peers) {
        if (target == null || target.kind() == null
                || !COMMIT_CONTROL_KINDS.contains(target.kind().toLowerCase(Locale.ROOT))) {
            return Consequence.NONE;
        }
        String label = target.label() == null ? "" : target.label().strip();
        if (label.isEmpty()) return Consequence.NONE;

        String targetId = target.id() == null ? "" : target.id().strip();
        String targetContainer = target.containerId() == null ? "" : target.containerId().strip();

        StringBuilder ctx = new StringBuilder();
        if (windowTitle != null && !windowTitle.isBlank()) {
            ctx.append(windowTitle.strip()).append('\n');
        }
        if (peers != null) {
            for (ObservedControl peer : peers) {
                if (peer == null || peer == target) continue;
                String peerId = peer.id() == null ? "" : peer.id().strip();
                if (!targetId.isEmpty() && targetId.equals(peerId)) continue;
                String peerContainer = peer.containerId() == null ? "" : peer.containerId().strip();
                if (!targetContainer.isEmpty() && !peerContainer.isEmpty() && !targetContainer.equals(peerContainer)) {
                    continue;
                }
                String peerKind = peer.kind() == null ? "" : peer.kind().strip().toLowerCase(Locale.ROOT);
                if (!CONTEXT_PEER_KINDS.contains(peerKind)) continue;
                String peerLabel = peer.label() == null ? "" : peer.label().strip();
                if (!peerLabel.isEmpty()) {
                    ctx.append(peerLabel).append('\n');
                }
            }
        }
        String context = ctx.toString();
        if (context.isBlank()) return Consequence.NONE;

        if (DESTRUCTIVE_CONTEXT.matcher(context).find() && DESTRUCTIVE_ACTION.matcher(label).find()) {
            return Consequence.DESTRUCTIVE;
        }
        if (FINANCIAL_CONTEXT.matcher(context).find() && FINANCIAL_ACTION.matcher(label).find()) {
            return Consequence.FINANCIAL;
        }
        if (EXTERNAL_CONTEXT.matcher(context).find() && EXTERNAL_ACTION.matcher(label).find()) {
            return Consequence.EXTERNAL_DISCLOSURE;
        }
        if (DANGEROUS_SYSTEM_CONTEXT.matcher(context).find() && DANGEROUS_SYSTEM_ACTION.matcher(label).find()) {
            return Consequence.DANGEROUS_SYSTEM;
        }
        return Consequence.NONE;
    }

    public static Tier classify(JsonNode snapshot, JsonNode args) {
        if (snapshot == null || args == null) {
            return Tier.OBSERVATION_REQUIRED;
        }
        String status = snapshot.path("status").asText("");
        if (BLOCKED_SURFACE_STATUSES.contains(status)) {
            return Tier.BLOCKED;
        }
        if (!OBSERVED_OK_STATUSES.contains(status)
                || !snapshot.path("bindingId").asText("").equals(args.path("binding_id").asText(""))
                || !snapshot.path("snapshotId").asText("").equals(args.path("snapshot_id").asText(""))) {
            return Tier.OBSERVATION_REQUIRED;
        }
        String targetRef = args.path("ref").asText("");
        JsonNode refs = snapshot.path("refs");
        if (refs.isArray() && !args.hasNonNull("x")) {
            if (targetRef.isBlank()) {
                return Tier.OBSERVATION_REQUIRED;
            }
            boolean refFound = false;
            for (var ref : refs) {
                if (targetRef.equals(ref.path("r").asText(""))) {
                    refFound = true;
                    if (args.has(SliderTarget.FIELD)) {
                        var target=SliderTarget.parse(args.path(SliderTarget.FIELD).textValue());
                        boolean key="hotkey".equals(args.path("action").textValue());
                        if (target==null || !key && (!"slider".equals(ref.path("k").textValue())
                                || !"click".equals(args.path("action").textValue()))) return Tier.OBSERVATION_REQUIRED;
                        var track=snapshot.path("sliders").path(target.index()-1);
                        boolean separate=key && !"slider".equals(ref.path("k").textValue());
                        if (track.path("adPlaying").asBoolean()
                                || !target.matches(track,separate?track.path("ref").textValue():targetRef))
                            return Tier.OBSERVATION_REQUIRED;
                    } else if ("slider".equals(ref.path("k").textValue())
                            && !Set.of("hotkey","hover").contains(args.path("action").asText())) return Tier.OBSERVATION_REQUIRED;
                    if (ref.path("private").asBoolean(false) || ref.path("password").asBoolean(false)) {
                        return Tier.BLOCKED;
                    }
                    break;
                }
            }
            if (!refFound) {
                return Tier.OBSERVATION_REQUIRED;
            }
        }
        return effectiveConsequence(snapshot, args) != Consequence.NONE ? Tier.REVIEW : Tier.ROUTINE;
    }
}

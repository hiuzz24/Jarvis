package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.ToolProtocol;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Only the Owner can impose or explicitly lift a window restriction. Retain it across corrections. */
final class ExistingWindowIntent {
    static final String QUESTION = "WINDOW_SCOPE_CHOICE";
    static final String ASK = "ASK_WINDOW_CHANGE";
    enum Choice { ALLOW, KEEP }

    /** Reserved read selector only requests the native card. It never reaches an Agent. */
    static boolean asks(NativeToolCall call) {
        if (!"uia_snapshot".equals(call.name()) || call.arguments()==null
                || !ASK.equals(call.arguments().path("app").textValue())) return false;
        for (var field:call.arguments().properties())
            if (!"app".equals(field.getKey()) && !field.getValue().isNull()) return false;
        return true;
    }

    static boolean limited(LoopStore.Run run,String command) {
        return run.windowAnchor()!=null || run.windowDecision()!=Choice.ALLOW && requested(command);
    }

    private static final Pattern QUOTED = Pattern.compile(
            "\"[^\"]*\"|“[^”]*”|‘[^’]*’|`[^`]*`|(?<!\\w)'[^']*'(?!\\w)");
    private static final String WINDOW = "(?:cua so|trinh duyet|ung dung)";
    private static final Pattern LIMIT = Pattern.compile(
            "\\b(?:khong|dung) (?:duoc )?mo (?:them )?(?:mot )?cua so(?: (?:nao )?(?:moi|khac|nua)|(?=[.,;!?]|$))"
            + "|\\b(?<!khong )(?:chi (?:duoc )?(?:(?:su dung|dung|thao tac|lam viec) )?|(?:su dung|dung) duy nhat )(?:(?:tren|trong|voi|o) )?"
            + WINDOW + " [^.,;!?\\n]{0,100}\\b(?:nay|do|hien tai|hien co|san co|co san|(?:da|dang) mo|mo san)\\b"
            + "|\\b(?:khong|dung) (?:duoc )?mo them cua so\\b"
            + "|\\b(?:do not|don't|never) open (?:another|(?:a |any )?(?:new|other|additional)) windows?\\b"
            + "|\\b(?:only (?:use|work in|interact with)|use only) (?:the )?(?:this|that|current|existing|(?:already )?open) [^.,;!?\\n]{0,100}\\bwindow\\b"
            + "|\\b(?:this|current|existing|open) window only\\b");

    // An explicit, standalone Owner authorization. A quote, a conditional or a request to
    // type these words is not permission. A simultaneous restriction takes precedence.
    private static final Pattern RELEASE = Pattern.compile(
            "^(?:(?:toi )?cho phep (?:ban |nexa )?mo (?:them |mot )?cua so (?:moi|khac)"
            + "|(?:you may|i allow you to) open (?:another|a new) window)[.!]?$");

    static String initial(String command, String inherited) {
        if (inherited == null) return requested(command) ? ToolProtocol.ACQUIRE_WINDOW : null;
        if (command == null || requested(command) || !RELEASE.matcher(normalize(command)).matches()) return inherited;
        return null;
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ','d').replace('’','\'').replaceAll("[\\t\\p{Z}]+"," ").strip();
    }

    /** A complete restriction on creating windows. This is not a negated website destination. */
    static boolean standaloneLimit(String clause) {
        return clause != null && LIMIT.matcher(normalize(clause)).matches();
    }

    static boolean requested(String command) {
        if (command == null || command.isBlank()) return false;
        return LIMIT.matcher(normalize(QUOTED.matcher(command).replaceAll(" "))).find();
    }

    static String verifiedAnchor(com.fasterxml.jackson.databind.JsonNode result) {
        if (result == null || !"verified".equals(result.path("status").asText())) return null;
        var data = result.path("data");
        String binding = data.path("bindingId").asText();
        return "OK".equals(data.path("status").asText()) && binding.matches("win_[0-9a-f]{16}")
                && data.path("snapshotId").asText().matches("uia_[0-9a-f]{16}") ? binding : null;
    }

    /** Earliest verified UIA result in the durable run, even after later reads, input or history compaction.
     * The opaque anchor correlates the Agent's local identity. It never authorizes reuse of a stale input ref. */
    static String anchor(List<LoopStore.Call> calls) {
        for (var call : calls) {
            if (!"uia_snapshot".equals(call.code()) || call.request() == null) continue;
            String binding = verifiedAnchor(call.result());
            if (binding != null) return binding;
        }
        return ToolProtocol.ACQUIRE_WINDOW;
    }

    private ExistingWindowIntent() {}
}

package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.ToolProtocol;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Explicit scope in the current Owner command. Never infer it from a tool, a page, a draft or previous turns. */
final class ExistingWindowIntent {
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

    static boolean requested(String command) {
        if (command == null || command.isBlank()) return false;
        String text = QUOTED.matcher(command).replaceAll(" ");
        text = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ','d').replace('’','\'').replaceAll("[\\t\\p{Z}]+"," ").strip();
        return LIMIT.matcher(text).find();
    }

    /** Earliest verified UIA result in the durable run, even after later reads, input or history compaction.
     * The opaque anchor correlates the Agent's local identity. It never authorizes reuse of a stale input ref. */
    static String anchor(List<LoopStore.Call> calls) {
        for (var call : calls) {
            if (!"uia_snapshot".equals(call.code()) || call.request() == null || call.result() == null
                    || !"verified".equals(call.result().path("status").asText())) continue;
            var data = call.result().path("data");
            if (!"OK".equals(data.path("status").asText())) continue;
            String binding = data.path("bindingId").asText();
            if (binding.matches("win_[0-9a-f]{16}") && data.path("snapshotId").asText().matches("uia_[0-9a-f]{16}"))
                return binding;
        }
        return ToolProtocol.ACQUIRE_WINDOW;
    }

    private ExistingWindowIntent() {}
}

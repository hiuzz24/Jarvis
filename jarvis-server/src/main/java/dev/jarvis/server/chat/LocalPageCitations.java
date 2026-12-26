package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.shared.protocol.BrowserDestination;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolves opaque UIA references for local presentation only. Never a navigation source. */
final class LocalPageCitations {
    private static final Pattern MARK = Pattern.compile("\\[P-[a-f0-9]{16}]");
    private static final Pattern URL = Pattern.compile("(?i)(?:https?://|www\\.)[^\\s<>\"'\u0060]+");
    private static final String FOOTER = "\n\nNguồn từ cửa sổ đã đọc\n";
    private static final String MISSING = "(chưa xác minh được link)";

    private LocalPageCitations() {}

    // The model interprets the request. The Server binds the quoted fragment to this Owner turn.
    static boolean fromOwner(String command, JsonNode args) {
        String quote = args.path("citation_for").asText("");
        return command != null && quote.length() >= 3 && quote.length() <= 96 && quote.strip().equals(quote)
                && quote.codePoints().anyMatch(Character::isLetter)
                && Pattern.compile("(?<![\\p{L}\\p{M}\\p{N}_])" + Pattern.quote(quote) + "(?![\\p{L}\\p{M}\\p{N}_])")
                        .matcher(command).find();
    }

    static String reference(JsonNode data) {
        String sid = data.path("snapshotId").asText("");
        return sid.matches("uia_[a-f0-9]{16}") ? "[P-" + sid.substring(4) + "]" : null;
    }

    static String forModel(String reply) {
        if (reply == null) return null;
        int index = reply.indexOf(FOOTER);
        return index < 0 ? reply : reply.substring(0, index);
    }

    static String brief(String text, List<LoopStore.Call> calls) {
        if (text == null) return null;
        String plain = MARK.matcher(text).replaceAll("").strip();
        return (attempted(calls) && URL.matcher(plain).find()) || plain.isEmpty()
                ? "Xem phần Chi tiết để kiểm tra nguồn." : plain;
    }

    private static boolean attempted(List<LoopStore.Call> calls) {
        return calls.stream().anyMatch(c -> "uia_snapshot".equals(c.code()) && c.arguments() != null
                && c.arguments().hasNonNull("citation_for"));
    }

    static String display(String text, UUID owner, UUID device, List<LoopStore.Call> calls, ToolHistory history) {
        boolean requested = attempted(calls);
        if (!requested && !MARK.matcher(text).find()) return text;
        var available = new LinkedHashMap<String,String>();
        for (var c : calls) {
            if (!"uia_snapshot".equals(c.code()) || !"FINAL".equals(c.state()) || c.request() == null || c.arguments() == null
                    || !c.arguments().hasNonNull("citation_for") || c.result() == null
                    || !"verified".equals(c.result().path("status").asText())) continue;
            var data = c.result().path("data");
            var tag = reference(data);
            if (tag == null || !tag.equals(c.result().path("sourceRef").asText()) || !"OK".equals(data.path("status").asText())) continue;
            String address = history.source(owner, device, c.request(), data);
            if (BrowserDestination.publicCitation(address, data.path("pageHostHash").asText(null))) available.put(tag, address);
        }
        // Web search sources were independently verified. Never accept an OCR or model-written substitute.
        var verified = WebSearchCitations.collectVerifiedUrls(calls);
        String body = URL.matcher(text).replaceAll(m -> verified.contains(m.group()) ? Matcher.quoteReplacement(m.group()) : MISSING);
        var cited = new LinkedHashMap<String,Integer>();
        body = MARK.matcher(body).replaceAll(m -> {
            var url = available.get(m.group());
            if (url == null) return MISSING;
            return "[" + cited.computeIfAbsent(url, ignored -> cited.size() + 1) + "]";
        });
        if (cited.isEmpty()) return body.contains(MISSING) ? body : body + "\n\nChưa xác minh được link từ cửa sổ.";
        var local = new StringBuilder(body).append(FOOTER);
        cited.forEach((address, n) -> local.append('[').append(n).append("] ").append(address).append('\n'));
        return local.toString().stripTrailing();
    }
}

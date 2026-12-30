package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.BrowserLinkPolicy;
import dev.jarvis.shared.protocol.PublicNavigation;
import java.util.HashMap;
import java.util.Map;

/** Transient UIA evidence. Raw document paths and warning text never leave this process. */
final class DocumentSafety {
    private DocumentSafety() {}
    record Page(String host, PublicNavigation.Verdict verdict, Map<String,String> links, String documentKey) {
        Page(String host, PublicNavigation.Verdict verdict, Map<String,String> links) { this(host,verdict,links,null); }
        Page { links=Map.copyOf(links); }
        @Override public String toString() { return "[local document check "+verdict+"]"; }
    }

    static Page read(JsonNode raw) {
        String address=raw.path("documentAddress").asText("");
        StringBuilder visible=new StringBuilder(raw.path("surfaceText").asText(""));
        if (!address.isBlank()) raw.path("texts").forEach(t -> visible.append(' ').append(t.asText("")));
        String text=visible.toString();
        var verdict=PublicNavigation.surface(text);
        if (address.isBlank() && verdict.readable()) return null;
        if (!address.isBlank()) verdict=PublicNavigation.document(address,text);
        String host=PublicNavigation.host(address);
        if (verdict.readable() && !host.equalsIgnoreCase(raw.path("documentHost").asText("")))
            verdict=PublicNavigation.Verdict.BLOCK;
        Map<String,String> links=new HashMap<>();
        if (verdict.readable()) {
            // Direct opening has no search-wrapper exception. Only an observed search click has one.
            var seen=new java.util.HashSet<String>();
            for(var item:raw.path("refs")) {
                String id=item.path("runtimeId").asText("");
                if (!seen.add(id)) { links.remove(id); continue; }
                String target=item.path("documentLink").asText(null);
                if (id.isBlank() || !"link".equals(item.path("kind").asText()) || links.size()>=64
                        || !PublicNavigation.launchable(target)) continue;
                var decision=BrowserLinkPolicy.classify(host,target,"PUBLIC_READING",item.path("name").asText(""),false);
                if (decision==BrowserLinkPolicy.Decision.FOLLOW || decision==BrowserLinkPolicy.Decision.KEEP_HOST)
                    links.put(id,target);
            }
        }
        System.out.println("NEXA document actualHost="+(host==null?"UNVERIFIED":host)+" verdict="+verdict);
        return new Page(host,verdict,links,verdict.readable() ? BrowserLinkGuard.documentKey(address) : null);
    }

    static String denial(Map<String,String> args,Page page) {
        if(page==null)return null;
        String action=args.getOrDefault("action",""),text=args.getOrDefault("text","");
        return switch(page.verdict()) {
            case BLOCK -> "BROWSER_LINK_OUT_OF_SCOPE";
            case ALTERNATIVE -> "BROWSER_ALTERNATIVE_REQUIRED";
            case ASK -> "BROWSER_LINK_CONFIRMATION_REQUIRED";
            case WARNING -> "BROWSER_SECURITY_WARNING";
            case LEAVE -> "hotkey".equals(action) && "alt+left".equalsIgnoreCase(text) ? null : "BROWSER_LEAVE_PAGE";
            case HTTP -> PublicNavigation.sendsData(action,text) ? "BROWSER_HTTP_READ_ONLY" : null;
            case HTTPS -> null;
        };
    }
}

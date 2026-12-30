package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.server.tools.ToolHistory;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.BrowserLinkPolicy;
import dev.jarvis.shared.protocol.PublicNavigation;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Policy from the Owner's words, separate from tool or page text. No list of sites or app-specific actions. */
final class WebReadback {
    private WebReadback() {}
    static final String WARNING="BROWSER_SECURITY_WARNING", LEAVE="BROWSER_LEAVE_PAGE",
            ALTERNATIVE="BROWSER_ALTERNATIVE_REQUIRED", READ_ONLY="BROWSER_HTTP_READ_ONLY",
            SOURCE_MISSING="BROWSER_SOURCE_UNVERIFIED", DOCUMENT_REQUIRED="BROWSER_DOCUMENT_REQUIRED";
    private static final Pattern SOURCE=Pattern.compile(
            "\\b(?:(?:chi (?:duoc )?(?:su dung|dung|lay (?:tin|thong tin)|doc|tra|tim|tham khao)(?: tu| tren)?"
            + "|(?:dung|su dung|doc|tham khao) duy nhat) (?:mot )?(?:trang(?: web)? |website |nguon |mien |ten mien |url )?"
            + "|(?:only (?:use|read|cite)|(?:use|read|cite) only) (?:the |this |that )?(?:website |domain |page |site |source )?)"
            + "(?:https?://)?([a-z0-9-]+(?:\\.[a-z0-9-]+)*)");
    private static final Pattern WINDOW=Pattern.compile("^(?:cua|ung|phan|window|app|trinh|browser|thiet|may|chuot|ban|phim|keyboard|thao|tieng|ngon|du|tai|file)$");
    private static final Pattern STAY=Pattern.compile(
            "\\b(?:(?:khong|dung) (?:duoc )?(?:roi|ra khoi|chuyen khoi|chuyen sang|di sang|mo|truy cap|sang)"
            + "(?: khoi)? (?:trang|mien|website|host|https?://|[a-z0-9-]+\\.)|"
            + "(?:chi (?:duoc )?(?:o|trong|truy cap|mo|vao)|gioi han (?:trong|o|tai)) (?:trang|url|mien|website|host|https?://|[a-z0-9-]+\\.)|"
            + "(?:do not leave|don't leave|never leave|stay (?:on|within)|remain (?:on|within)|only (?:on|within|visit|access))"
            + " (?:the |this |that |one |current )*(?:page|site|website|url|host|domain|https?://|[a-z0-9-]+\\.))");
    private static String words(String input) {
        return Normalizer.normalize(input==null?"":input.toLowerCase(Locale.ROOT),Normalizer.Form.NFD)
                .replaceAll("\\p{M}+","").replace('đ','d').replace('’','\'').replaceAll("[\\s\\p{Z}]+"," ");
    }

    static boolean locked(String owner) {
        return owner==null || owner.isBlank() || STAY.matcher(words(owner)).find();
    }

    static String source(String owner) {
        String cmd=words(owner);
        if(cmd.matches(".*\\b(?:only (?:use|read|cite)|(?:use|read|cite) only) (?:this|the current) (?:page|site|website)\\b.*"))
            return "this";
        var m=SOURCE.matcher(cmd);
        while(m.find()) {
            String name=m.group(1);
            boolean named=cmd.substring(m.start(),m.end()).matches(".*\\b(?:trang|website|site|page|source|nguon|mien|domain|url)\\b.*");
            if (WINDOW.matcher(name).matches() || !named && name.indexOf('.')<0) continue;
            return name;
        }
        if(cmd.matches(".*\\b(?:use |read )?(this|the current) (page|site|website) only\\b.*"))return "this";
        return null;
    }

    static boolean sourceMatches(String restriction,List<LoopStore.Call> calls, JsonNode page) {
        if(restriction==null)return true;
        String host=page.path("pageHost").textValue();
        if (!readable(page) || host==null)return false;
        if(Set.of("this","nay","do","hien").contains(restriction)) {
            for(var c:calls) if ("uia_snapshot".equals(c.code()) && c.result()!=null && readable(c.result().path("data")))
                return c.result().at("/data/pageHostHash").equals(page.path("pageHostHash"));
            return true;
        }
        if (restriction.contains(".")) return BrowserLinkPolicy.sameHost(restriction,host);
        String domain=BrowserLinkPolicy.registeredDomain(host);
        return domain!=null && domain.startsWith(restriction+".");
    }

    static boolean readable(JsonNode data) {
        return data!=null && "OK".equals(data.path("status").asText())
                && Set.of("HTTP","HTTPS").contains(data.path("webSafety").asText())
                && data.path("pageHostHash").asText("-").equals(BrowserDestination.hostDigest(data.path("pageHost").asText()));
    }

    static boolean canAnswer(String owner,List<LoopStore.Call> calls) {
        if(source(owner)==null) return true;
        for (var c:calls.reversed()) if ("uia_snapshot".equals(c.code()) && c.result()!=null && c.result().path("data").has("pageHostHash"))
            return "verified".equals(c.result().path("status").asText()) && sourceMatches(source(owner),calls,c.result().path("data"));
        return false;
    }

    // Off-source results may be used to find a link. They are never eligible evidence or a citation.
    static void routeOnly(String owner,List<LoopStore.Call> calls,ObjectNode result) {
        String source=source(owner);
        if(source==null || !(result.path("data") instanceof ObjectNode data) || !data.has("pageHostHash")
                || sourceMatches(source,calls,data)) return;
        data.remove(List.of("texts","sliders","sourceRef","sourceHint"));
        data.put("title","");
        for (var item : data.path("refs")) if (item instanceof ObjectNode ref) {
            if (!Set.of("link","button","edit","combo","menuitem","tab").contains(ref.path("k").asText())) ref.remove("n");
            ref.remove(List.of("value","text","selectedText"));
        }
        result.remove(List.of("sourceRef","sourceHint"));
        result.put("routeOnly",true);
        result.put("nextStep","Navigation only. Find the Owner's source. Do not answer from this page.");
    }

    static String resolveLink(UUID owner, UUID device, List<LoopStore.Call> calls, JsonNode args, ToolHistory history) {
        if (!"UIA_LINK".equals(args.path("site_kind").asText()) || calls.isEmpty())return null;
        var read=calls.getLast();
        if (!"uia_snapshot".equals(read.code()) || read.request()==null || !"FINAL".equals(read.state())
                || !NativeFeedback.verifiedRead(read) || !NativeFeedback.freshId(calls,read))return null;
        JsonNode data=read.result().path("data");
        String ref=args.path("site_name").asText();
        if(!readable(data) || !args.path("url").asText("-").equals(data.path("snapshotId").asText()))return null;
        int count=0;
        for(var item:data.path("refs")) if(ref.equals(item.path("r").asText())) {
            if (!"link".equals(item.path("k").asText()) || !item.path("linkAvailable").asBoolean())return null;
            count++;
        }
        if(count!=1)return null;
        String address=history.destination(owner,device,read.request(),data,ref);
        return PublicNavigation.launchable(address) ? address : null;
    }

    // Only a unique, observed editable control can gain focus as part of text entry.
    // A read-only web document itself is never a substitute for an editor.
    static boolean clickEditor(JsonNode data, JsonNode args) {
        // The strict tool schema also represents absent image coordinates with JSON null.
        if (data==null || args==null || args.has("retry_of")
                || args.hasNonNull("x") || args.hasNonNull("y") || args.hasNonNull("x2") || args.hasNonNull("y2")
                || !Set.of("type","type_and_submit").contains(args.path("action").asText())) return false;
        JsonNode editor=null;
        for (var row : data.path("refs")) {
            if (!args.path("ref").asText("").equals(row.path("r").asText("-"))) continue;
            if (editor!=null) return false;
            editor=row;
        }
        if (editor==null || editor.path("f").asBoolean() || editor.path("noBounds").asBoolean()) return false;
        String kind=editor.path("k").asText();
        return Set.of("edit","combo").contains(kind)
                || ("document".equals(kind) && !data.has("pageHostHash") && "type".equals(args.path("action").asText()));
    }

    static String editorGuard(String owner, JsonNode args, JsonNode data) {
        boolean focus=clickEditor(data,args);
        boolean document=locked(owner) && PublicNavigation.enter(args.path("action").asText(),args.path("text").asText());
        if (document) return focus ? "FOCUS_DOCUMENT" : "DOCUMENT";
        return focus ? "FOCUS" : null;
    }

    static String gate(String owner, JsonNode args, JsonNode observed) {
        if(args==null)return null;
        String action=args.path("action").asText(), text=args.path("text").asText();
        if(observed!=null) {
            String policy=observed.path("webSafety").asText();
            if("WARNING".equals(policy))return WARNING;
            if("HTTP".equals(policy) && PublicNavigation.sendsData(action,text)) return READ_ONLY;
            if ("LEAVE".equals(policy))return "hotkey".equals(action) && "alt+left".equalsIgnoreCase(text) ? null : LEAVE;
            if(Set.of("BLOCK","ALTERNATIVE","ASK").contains(policy))return OwnerWebLaunch.LINK_DENIED;
            for(var ref:observed.path("refs")) if("link".equals(ref.path("k").asText())
                    && args.path("ref").asText("-").equals(ref.path("r").asText()) && observed.has("pageHostHash")
                    && !Set.of("click","scroll","hover").contains(action)
                    && !("hotkey".equals(action)&& !PublicNavigation.enter(action,text)))
                return "BROWSER_LINK_ACTION_REQUIRED";
        }
        if (!locked(owner) || !PublicNavigation.enter(action,text))return null;
        if (observed==null || !observed.hasNonNull("pageHostHash")) return DOCUMENT_REQUIRED;
        int matches=0;
        for(var ref:observed.path("refs")) {
            if(!ref.path("inDocument").asBoolean() || (!ref.path("f").asBoolean() && !clickEditor(observed,args))
                    || !Set.of("edit","combo").contains(ref.path("k").asText()))continue;
            if(ref.path("r").asText("-").equals(args.path("ref").asText()))matches++;
        }
        return matches==1 ? null : DOCUMENT_REQUIRED;
    }

    /** Derived from this run's receipts, including after a reconnect. A successful read
     * closes the quarantine, but does not replenish the allowance for this dispatch. */
    record AddressWait(int failures, String selector, UUID lastUnreadable) {
        private static final List<Long> MINIMUM_MS=List.of(2_000L,4_000L,8_000L);
        static final int RETRIES=MINIMUM_MS.size();
        boolean pending() { return selector!=null; }
        long minimumMillis() { return MINIMUM_MS.get(failures-1); }
        boolean permits(String tool, JsonNode args) {
            return !pending() || (failures<=RETRIES && "uia_snapshot".equals(tool) && args!=null
                    && !selector.isBlank() && selector.equals(args.path("app").textValue()));
        }
    }

    private static boolean hostEvidence(JsonNode data) {
        // Older agents may return just the digest. Never accept a conflicting host with it.
        return LargePayloadProtocol.validSha256(data.path("pageHostHash").textValue())
                && (!data.has("pageHost") && !data.has("webSafety") || readable(data));
    }

    static AddressWait addressWait(List<LoopStore.Call> calls) {
        int failures=0;
        String selector=null;
        UUID lastUnreadable=null;
        for (var c:calls) {
            if (DelayedLinkRead.loading(c)) {
                failures=1;
                String app=LoopCoordinator.actedOn(c,calls);
                selector=app==null ? "" : app;
                lastUnreadable=c.request();
                continue;
            }
            if (OwnerWebLaunch.deliveredStep(c)) {
                failures=0;
                selector=null;
                lastUnreadable=null;
                continue;
            }
            if (!"uia_snapshot".equals(c.code()) || !"FINAL".equals(c.state())
                    || c.result()==null || "cancelled".equals(c.result().path("status").textValue())) continue;
            if (OwnerWebLaunch.UNREADABLE.equals(c.result().path("code").textValue())) {
                ++failures;
                lastUnreadable=c.request();
                if (selector==null) selector=c.arguments().path("app").asText("");
            } else if (selector!=null && NativeFeedback.verifiedRead(c)
                    && selector.equals(c.arguments().path("app").textValue())
                    && hostEvidence(c.result().path("data"))) {
                selector=null;
            }
        }
        return new AddressWait(failures,selector,selector==null ? null : lastUnreadable);
    }

    static String observe(String owner, List<LoopStore.Call> calls,LoopStore.Call read,ObjectNode result) {
        JsonNode data=result.path("data");
        switch(data.path("webSafety").asText()) {
            case "WARNING": return WARNING;
            case "BLOCK": return OwnerWebLaunch.LINK_DENIED;
            case "ASK": return OwnerWebLaunch.LINK_ASK;
            case "ALTERNATIVE": return ALTERNATIVE;
            case "LEAVE": return LEAVE;
        }
        var returning=BrowserReturn.pending(calls);
        if (returning.active()) return returning.verify(owner,calls,read,result);
        var wait=addressWait(calls);
        if (!wait.permits(read.code(),read.arguments())) return OwnerWebLaunch.LINK_DENIED;
        var slow=DelayedLinkRead.source(calls,read);
        if (slow!=null) return DelayedLinkRead.verify(owner,calls,slow,read,result);
        if (wait.pending() && (!"verified".equals(result.path("status").textValue())
                || !"OK".equals(data.path("status").textValue()) || !hostEvidence(data)))
            return OwnerWebLaunch.UNREADABLE;
        String issue=OwnerWebLaunch.checkReadback(calls,read,result);
        if (!readable(data) || !"verified".equals(result.path("status").asText())) return issue;
        String actual=data.path("pageHost").asText();
        boolean hard=locked(owner);
        if (issue!=null && !OwnerWebLaunch.REDIRECT.equals(issue))return issue;
        var action=OwnerWebLaunch.precedingAction(calls,read);
        String previous=null, destination=null;
        BrowserReturn.Control control=null;
        boolean verifiedChange=false, queryPage=false;
        if(action!=null && "browser_open_in".equals(action.code())) {
            destination=PublicNavigation.host(action.arguments().path("url").asText());
            verifiedChange=destination!=null && LoopCoordinator.actedOn(action,calls).equalsIgnoreCase(data.path("app").asText());
        } else if(action!=null && ToolCatalog.WINDOW_INPUT_ACTION.equals(action.code())) {
            JsonNode before=OwnerWebLaunch.boundWindow(action,calls);
            if(before!=null) {
                previous=before.path("pageHost").textValue();
                control=BrowserReturn.control(action,before);
                String token=OwnerWebLaunch.submittedToken(action.arguments());
                destination=token!=null ? PublicNavigation.host(token.contains("://")?token:"https://"+token) : null;
                boolean query="type_and_submit".equals(action.arguments().path("action").asText())
                        && token==null && (before.has("pageHostHash") || before.path("app").equals(data.path("app")));
                boolean link=OwnerWebLaunch.isLink(action.arguments(),before)
                        && action.result().hasNonNull("matchedLinkHostHash");
                boolean entry=destination!=null || query;
                verifiedChange=(entry || link) && NativeFeedback.provesWindow(action,data)
                        && before.path("app").equals(data.path("app"));
                queryPage=query && verifiedChange;
            }
        }
        boolean changed=issue!=null || previous!=null && !BrowserLinkPolicy.sameHost(previous,actual);
        String outcome=null;
        if (PublicNavigation.lookalike(previous,actual) || PublicNavigation.lookalike(destination,actual)) outcome=ALTERNATIVE;
        else if (changed && (!verifiedChange || hard)) outcome=BrowserReturn.changed(owner,calls,action,read,result);
        org.slf4j.LoggerFactory.getLogger(WebReadback.class).info(
                "NEXA web oldHost={} targetHost={} actualHost={} verdict={} reason={} kind={} scope={}", previous,destination,actual,
                outcome==null?"CHECKED":BrowserReturn.ONLY.equals(outcome)?"BACK_ONLY":"STOP",
                outcome==null?data.path("webSafety").asText():outcome,
                control==null?"OTHER":control.kind(), control==null?"UNKNOWN":control.scope());
        if (outcome!=null)return outcome;
        result.put("checkedWebHost",data.path("pageHostHash").asText());
        if(queryPage)result.put("queryPage",true);
        routeOnly(owner,calls,result);
        return null;
    }
}

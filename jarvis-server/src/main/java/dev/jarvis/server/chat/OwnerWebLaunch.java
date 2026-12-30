package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.BrowserLinkPolicy;
import dev.jarvis.shared.protocol.LargePayloadProtocol;
import dev.jarvis.shared.protocol.KeyboardChord;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;

/** Owner address authority. Exact local UIA links are handled separately by WebReadback. */
final class OwnerWebLaunch {
    private OwnerWebLaunch() {}
    static final String REFUSAL = "$.url:owner_address_required_use_visible_search_do_not_guess_another_domain";
    static final String REDIRECT = "BROWSER_DOMAIN_CHANGED";
    static final String UNREADABLE = "BROWSER_DOMAIN_UNVERIFIED";

    // An explicit destination takes priority. Never substitute a different suffix for one in the command.
    private static final Pattern ADDRESS = Pattern.compile(
            "(?i)https?://|(?<![\\p{L}0-9-])[a-z0-9-]{1,63}\\.[a-z]{2,63}(?![\\p{L}0-9-])");

    record Source(String name, String host, boolean inferred) {}
    static Source source(String input, JsonNode args) {
        String url = args.path("url").asText("");
        if (input == null || !BrowserDestination.open(url) || dev.jarvis.shared.protocol.PublicNavigation.host(url)==null) return null;
        URI address = URI.create(url);
        String host = address.getHost().toLowerCase(Locale.ROOT);
        if (literal(input, url)) return new Source(host, host, false);
        if (!home(address) || !address.getScheme().equals("https")) return null;
        if (literal(input.toLowerCase(Locale.ROOT), host)) return new Source(host, host, false);
        if (ADDRESS.matcher(input).find() || !Set.of("KNOWN_PUBLIC","GOVERNMENT").contains(args.path("site_kind").asText())
                || host.contains("xn--")) return null;

        String name = args.path("site_name").asText("");
        if (!name.matches("[A-Za-z0-9-]{1,63}") || !literal(input, name)) return null;
        String suffix = BrowserDestination.suffix(host);
        if (suffix == null || host.equals(suffix)) return null;
        String[] labels = host.substring(0,host.length()-1-suffix.length()).split("\\.");
        if (labels.length > 2 || !labels[labels.length-1].equalsIgnoreCase(name)) return null;
        if (labels.length == 2 && !"www".equals(labels[0]) && !language(input,labels[0])) return null;
        return new Source(name, host, true);
    }

    static final String ENTRY_REFUSAL = "$.text:owner_url_required_use_visible_search_or_click_observed_link";
    static final String SPLIT_REFUSAL = "$.text:address_requires_local_readback_before_enter";
    // Match a single address, never a URL embedded in prose, a multi-word query or a search operator.
    private static final Pattern ADDRESS_TOKEN = Pattern.compile(
            "(?iu)^(?:[a-z][a-z0-9+.-]*://|https?:[\\\\/]|//|(?:localhost|\\[[0-9a-f:]+\\]|"
            + "(?:[\\p{L}\\p{N}_-]++[.])++[\\p{L}][\\p{L}\\p{N}-]{1,62}\\.?|(?:[0-9]+\\.){3}[0-9]+)"
            + "(?=[:/?#\\\\]|$))");

    static String addressToken(String text) {
        String value = text.strip();
        if (value.isEmpty() || value.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))
                || !ADDRESS_TOKEN.matcher(value).find()) return null;
        // A bare file name with no public suffix is a query, not an inferred destination.
        // Explicit schemes, paths and private/local addresses still go through the full public URL check.
        if (value.matches("[a-zA-Z0-9.-]+") && BrowserDestination.open("https://" + value)
                && BrowserDestination.suffix(value.toLowerCase(Locale.ROOT)) == null) return null;
        return value;
    }

    private static String addressUrl(String text) {
        return text.contains("://") ? text : "https://" + text;
    }

    static Source entrySource(String command, String token) {
        if (command == null || token == null || !token.equals(addressToken(token))) return null;
        String url = addressUrl(token);
        if (!BrowserDestination.open(url) || dev.jarvis.shared.protocol.PublicNavigation.host(url)==null) return null;
        // Typing is stricter than launching. A schemeless path must itself be an exact Owner token.
        if (!url.equals(token) && literal(command, token)) {
            String host = URI.create(url).getHost().toLowerCase(Locale.ROOT);
            return new Source(host, host, false);
        }
        if (!url.equals(token) && !literal(command.toLowerCase(Locale.ROOT), token.toLowerCase(Locale.ROOT))) return null;
        return source(command, com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("url",url));
    }

    static String submittedToken(JsonNode args) {
        return "type_and_submit".equals(args.path("action").asText()) ? addressToken(args.path("text").asText("")) : null;
    }

    // A bare Enter cannot perform the Agent's exact-entry comparison. Never convert a draft into a submit.
    // Follow the actual preceding type across reads, even when a new binding has been issued.
    static String pendingAddress(List<LoopStore.Call> calls, JsonNode args) {
        if (!"hotkey".equals(args.path("action").asText())) return null;
        try {
            int[] keys = KeyboardChord.parse(args.path("text").asText());
            if (keys[keys.length-1] != 0x0d) return null;
        } catch (IllegalArgumentException invalid) { return null; }
        JsonNode current = LoopCoordinator.activeUiaData(calls);
        if (current != null && focusedDocument(current)) return null;
        for (var call : calls.reversed()) {
            if ("uia_snapshot".equals(call.code()) || "window_vision_read".equals(call.code())) continue;
            if (call.result() != null && call.result().path("effectOccurred").isBoolean()
                    && !call.result().path("effectOccurred").asBoolean()) continue;
            if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(call.code()) || call.arguments()==null
                    || !"type".equals(call.arguments().path("action").asText()) || !delivered(call)) return null;
            var before = boundWindow(call, calls);
            if (before != null && (focusedDocument(before) || current != null
                    && !before.path("app").asText().equalsIgnoreCase(current.path("app").asText()))) return null;
            return addressToken(call.arguments().path("text").asText(""));
        }
        return null;
    }

    private static boolean focusedDocument(JsonNode observation) {
        boolean document = false;
        for (JsonNode ref : observation.path("refs")) {
            if (!ref.path("f").asBoolean(false)) continue;
            if (Set.of("edit","combo").contains(ref.path("k").asText())) return false;
            if ("document".equals(ref.path("k").asText())) document = true;
        }
        return document;
    }

    static JsonNode boundWindow(LoopStore.Call input, List<LoopStore.Call> calls) {
        for (var c : calls.reversed()) {
            if (c.ordinal() >= input.ordinal() || !"uia_snapshot".equals(c.code()) || c.result() == null
                    || !"verified".equals(c.result().path("status").asText())) continue;
            var data = c.result().path("data");
            if (input.arguments().path("binding_id").asText("-").equals(data.path("bindingId").asText())
                    && input.arguments().path("snapshot_id").asText("-").equals(data.path("snapshotId").asText())) return data;
        }
        return null;
    }

    /** Only real deliveries can start a new address wait or clear repeated refusals.
     * In particular a verified observation and a cancelled batch tail cannot. */
    static boolean deliveredStep(LoopStore.Call c) {
        var r=c.result();
        if (c.request()==null || !"FINAL".equals(c.state()) || r==null || r.path("stop").asBoolean()
                || r.path("effectOccurred").isBoolean() && !r.path("effectOccurred").booleanValue()
                || !Set.of("unknown","verified").contains(r.path("status").asText())) return false;
        return switch(c.code()) {
            case "open_application" -> delivered(c) || "verified".equals(r.path("status").textValue())
                    && r.path("effectOccurred").asBoolean() && r.at("/data/windowVerified").asBoolean();
            case ToolCatalog.WINDOW_INPUT_ACTION, "browser_open_in", "focus_window", "uia_invoke", "surface_pointer" ->
                    delivered(c);
            default -> false;
        };
    }

    static boolean delivered(LoopStore.Call c) {
        if (c.result() == null || c.result().path("stop").asBoolean()) return false;
        return "SENT_UNVERIFIED".equals(c.result().path("code").asText())
                || "verified".equals(c.result().path("status").asText())
                && "VERIFIED".equals(c.result().at("/data/status").asText());
    }

    static final String LINK_ASK = "BROWSER_LINK_CONFIRMATION_REQUIRED";
    static final String LINK_DENIED = "BROWSER_LINK_OUT_OF_SCOPE";
    static boolean strictOwnerScope(String input) { return WebReadback.locked(input); }

    static boolean isLink(JsonNode args, JsonNode observed) {
        if (!webClick(args,observed) || args.hasNonNull("x") || args.hasNonNull("y")
                || args.hasNonNull("x2") || args.hasNonNull("y2")) return false;
        boolean matched = false;
        for (var ref : observed.path("refs")) {
            if (!args.path("ref").asText("-").equals(ref.path("r").asText())) continue;
            if (matched || !"link".equals(ref.path("k").asText())) return false;
            matched = true;
        }
        return matched;
    }

    // Model intent can narrow a decision or require a handoff. It cannot supply an address or authorize a transition.
    static String linkPolicy(String owner, JsonNode args, JsonNode observation) {
        if (!isLink(args,observation)) return null;
        String kind = args.path("link_kind").asText("");
        if ("SENSITIVE".equals(kind)) return "SENSITIVE";
        if ("RESTRICTED".equals(kind) || strictOwnerScope(owner)) return "HOST_ONLY";
        return "PUBLIC_READING".equals(kind) ? "PUBLIC_READING" : "UNKNOWN";
    }

    // The signed launch arguments do not include the original classification. Read the exact persisted
    // assistant call, never tool content. No evidence, duplicate entries and mixed site kinds cannot broaden scope.
    static boolean restrictLaunchedSite(LoopStore.Call launch, List<NativeMessage> messages) {
        int matches = 0;
        for (var message : messages) {
            if (!"assistant".equals(message.role())) continue;
            for (var proposal : message.toolCalls()) {
                if (!launch.id().equals(proposal.id())) continue;
                if (!"browser_open_in".equals(proposal.name())
                        || !"UIA_LINK".equals(proposal.arguments().path("site_kind").asText())
                            && !launch.arguments().path("url").asText("-").equals(proposal.arguments().path("url").asText())
                        || !Set.of("KNOWN_PUBLIC","GOVERNMENT","UIA_LINK").contains(proposal.arguments().path("site_kind").asText())) return true;
                matches++;
            }
        }
        return matches != 1;
    }

    static String linkPolicy(String owner, List<LoopStore.Call> calls, LoopStore.Call current, JsonNode observation) {
        String policy = linkPolicy(owner,current.arguments(),observation);
        if (!"PUBLIC_READING".equals(policy)) return policy;
        // Only the current Agent observation after a verified query allows search-wrapper parsing.
        // Do not give a web page that authority merely because it contains a q parameter.
        if (WebReadback.readable(observation)) {
            for(var c:calls.reversed()) {
                if(c.ordinal()>=current.ordinal())continue;
                if(NativeFeedback.verifiedRead(c) && c.result().path("data").path("bindingId").equals(observation.path("bindingId"))
                        && c.result().path("data").path("snapshotId").equals(observation.path("snapshotId"))
                        && c.result().path("queryPage").asBoolean(false)) return "SEARCH_RESULT";
                break;
            }
            return policy;
        }
        // Legacy hash-only receipts cannot authenticate the boundary between route and source.
        if (WebReadback.source(owner)!=null) return "HOST_ONLY";
        for (var c : calls.reversed()) {
            if (c.ordinal() >= current.ordinal() || !"browser_open_in".equals(c.code()) || !delivered(c)) continue;
            var launch = navigation(c,calls);
            if (launch == null || !launch.app().equalsIgnoreCase(observation.path("app").asText())) continue;
            if (launch.digest() != null && launch.digest().equals(observation.path("pageHostHash").textValue())
                    && c.result().path("browserHostOnly").asBoolean(true)) return "HOST_ONLY";
        }
        return policy;
    }

    static boolean webClick(JsonNode args, JsonNode observed) {
        if (observed == null || args == null || !"click".equals(args.path("action").asText())
                || !"OK".equals(observed.path("status").asText())
                || !LargePayloadProtocol.validSha256(observed.path("pageHostHash").textValue())
                || !args.path("binding_id").asText("-").equals(observed.path("bindingId").asText())
                || !args.path("snapshot_id").asText("-").equals(observed.path("snapshotId").asText())) return false;
        // A bare app identity or page digest without the bound control is not a click observation.
        for (var ref : observed.path("refs"))
            if (args.path("ref").asText("-").equals(ref.path("r").asText())) return true;
        return false;
    }

    static String clickHost(List<LoopStore.Call> calls, LoopStore.Call call, JsonNode observed) {
        // A later observation must never rebind an earlier permit on reconciliation.
        var earlier=calls.stream().filter(c -> c.ordinal() < call.ordinal()).toList();
        var returning=BrowserReturn.pending(earlier);
        if (returning.active())
            return returning.permits(call.id(),call.code(),call.arguments()) ? returning.pin(observed) : null;
        String pinned = expectedHost(earlier,observed);
        if (pinned != null || !webClick(call.arguments(),observed)) return pinned;
        return observed.path("pageHostHash").textValue();
    }

    /** Only a matched Agent readback for this permit can change the host. Keep just the digest in model history. */
    static boolean projectLinkEvidence(JsonNode result, JsonNode dispatched) {
        if (!result.path("data").has("linkTransition")) return true;
        var data = result.path("data");
        JsonNode link = data.path("linkTransition");
        if (!(result instanceof com.fasterxml.jackson.databind.node.ObjectNode envelope)
                || !(data instanceof com.fasterxml.jackson.databind.node.ObjectNode receipt)
                || !BrowserLinkPolicy.publicScope(dispatched.path("link_policy").asText())
                || !"PUBLIC_READING".equals(dispatched.path("link_kind").asText())
                || !"DRIVE".equals(dispatched.path("execution_mode").asText())
                || !dispatched.path("permit_id").asText().matches("inp_[0-9a-f]{32}")
                || !"click".equals(dispatched.path("action").asText()) || dispatched.hasNonNull("x")
                || dispatched.hasNonNull("y") || dispatched.hasNonNull("x2") || dispatched.hasNonNull("y2")
                || !dispatched.path("binding_id").asText("-").equals(data.path("bindingId").asText())
                || !dispatched.path("snapshot_id").asText("-").equals(data.path("snapshotId").asText())
                || !dispatched.path("ref").asText("-").equals(data.path("ref").asText())
                || !ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION, data)
                || !BrowserLinkPolicy.transition(link)
                || !dispatched.path("expected_host_hash").asText("-").equals(BrowserDestination.hostDigest(link.path("from").textValue())))
            return false;
        String newHost = BrowserDestination.hostDigest(link.path("actual").textValue());
        if (newHost == null) return false;
        // The outer envelope retains the recomputed transition. Its raw host proof must not reach the model.
        envelope.set("data", receipt.deepCopy().without(List.of("linkTransition","transition")));
        envelope.put("matchedLinkHostHash",newHost);
        return true;
    }

    private record Navigation(String app, String selector, String digest) {}
    private static Navigation navigation(LoopStore.Call call, List<LoopStore.Call> calls) {
        if ("uia_snapshot".equals(call.code()) && call.result()!=null && "verified".equals(call.result().path("status").asText())
                && WebReadback.readable(call.result().path("data")) && call.result().path("checkedWebHost")
                        .equals(call.result().at("/data/pageHostHash"))) {
            String app=call.result().at("/data/app").asText();
            return new Navigation(app,call.arguments().path("app").asText(app),call.result().path("checkedWebHost").asText());
        }
        if (!delivered(call)) return null;
        if ("browser_open_in".equals(call.code())) {
            String app = LoopCoordinator.actedOn(call, calls);
            return new Navigation(app,app,BrowserDestination.hostDigest(URI.create(call.arguments().path("url").asText()).getHost()));
        }
        if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(call.code())) return null;
        String token = submittedToken(call.arguments());
        if (token == null && !"click".equals(call.arguments().path("action").asText())) return null;
        JsonNode data = boundWindow(call, calls);
        String selector = LoopCoordinator.actedOn(call, calls);
        String app = data == null ? "" : data.path("app").asText("");
        if (token == null) {
            if (!webClick(call.arguments(),data)) return null;
            var match = isLink(call.arguments(),data) ? call.result().path("matchedLinkHostHash").textValue() : null;
            String host = LargePayloadProtocol.validSha256(match) ? match : data.path("pageHostHash").textValue();
            return new Navigation(app,selector,host);
        }
        if (!BrowserDestination.open(addressUrl(token))) return null;
        return new Navigation(app,selector,BrowserDestination.hostDigest(URI.create(addressUrl(token)).getHost()));
    }

    static String expectedHost(List<LoopStore.Call> calls, JsonNode observed) {
        if (observed == null) return null;
        for (var c : calls.reversed()) {
            var launch = navigation(c, calls);
            if (launch != null && !launch.app().isBlank() && launch.app().equalsIgnoreCase(observed.path("app").asText()))
                return launch.digest();
        }
        return null;
    }

    /** A failed address check and its cancelled siblings did not navigate. Preserve the
     * original action through retries, but never step past another observation or action. */
    static LoopStore.Call precedingAction(List<LoopStore.Call> calls,LoopStore.Call read) {
        for(var c:calls.reversed()) {
            if(c.ordinal()>=read.ordinal()) continue;
            if(c.result()==null || !"FINAL".equals(c.state())) return null;
            if ("NOT_EXECUTED".equals(c.result().path("code").textValue())
                    || "cancelled".equals(c.result().path("status").textValue())
                    || "uia_snapshot".equals(c.code()) && UNREADABLE.equals(c.result().path("code").textValue()))
                continue;
            return deliveredStep(c) ? c : null;
        }
        return null;
    }

    static String checkReadback(List<LoopStore.Call> calls, LoopStore.Call read, JsonNode result) {
        // A pixel click is not an inspected link. It inherits the previous host pin and cannot
        // change it, even if the selector used for the picture differs from the first observation.
        var action=precedingAction(calls,read);
        if (action!=null && ToolCatalog.WINDOW_INPUT_ACTION.equals(action.code())
                && "click".equals(action.arguments().path("action").asText())) {
            var image=LoopCoordinator.boundImage(action,calls);
            if (image!=null) {
                var before=image.result().path("data");
                String pinned=expectedHost(calls.stream().filter(c->c.ordinal()<action.ordinal()).toList(),before);
                if (pinned!=null) {
                    var now=result.path("data");
                    if (!"verified".equals(result.path("status").asText()) || !"OK".equals(now.path("status").asText())
                            || !before.path("app").asText().equalsIgnoreCase(now.path("app").asText())
                            || !LargePayloadProtocol.validSha256(now.path("pageHostHash").textValue())) return UNREADABLE;
                    if (!pinned.equals(now.path("pageHostHash").textValue())) return REDIRECT;
                    org.slf4j.LoggerFactory.getLogger(OwnerWebLaunch.class)
                            .info("NEXA browser readback tool={} source=IMAGE_PIXELS matched=true",action.request());
                    return null;
                }
            }
        }
        for (int i = calls.size()-1; i>=0; i--) {
            var launch = calls.get(i);
            if (launch.ordinal() >= read.ordinal()) continue;
            Navigation requested = navigation(launch, calls);
            if (requested == null) continue;
            boolean first = action==launch;
            JsonNode data = result.path("data");
            boolean sameApp = !requested.app().isBlank() && requested.app().equalsIgnoreCase(data.path("app").asText());
            if (!first && !sameApp && !read.arguments().path("app").asText().equalsIgnoreCase(requested.selector())) continue;
            if (!sameApp || !"verified".equals(result.path("status").asText()) || !"OK".equals(data.path("status").asText())
                    || !data.hasNonNull("pageHostHash")) return UNREADABLE;
            String expected = requested.digest();
            if (expected == null || !expected.equals(data.path("pageHostHash").asText())) return REDIRECT;
            if (first) org.slf4j.LoggerFactory.getLogger(OwnerWebLaunch.class)
                    .info("NEXA browser readback tool={} matched=true", launch.request());
            return null;
        }
        return null;
    }

    private static boolean home(URI uri) {
        return uri.getRawAuthority().equalsIgnoreCase(uri.getHost())
                && (uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))
                && uri.getRawQuery()==null && uri.getRawFragment()==null;
    }

    // Token boundaries exclude URL fragments, email addresses, subdomains and extended paths/queries.
    private static boolean literal(String input, String text) {
        return Pattern.compile("(?:^|[\\s“\"'‘(\\[])"+Pattern.quote(text)
                +"(?=$|[\\s”\"'’)]|[.,!?;](?:\\s|$))").matcher(input).find();
    }

    private static boolean language(String input, String code) {
        if (!LANGUAGES.contains(code)) return false;
        Locale language = Locale.forLanguageTag(code);
        for (Locale display : List.of(Locale.forLanguageTag("vi"), Locale.ENGLISH, language)) {
            String name = language.getDisplayLanguage(display);
            if (!name.equalsIgnoreCase(code) && literal(input.toLowerCase(display), name.toLowerCase(display))) return true;
        }
        return false;
    }
    private static final Set<String> LANGUAGES = Set.of(Locale.getISOLanguages());

}

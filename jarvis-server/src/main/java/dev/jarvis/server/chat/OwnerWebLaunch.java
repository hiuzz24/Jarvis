package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.BrowserDestination;
import dev.jarvis.shared.protocol.KeyboardChord;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;

/** One command, never page text, memory, history or tool output. A name match cannot attest ownership of a domain. */
final class OwnerWebLaunch {
    private OwnerWebLaunch() {}
    static final String REFUSAL = "$.url:owner_address_required_use_visible_search_do_not_guess_another_domain";
    static final String REDIRECT = "BROWSER_DOMAIN_CHANGED";
    static final String UNREADABLE = "BROWSER_DOMAIN_UNVERIFIED";

    // An explicit destination takes priority. Never substitute a different suffix for one in the command.
    private static final Pattern ADDRESS = Pattern.compile(
            "(?i)https?://|(?<![\\p{L}0-9-])[a-z0-9-]{1,63}\\.[a-z]{2,63}(?![\\p{L}0-9-])");

    record Source(String name, String host, boolean inferred) {}
    static boolean endsWithCommand(List<NativeMessage> messages, String input) {
        if (messages.isEmpty() || input == null || input.isBlank()) return false;
        var last = messages.getLast();
        return "user".equals(last.role()) && last.toolCalls().isEmpty() && last.toolCallId() == null
                && input.strip().equals(last.content());
    }

    static Source source(String input, JsonNode args, boolean firstTurn) {
        String url = args.path("url").asText("");
        if (input == null || !BrowserDestination.open(url)) return null;
        URI address = URI.create(url);
        String host = address.getHost().toLowerCase(Locale.ROOT);
        if (literal(input, url)) return new Source(host, host, false);
        if (!home(address) || !address.getScheme().equals("https")) return null;
        if (literal(input.toLowerCase(Locale.ROOT), host)) return new Source(host, host, false);
        if (!firstTurn || ADDRESS.matcher(input).find() || !"KNOWN_PUBLIC".equals(args.path("site_kind").asText()) || host.contains("xn--")) return null;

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
        if (!BrowserDestination.open(url)) return null;
        // No inference after a tool observation. A schemeless path must itself be an exact Owner token.
        if (!url.equals(token) && literal(command, token)) {
            String host = URI.create(url).getHost().toLowerCase(Locale.ROOT);
            return new Source(host, host, false);
        }
        if (!url.equals(token) && !literal(command.toLowerCase(Locale.ROOT), token.toLowerCase(Locale.ROOT))) return null;
        return source(command, com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("url",url), false);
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

    private static JsonNode boundWindow(LoopStore.Call input, List<LoopStore.Call> calls) {
        for (var c : calls.reversed()) {
            if (c.ordinal() >= input.ordinal() || !"uia_snapshot".equals(c.code()) || c.result() == null
                    || !"verified".equals(c.result().path("status").asText())) continue;
            var data = c.result().path("data");
            if (input.arguments().path("binding_id").asText("-").equals(data.path("bindingId").asText())
                    && input.arguments().path("snapshot_id").asText("-").equals(data.path("snapshotId").asText())) return data;
        }
        return null;
    }

    private static boolean delivered(LoopStore.Call c) {
        if (c.result() == null || c.result().path("stop").asBoolean()) return false;
        return "SENT_UNVERIFIED".equals(c.result().path("code").asText())
                || "verified".equals(c.result().path("status").asText())
                && "VERIFIED".equals(c.result().at("/data/status").asText());
    }

    private record Navigation(String app, String selector, String host) {}
    private static Navigation navigation(LoopStore.Call call, List<LoopStore.Call> calls) {
        if (!delivered(call)) return null;
        if ("browser_open_in".equals(call.code())) {
            String app = LoopCoordinator.actedOn(call, calls);
            return new Navigation(app,app,URI.create(call.arguments().path("url").asText()).getHost());
        }
        if (!ToolCatalog.WINDOW_INPUT_ACTION.equals(call.code())) return null;
        String token = submittedToken(call.arguments());
        if (token == null || !BrowserDestination.open(addressUrl(token))) return null;
        JsonNode data = boundWindow(call, calls);
        String selector = LoopCoordinator.actedOn(call, calls);
        String app = data == null ? "" : data.path("app").asText("");
        return new Navigation(app,selector,URI.create(addressUrl(token)).getHost());
    }

    static String expectedHost(List<LoopStore.Call> calls, JsonNode observed) {
        if (observed == null) return null;
        for (var c : calls.reversed()) {
            var launch = navigation(c, calls);
            if (launch != null && !launch.app().isBlank() && launch.app().equalsIgnoreCase(observed.path("app").asText()))
                return BrowserDestination.hostDigest(launch.host());
        }
        return null;
    }

    static String checkReadback(List<LoopStore.Call> calls, LoopStore.Call read, JsonNode result) {
        for (int i = calls.size()-1; i>=0; i--) {
            var launch = calls.get(i);
            if (launch.ordinal() >= read.ordinal()) continue;
            Navigation requested = navigation(launch, calls);
            if (requested == null) continue;
            boolean first = read.ordinal()==launch.ordinal()+1;
            JsonNode data = result.path("data");
            boolean sameApp = !requested.app().isBlank() && requested.app().equalsIgnoreCase(data.path("app").asText());
            if (!first && !sameApp && !read.arguments().path("app").asText().equalsIgnoreCase(requested.selector())) continue;
            if (!sameApp || !"verified".equals(result.path("status").asText()) || !"OK".equals(data.path("status").asText())
                    || !data.hasNonNull("pageHostHash")) return UNREADABLE;
            String expected = BrowserDestination.hostDigest(requested.host());
            if (expected == null || !expected.equals(data.path("pageHostHash").asText())) return REDIRECT;
            if (first) org.slf4j.LoggerFactory.getLogger(OwnerWebLaunch.class)
                    .info("NEXA browser readback tool={} host={} matched=true", launch.request(), requested.host());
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

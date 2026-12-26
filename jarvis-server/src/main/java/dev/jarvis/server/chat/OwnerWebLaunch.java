package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jarvis.shared.protocol.BrowserDestination;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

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
        String suffix = suffix(host);
        if (suffix == null || host.equals(suffix)) return null;
        String[] labels = host.substring(0,host.length()-1-suffix.length()).split("\\.");
        if (labels.length > 2 || !labels[labels.length-1].equalsIgnoreCase(name)) return null;
        if (labels.length == 2 && !"www".equals(labels[0]) && !language(input,labels[0])) return null;
        return new Source(name, host, true);
    }

    static String expectedHost(List<LoopStore.Call> calls, JsonNode observed) {
        if (observed == null) return null;
        for (var c : calls.reversed()) {
            if ("browser_open_in".equals(c.code()) && c.result()!=null
                    && "SENT_UNVERIFIED".equals(c.result().path("code").asText())
                    && LoopCoordinator.actedOn(c, calls).equalsIgnoreCase(observed.path("app").asText()))
                return BrowserDestination.hostDigest(URI.create(c.arguments().path("url").asText()).getHost());
        }
        return null;
    }

    static String checkReadback(List<LoopStore.Call> calls, LoopStore.Call read, JsonNode result) {
        for (int i = calls.size()-1; i>=0; i--) {
            var launch = calls.get(i);
            if (launch.ordinal() >= read.ordinal() || !"browser_open_in".equals(launch.code())
                    || launch.result()==null || !"SENT_UNVERIFIED".equals(launch.result().path("code").asText())) continue;
            String app = LoopCoordinator.actedOn(launch, calls);
            boolean first = read.ordinal()==launch.ordinal()+1;
            JsonNode data = result.path("data");
            boolean sameApp = app.equalsIgnoreCase(data.path("app").asText());
            if (!first && !sameApp && !app.equalsIgnoreCase(read.arguments().path("app").asText())) continue;
            if (!sameApp || !"verified".equals(result.path("status").asText()) || !"OK".equals(data.path("status").asText())
                    || !data.hasNonNull("pageHostHash")) return UNREADABLE;
            String requested = URI.create(launch.arguments().path("url").asText()).getHost();
            String expected = BrowserDestination.hostDigest(requested);
            if (expected == null || !expected.equals(data.path("pageHostHash").asText())) return REDIRECT;
            if (first) org.slf4j.LoggerFactory.getLogger(OwnerWebLaunch.class)
                    .info("NEXA browser readback tool={} host={} matched=true", launch.request(), requested);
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

    // Use the installed JDK's Public Suffix List, including private suffixes. Unknown lists/TLDs fail closed.
    static String suffix(String host) {
        String[] words = host.split("\\.");
        if (words.length < 2) return null;
        String tld = words[words.length-1];
        try (var list = new ZipFile(Path.of(System.getProperty("java.home"),"lib","security","public_suffix_list.dat").toFile())) {
            var entry = list.getEntry(tld);
            if (entry == null) return null;
            Set<String> rules = new HashSet<>();
            try (var reader = new BufferedReader(new InputStreamReader(list.getInputStream(entry), StandardCharsets.UTF_8))) {
                for (String line; (line=reader.readLine())!=null; ) if (line.length()>1) rules.add(line.substring(1));
            }
            String best = null, tail = "";
            for (int i=words.length-1;i>=0;i--) {
                String domain = words[i] + (tail.isEmpty() ? "" : "." + tail);
                if (rules.contains("!" + domain)) return tail;
                if (rules.contains(domain) || rules.contains("*." + tail)) best=domain;
                tail=domain;
            }
            return best;
        } catch (IOException | SecurityException unsupported) {
            return null;
        }
    }
}

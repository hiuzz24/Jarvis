package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.BrowserDestination;
import org.springframework.web.util.UriComponentsBuilder;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Explicit grammar. Only split a connector when followed by another recognized action. */
final class TaskIntent {
    private static final String BROWSERS = "(brave|(?:microsoft )?edge|(?:google )?chrome|(?:mozilla )?firefox)";
    private static final Pattern SITE_BROWSER = Pattern.compile("(?:mo|vao|truy cap) (youtube|github|facebook|https://\\S+) (?:bang|o|tren|trong) " + BROWSERS);
    private static final Pattern BROWSER_SITE = Pattern.compile("mo " + BROWSERS + "(?:,| roi| o| tren| trong|(?= vao)) *(?:vao |mo |truy cap )?(youtube|github|facebook|https://\\S+)");
    private static final Pattern CONNECTOR = Pattern.compile("(?iu)(?:,\\s*|\\s+(?:và|va|rồi|roi|sau đó|sau do)\\s+)"
            + "(?=(?:mở|mo|vào|vao|truy cập|truy cap|tìm|tim|tra|kiểm tra|kiem tra|chỉnh|đặt|phát|phat|bật|bat|tạo|tóm tắt|xem|đừng|không)(?:\\s|$))");
    private static final Pattern SEARCH = Pattern.compile("(?iu)^(?:tìm(?: kiếm)?|tim(?: kiem)?|tra) (.+)$");
    private static final Pattern YOUTUBE_ACCESS = Pattern.compile("(?iu)^truy (?:cập|cap) (.+)$");
    private static final Pattern VIDEO = Pattern.compile("(?:tim|phat|bat|xem) (?:mot |1 )?video(?: (.*))?");
    private TaskIntent() {}

    static Plan parse(String input) {
        String text = AdvancedIntents.command(input);
        String plain = plain(text);
        if (input.strip().endsWith("?")) return null;
        if (plain.matches("(?:kiem tra|xem) (?:ram va cpu|cpu va ram)"))
            return new Plan(List.of(action("get_system_metrics", Map.of())), false);
        String media = switch (plain) {
            case "dung video dang phat", "tam dung video", "dung video" -> "pause";
            case "tiep tuc phat video", "tiep tuc video" -> "resume";
            case "tat tieng video" -> "mute";
            case "bat tieng video" -> "unmute";
            case "phat video dau tien", "phat video dau tien trong ket qua tim kiem youtube" -> "play";
            default -> null;
        };
        if (media != null) return new Plan(List.of(action("youtube_media", Map.of("action", media))), false);
        if (plain.matches("^(?:dung|khong|tai sao|huong dan|giai thich|cach|lam sao|hay giai thich)\\b.*"))
            return null;

        if (plain.matches("(?:mo|vao|truy cap) kenh .+")
                || plain.matches("tim video moi nhat cua kenh .+"))
            return new Plan(List.of(action("channel_unresolved", Map.of())), false);

        var navigation = navigation(text);
        if (navigation != null) return new Plan(List.of(navigation), false);

        String[] clauses = CONNECTOR.split(text);
        List<Step> steps = new ArrayList<>();
        boolean recognized = clauses.length > 1;
        for (int index = 0; index < clauses.length; index++) {
            String clause = clauses[index].strip();
            String normalized = plain(clause);
            var first = SITE_BROWSER.matcher(normalized);
            var second = BROWSER_SITE.matcher(normalized);
            if (first.matches()) {
                steps.add(browser(first.group(2), target(clause, first.group(1))));
                recognized = true;
                continue;
            }
            if (second.matches()) {
                steps.add(browser(second.group(1), target(clause, second.group(2))));
                recognized = true;
                continue;
            }
            var open = Pattern.compile("mo " + BROWSERS).matcher(normalized);
            if (open.matches() && index + 1 < clauses.length && plain(clauses[index+1]).matches("(?:vao|mo|truy cap) youtube")) {
                steps.add(browser(open.group(1), "https://www.youtube.com/"));
                index++;
                continue;
            }
            if (normalized.matches("(?:vao|mo|truy cap) youtube")) {
                steps.add(action("browser_open_url", Map.of("url", "https://www.youtube.com/")));
                continue;
            }
            if (normalized.equals("phat") && !steps.isEmpty() && steps.getLast().code().equals("youtube_find")) {
                steps.add(action("youtube_media", Map.of("action", "play")));
                continue;
            }
            var video = VIDEO.matcher(normalized);
            if (video.matches()) {
                var original = Pattern.compile("(?iu)^(?:tìm|tim|phát|phat|bật|bat|xem) (?:một |mot |1 )?video(?: (.*))?$").matcher(clause);
                String query = original.matches() ? original.group(1) : null;
                if (query != null) query = query.replaceFirst("(?iu)^(?:về|ve) ", "");
                if (query != null && plain(query).matches("(?:bat ky|tuy chon|ngau nhien)")) query = null;
                steps.add(action("youtube_find", query == null ? Map.of() : Map.of("query", query)));
                if (!normalized.startsWith("tim ")) steps.add(action("youtube_media", Map.of("action", "play")));
                recognized = true;
                continue;
            }
            if (normalized.startsWith("tim tai lieu ")) {
                String query = clause.split("\\s+", 4)[3];
                steps.add(action("browser_search_web", Map.of("query", query, "searchEngine", "google")));
                recognized = true;
                continue;
            }
            var search = SEARCH.matcher(clause);
            boolean youtubeContext = !steps.isEmpty() && steps.getLast().args() != null
                    && "https://www.youtube.com/".equals(steps.getLast().args().path("url").asText());
            if (search.matches() && (youtubeContext || plain(search.group(1)).endsWith(" tren youtube"))) {
                String query = search.group(1).replaceFirst("(?iu) (?:trên|tren) youtube$", "");
                steps.add(action("youtube_find", Map.of("query", query)));
                recognized = true;
                continue;
            }
            var existing = AdvancedIntents.match(clause);
            if (existing != null && !existing.code().equals("open_application")) {
                steps.add(new Step(existing.code(), existing.arguments(), null));
            } else {
                String app = AdvancedIntents.applicationQuery(clause);
                if (app == null) return recognized && !steps.isEmpty() ? new Plan(List.of(), true) : null;
                if (normalized.matches(".*\\b(?:youtube|https://).*\\b(?:bang|tren|trong|o) .+"))
                    return new Plan(List.of(), true);
                steps.add(new Step("open_application", null, app));
            }
        }
        return recognized ? new Plan(List.copyOf(steps), false) : null;
    }

    private static Step navigation(String text) {
        String[] clauses = CONNECTOR.split(text, -1);
        if (clauses.length > 2) return null;
        if (clauses.length == 2) {
            String first = plain(clauses[0]);
            var siteBrowser = SITE_BROWSER.matcher(first);
            var browserSite = BROWSER_SITE.matcher(first);
            var browserOnly = Pattern.compile("mo " + BROWSERS).matcher(first);
            String browser = null;
            boolean youtube = first.matches("(?:mo|vao|truy cap) youtube");
            if (siteBrowser.matches() && siteBrowser.group(1).equals("youtube")) {
                browser = siteBrowser.group(2);
                youtube = true;
            } else if (browserSite.matches() && browserSite.group(2).equals("youtube")) {
                browser = browserSite.group(1);
                youtube = true;
            } else if (browserOnly.matches()) browser = browserOnly.group(1);
            return search(clauses[1], browser, youtube);
        }
        String plain = plain(text);
        if (plain.matches("(?:mo|vao|truy cap) (github|facebook)"))
            return browser("edge", BrowserDestination.site(plain.substring(plain.lastIndexOf(' ') + 1)));
        return search(text, null, false);
    }

    private static Step search(String text, String browser, boolean youtubeContext) {
        var search = SEARCH.matcher(text.strip());
        String query;
        if (search.matches()) {
            query = search.group(1);
        } else {
            var access = YOUTUBE_ACCESS.matcher(text.strip());
            if (!youtubeContext || !access.matches()) return null;
            query = access.group(1);
            if (plain(query).startsWith("kenh ")) return action("channel_unresolved", Map.of());
            // A bare name is a search query. Only accept text, never reinterpret an explicit address.
            if (!query.matches("[\\p{L}\\p{M}\\p{N}][\\p{L}\\p{M}\\p{N} -]*")) return null;
        }
        var site = Pattern.compile("(?iu)^(.+) (?:trên|tren|bằng|bang) (youtube|google)(?: (?:ở|o|trên|tren|bằng|bang) " + BROWSERS + ")?$").matcher(query);
        boolean youtube = youtubeContext;
        if (site.matches()) {
            query = site.group(1);
            youtube = site.group(2).equalsIgnoreCase("youtube");
            if (site.group(3) != null) browser = plain(site.group(3));
        } else if (!youtubeContext) return null;
        String intent = plain(query);
        if (intent.matches(".*\\b(?:so sanh|phan tich|moi nhat|dau tien|doc tieu de)\\b.*")
                || intent.matches("^(?:\\d+|mot|hai|ba|bon|nam) video\\b.*")) return null;
        if (query.length() > 150) return null;
        String url = UriComponentsBuilder.fromUriString(youtube
                        ? "https://www.youtube.com/results" : "https://www.google.com/search")
                .queryParam(youtube ? "search_query" : "q", "{query}")
                .encode().buildAndExpand(query).toUriString();
        return BrowserDestination.navigation(url) ? browser(browser == null ? "edge" : browser, url) : null;
    }

    private static String target(String clause, String value) {
        String site = BrowserDestination.site(value);
        if (site != null) return site;
        var url = Pattern.compile("https://\\S+").matcher(clause);
        return url.find() ? url.group() : value;
    }

    private static Step browser(String browser, String url) {
        return action("browser_open_in", Map.of("browser", browser.substring(browser.lastIndexOf(' ') + 1), "url", url));
    }

    private static Step action(String code, Map<String, String> arguments) {
        var object = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        arguments.forEach(object::put);
        return new Step(code, object, null);
    }

    static String plain(String value) {
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd');
    }

    record Step(String code, com.fasterxml.jackson.databind.JsonNode args, String appQuery) {}
    static Plan cloudPlan(String input, String response) {
        var invalid = new Plan(List.of(), true, false);
        if (response == null || response.length() > 2000) return invalid;
        try {
            var json = dev.jarvis.shared.protocol.AgentProtocol.mapper().readTree(response);
            var proposed = json.path("steps");
            if (!json.isObject() || json.size() != 1 || !proposed.isArray() || proposed.isEmpty() || proposed.size() > 5)
                return invalid;
            String remaining = AdvancedIntents.command(input);
            List<Step> steps = new ArrayList<>();
            for (var value : proposed) {
                if (!value.isTextual()) return invalid;
                String clause = value.textValue().strip();
                if (clause.isEmpty() || !remaining.startsWith(clause)) return invalid;
                remaining = remaining.substring(clause.length()).replaceFirst("(?iu)^(?:\\s*,\\s*|\\s+(?:và|va|rồi|roi|sau đó|sau do)\\s+)", "");
                // Accept only exact deterministic actions for model-assisted segmentation.
                var exact = AdvancedIntents.match(clause);
                if (exact == null) return invalid;
                steps.add(new Step(exact.code(), exact.arguments(), null));
            }
            return remaining.isBlank() ? new Plan(List.copyOf(steps), false, false) : invalid;
        } catch (java.io.IOException invalidJson) {
            return invalid;
        }
    }

    record Plan(List<Step> steps, boolean clarify, boolean deterministic) {
        Plan(List<Step> steps, boolean clarify) { this(steps, clarify, true); }
    }
}

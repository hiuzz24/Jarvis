package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class YouTubeIntent {
    private static final String BROWSER = "(brave|edge|chrome|firefox)";
    private static final Pattern PREFIX = Pattern.compile(
            "(?iu)^m(?:ở|o) (?:youtube(?: (?:ở|o|bằng|bang|trên|tren) " + BROWSER + ")?|" + BROWSER
            + "(?:, ?| (?:rồi|roi) | )v(?:ào|ao) youtube)"
            + "(?:, ?| (?:và|va|rồi|roi) | (?=(?:tìm|tim)(?: kiếm| kiem)? ))");
    private static final Pattern SUFFIX_BROWSER = Pattern.compile("(?iu) (?:ở|o|bằng|bang|trên|tren) " + BROWSER + "$");
    private static final String CHANNEL = "(?:kênh|kenh)";
    private static final String VIDEO = "(?:video|clip)";
    private static final String SEARCH = "(?:tìm(?: kiếm)?|tim(?: kiem)?)";
    private static final String OPEN = "(?:mở|mo|vào|vao|truy cập|truy cap)";
    private static final String VIDEO_ACTION = "(?:mở|mo|bật|bat|phát|phat)";
    private static final Pattern OPEN_CHANNEL = Pattern.compile("(?iu)(?:, ?| (?:rồi|roi|và|va) )"
            + OPEN + " " + CHANNEL + "(?: (?:đó|do))?$");
    private static final Pattern SELECT = Pattern.compile("(?iu)(?:, ?| (?:và|va|rồi|roi|sau đó|sau do) )"
            + VIDEO_ACTION + " (?:một |mot |1 )?" + VIDEO + " (.+)$");
    private static final Pattern SOURCE = Pattern.compile("(?iu)^" + SEARCH + " " + VIDEO
            + " (.+?) (?:(?:của|cua|thuộc|thuoc) (?:" + CHANNEL + " )?|(?:trong|trên|tren) " + CHANNEL + " )(.+)$");
    private static final Pattern CHANNEL_SEARCH = Pattern.compile("(?iu)^(" + SEARCH + "|" + OPEN + ") " + CHANNEL + " (.+)$");
    private static final Pattern CHANNEL_TOPIC = Pattern.compile("(?iu)^(.+?) (?:" + OPEN + "|" + SEARCH + ") " + VIDEO + " (.+)$");
    private static final Pattern VIDEO_REQUEST = Pattern.compile("(?iu)^(" + SEARCH + "|" + VIDEO_ACTION + ") (?:một |mot |1 )?" + VIDEO + " (.+)$");
    private static final Pattern TEXT_SEARCH = Pattern.compile("(?iu)^" + SEARCH
            + " (?!" + CHANNEL + "(?: |$)|" + VIDEO + "(?: |$))(.+)$");

    private YouTubeIntent() {}

    static TaskIntent.Plan parse(String text) {
        String plain = CommandLanguage.plain(text);
        if (plain.matches("mo youtube (?:va|roi) (?:bat|phat) (?:1|mot) video (?:tuy chon|bat ky)")
                || plain.matches("phat video dau tien(?: trong ket qua tim kiem youtube)?")) return null;
        String browser = "";
        var prefix = PREFIX.matcher(text);
        boolean youtubeContext = prefix.find();
        if (youtubeContext) {
            browser = prefix.group(1) == null ? prefix.group(2) : prefix.group(1);
            if (browser == null) browser = "";
            text = text.substring(prefix.end());
        }
        var suffix = SUFFIX_BROWSER.matcher(text);
        if (suffix.find()) {
            browser = suffix.group(1);
            text = text.substring(0, suffix.start());
        }
        browser = browser.toLowerCase(Locale.ROOT);
        if (CommandLanguage.nonExecutable(text)) return null;
        String selection = "";
        var channelOpen = OPEN_CHANNEL.matcher(text);
        if (channelOpen.find()) {
            selection = "channel";
            text = text.substring(0, channelOpen.start());
        }
        var select = SELECT.matcher(text);
        if (select.find()) {
            selection = selector(select.group(1));
            if (selection.isEmpty()) return clarify();
            text = text.substring(0, select.start());
        }
        if (!browser.isEmpty()) {
            var topicOf = Pattern.compile("(?iu)^" + SEARCH + " (?!video )(.+?) (?:của|cua) (?:" + CHANNEL + " )?(.+)$").matcher(text);
            if (topicOf.matches()) return plan(topicOf.group(2), topicOf.group(1), selection, browser, "relevance");
        }
        var from = SOURCE.matcher(text);
        if (from.matches() && !CommandLanguage.plain(from.group(2)).equals("youtube")) {
            String order = switch (CommandLanguage.plain(from.group(1))) {
                case "moi nhat" -> "latest";
                case "cu nhat" -> "oldest";
                default -> "relevance";
            };
            return plan(from.group(2), order.equals("relevance") ? from.group(1) : "", selection, browser, order);
        }
        var channel = CHANNEL_SEARCH.matcher(text);
        if (channel.matches()) {
            String target = channel.group(2);
            var withTopic = CHANNEL_TOPIC.matcher(target);
            if (withTopic.matches()) return plan(withTopic.group(1), withTopic.group(2), "single", browser, "relevance");
            if (!selection.isEmpty() && !selection.equals("channel")) {
                // Keep an undelimited name/topic intact until the public channel identity provides the boundary.
                return plan(target, "", selection, browser, "relevance");
            }
            String choice = selection.equals("channel") || !CommandLanguage.plain(channel.group(1)).startsWith("tim")
                    ? "channel" : "";
            if (reference(target)) {
                return choice.isEmpty() ? plan("@context", "", "", browser, "relevance")
                        : plan("", "", "channel", browser, "relevance");
            }
            return plan(target, "", choice, browser, "relevance");
        }
        var search = TEXT_SEARCH.matcher(text);
        if (youtubeContext && !selection.isEmpty() && search.matches()) {
            return plan("", search.group(1), selection, browser, "relevance");
        }
        var video = VIDEO_REQUEST.matcher(text);
        if (!video.matches()) return selection.isEmpty() ? null : clarify();
        String value = video.group(2);
        if (CommandLanguage.plain(value).matches("(?:.* )?(?:do|nay|vua tim)")) {
            var member = Pattern.compile("(?iu)^(.+?) (?:của|cua|thuộc|thuoc) " + CHANNEL + " (?:đó|do|này|nay|vừa tìm|vua tim)$").matcher(value);
            if (member.matches() && selector(member.group(1)).isEmpty()) {
                String memberSelection = selector(member.group(1));
                return plan("@context", memberSelection.isEmpty() ? member.group(1) : "", memberSelection,
                        browser, "relevance");
            }
        }
        boolean open = !CommandLanguage.plain(video.group(1)).startsWith("tim");
        String choice = selector(value);
        if (open && !choice.isEmpty()) return plan("", "", choice, browser, "relevance");
        if (open && CommandLanguage.plain(value).matches(".*\\b(?:dau tien|thu hai|thu ba|moi nhat|cu nhat|vua tim)\\b.*")) return clarify();
        if (open) {
            var titled = Pattern.compile("(?iu)^(?:có tiêu đề|tựa đề|tên|tiêu đề) (.+)$").matcher(value);
            if (titled.matches()) return plan("", "", "title:" + titled.group(1), browser, "relevance");
            return plan("", value, "single", browser, "relevance");
        }
        if (CommandLanguage.plain(value).matches("(?:moi|cu) nhat(?: cua kenh (?:nay|do))?")) {
            return plan("@context", "", "", browser, CommandLanguage.plain(value).startsWith("moi") ? "latest" : "oldest");
        }
        if (selection.isEmpty()) return null; // Keep managed find/play and simple URL-search routes.
        return plan("", value, selection, browser, "relevance");
    }

    private static String selector(String original) {
        return switch (CommandLanguage.plain(original).replaceFirst(" cua kenh (?:nay|do|vua tim)$", "")) {
            case "dau tien", "thu nhat", "so 1" -> "1";
            case "thu hai", "so 2" -> "2";
            case "thu ba", "so 3" -> "3";
            case "do", "vua tim" -> "single";
            case "bat ky", "nao cung duoc", "1 bat ky", "mot bat ky" -> "any";
            case "ngau nhien" -> "random";
            case "moi nhat" -> "latest";
            case "cu nhat" -> "oldest";
            default -> "";
        };
    }

    private static boolean reference(String text) {
        return CommandLanguage.plain(text).matches("do|nay|vua tim");
    }

    private static TaskIntent.Plan plan(String channel, String query, String selection, String browser, String order) {
        var steps = new ArrayList<TaskIntent.Step>();
        var args = JsonNodeFactory.instance.objectNode();
        if (!channel.isBlank()) {
            if (reference(channel) || channel.equals("@context")) args.put("_reference", "channel");
            else if (valid(channel)) args.put("channel", channel.strip());
            else return clarify();
        }
        if (!query.isBlank()) {
            String topic = query.replaceAll("(?iu)\\bgarry\\s*mod\\b", "Garry's Mod").strip();
            if (!valid(topic)) return clarify();
            args.put("query", topic);
        }
        if (!args.isEmpty()) {
            args.put("order", order);
            if (!browser.isEmpty()) args.put("_browser", browser);
            steps.add(new TaskIntent.Step("youtube_entities", args, null));
        }
        if (!selection.isEmpty()) {
            var navigation = JsonNodeFactory.instance.objectNode().put("browser", browser.isEmpty() ? "edge" : browser)
                    .put("url", "https://www.youtube.com/").put("_select", selection);
            if (browser.isEmpty()) navigation.put("_inheritBrowser", true);
            steps.add(new TaskIntent.Step("browser_open_in", navigation, null));
        }
        return steps.isEmpty() ? clarify() : new TaskIntent.Plan(List.copyOf(steps), false);
    }

    private static boolean valid(String text) {
        return text.length() <= 100 && text.matches("[\\p{L}\\p{N}\\p{M}@ ._+&'’()-]+");
    }

    private static TaskIntent.Plan clarify() { return new TaskIntent.Plan(List.of(), true); }
}

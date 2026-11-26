package dev.jarvis.server.chat;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CommandCorpusTest {
    @Test
    void evaluateVietnameseCommands() throws Exception {
        int total = 0, intents = 0, exact = 0, unsafe = 0, missed = 0;
        var failures = new ArrayList<String>();
        long nanos = 0;
        for (String row : Files.readAllLines(Path.of("../tests/command-intelligence/vi-v1.tsv"))) {
            if (row.isBlank() || row.startsWith("#")) continue;
            String[] fields = row.split("\\|");
            for (int i = 1; i < fields.length; i++) {
                String input = fields[i];
                long start = System.nanoTime();
                String actual = route(input);
                nanos += System.nanoTime() - start;
                String expected = fields[0];
                total++;
                if (kind(expected).equals(kind(actual))) intents++;
                if (expected.equals(actual)) {
                    exact++;
                } else {
                    if (!action(expected) && action(actual)) unsafe++;
                    if (action(expected) && !action(actual)) missed++;
                    failures.add(input + " => " + actual + " (expected " + expected + ")");
                }
            }
        }
        System.out.printf(java.util.Locale.ROOT,
                "corpus=%d intent=%d slotsAndPlan=%d unsafeCandidates=%d missed=%d meanUs=%.1f%n",
                total, intents, exact, unsafe, missed, nanos / (1000.0 * total));
        failures.forEach(System.out::println);
        assertTrue(total >= 150);
        if (!Boolean.getBoolean("command.corpus.reportOnly")) assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    private static boolean action(String result) {
        return !result.equals("none") && !result.equals("clarify");
    }

    private static String kind(String result) {
        return result.split(":", 2)[0];
    }

    private static String route(String input) {
        var task = TaskIntent.parse(input);
        if (task != null) {
            if (task.clarify() || task.steps().stream().anyMatch(step -> step.code().equals("channel_unresolved"))) return "clarify";
            if (task.steps().size() == 1 && task.steps().getFirst().code().equals("browser_open_in")
                    && !task.steps().getFirst().args().has("_select")) {
                var args = task.steps().getFirst().args();
                URI uri = URI.create(args.path("url").asText());
                if (!"www.youtube.com".equals(uri.getHost())) {
                    return uri.toString().equals("https://github.com/") ? "browser_open_url:github" : "browser_open_in:other";
                }
                return "browser_open_in:" + args.path("browser").asText() + (uri.getRawQuery() == null ? ""
                        : "," + URLDecoder.decode(uri.getRawQuery().substring("search_query=".length()), StandardCharsets.UTF_8));
            }
            return "plan:" + String.join(",", task.steps().stream().map(TaskIntent.Step::code).toList());
        }
        var proposal = AdvancedIntents.match(input);
        if (proposal != null) {
            return proposal.code() + switch (proposal.code()) {
                case "set_system_volume" -> ":" + proposal.arguments().path("percent").asInt();
                case "adjust_system_volume" -> ":" + proposal.arguments().path("delta").asInt();
                case "set_system_mute" -> ":" + proposal.arguments().path("mode").asText();
                case "open_application" -> ":" + proposal.arguments().path("appKey").asText();
                case "get_disk_information" -> ":" + proposal.arguments().path("drive").asText();
                case "browser_open_url" -> proposal.arguments().path("url").asText().contains("youtube") ? ":youtube" : ":github";
                default -> "";
            };
        }
        if (AdvancedIntents.unresolvedAudioCommand(input) || AdvancedIntents.clarification(input)
                || AdvancedIntents.websiteChoice(input)) return "clarify";
        String application = AdvancedIntents.applicationQuery(input);
        return application == null ? "none" : "app:" + application;
    }
}

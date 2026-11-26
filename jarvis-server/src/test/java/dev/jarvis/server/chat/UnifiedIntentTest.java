package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UnifiedIntentTest {
    @Test void parsesVietnameseCorpus() throws Exception {
        evaluate("vi-v2.tsv", 60, 1.0);
    }

    @Test void evaluatesIndependentHoldout() throws Exception {
        evaluate("vi-v2-holdout.tsv", 12, 1.0);
    }

    private void evaluate(String filename, int minimum, double requiredAccuracy) throws Exception {
        int cases = 0;
        long elapsed = 0;
        var failures = new ArrayList<String>();
        for (String line : Files.readAllLines(Path.of("../tests/command-intelligence", filename))) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] fields = line.split("\\|");
            for (int index = 1; index < fields.length; index++) {
                cases++;
                long start = System.nanoTime();
                String actual = route(fields[index]);
                elapsed += System.nanoTime() - start;
                if (fields[0].equals("none")) assertEquals("none", actual, fields[index]);
                if (!actual.equals(fields[0])) failures.add(fields[index] + " -> " + actual + ", expected " + fields[0]);
            }
        }
        System.out.printf(java.util.Locale.ROOT, "%s correct=%d/%d meanUs=%.1f%n", filename, cases - failures.size(),
                cases, elapsed / (1000.0 * cases));
        assertTrue(cases >= minimum);
        failures.forEach(System.out::println);
        assertTrue((cases - failures.size()) / (double) cases >= requiredAccuracy, String.join("\n", failures));
    }

    private String route(String input) {
        var plan = TaskIntent.parse(input);
        if (plan != null) {
            if (plan.clarify()) return "clarify";
            String route = String.join("+", plan.steps().stream().map(TaskIntent.Step::code).toList());
            return route.equals("get_process_memory") && plan.steps().getFirst().args().has("_reference") ? route + "+ref" : route;
        }
        var proposal = AdvancedIntents.match(input);
        if (proposal == null) return AdvancedIntents.applicationQuery(input) == null ? "none" : "application";
        var args = proposal.arguments();
        return proposal.code().equals("get_process_memory") ? proposal.code() + ":" + args.path("limit").asInt()
                + (args.has("name") ? "," + args.path("name").asText() : "") : proposal.code();
    }

    @Test void extractsChannelTopicAndOrdinalWithoutGuessingAnApplication() {
        String[] text = {"Mở YouTube ở Brave và tìm kênh Trực Tiếp Game mở video Garrymod.",
                 "Mở YouTube ở Brave và tìm kiếm kênh Trực Tiếp Game Garrymod và mở video đầu tiên."};
        for (int index = 0; index < text.length; index++) {
            var steps = TaskIntent.parse(text[index]).steps();
            assertEquals(index == 0 ? "Trực Tiếp Game" : "Trực Tiếp Game Garrymod",
                    steps.getFirst().args().path("channel").asText());
            if (index == 0) assertEquals("Garry's Mod", steps.getFirst().args().path("query").asText());
            else assertFalse(steps.getFirst().args().has("query"));
            assertEquals("brave", steps.getLast().args().path("browser").asText());
            assertEquals(index == 0 ? "single" : "1", steps.getLast().args().path("_select").asText());
        }
        assertNull(AdvancedIntents.applicationQuery("Mở video đầu tiên."));
    }

    @Test void rejectsWrongChannelDuplicateVideosAndUnverifiedSelections() throws Exception {
        var mapper = AgentProtocol.mapper();
        var evidence = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree("""
                {"status":"FOUND","provider":"YOUTUBE_BROWSER","order":"relevance","channels":[],
                 "channel":{"id":"UCc_gMV4N9vJtpy7GcMUHaVw","title":"Fixture","handle":null,
                            "url":"https://www.youtube.com/channel/UCc_gMV4N9vJtpy7GcMUHaVw"},"videos":[
                 {"id":"abcdefghijk","url":"https://www.youtube.com/watch?v=abcdefghijk","title":"One","channelId":"UCc_gMV4N9vJtpy7GcMUHaVw"},
                 {"id":"12345678901","url":"https://www.youtube.com/watch?v=12345678901","title":"Two","channelId":"UCc_gMV4N9vJtpy7GcMUHaVw"}]}
                """);
        evidence.put("sampledAt", Instant.now().toString());
        assertTrue(ToolCatalog.validOutput("youtube_entities", evidence));
        assertEquals("https://www.youtube.com/watch?v=12345678901", YouTubeSelection.resolve(evidence, "2"));
        assertNull(YouTubeSelection.resolve(evidence, "3"));
        assertNull(YouTubeSelection.resolve(evidence, "single"));
        var second = (com.fasterxml.jackson.databind.node.ObjectNode) evidence.path("videos").path(1);
        second.put("channelId", "UCaaaaaaaaaaaaaaaaaaaaaa");
        assertFalse(ToolCatalog.validOutput("youtube_entities", evidence));
        ((com.fasterxml.jackson.databind.node.ArrayNode) evidence.path("videos")).set(1, evidence.path("videos").path(0));
        assertFalse(ToolCatalog.validOutput("youtube_entities", evidence));
    }

    @Test void rejectsInvalidSampleAndDoesNotTreatUnknownBatteryAsNoBattery() throws Exception {
        var mapper = AgentProtocol.mapper();
        var battery = mapper.readTree("""
                {"available":false,"reason":"UNKNOWN","percent":null,"charging":null,"remainingSeconds":null}
                """);
        assertTrue(ToolCatalog.validOutput("get_battery_information", battery));
        assertFalse(IntelligenceAnswer.format("get_battery_information", battery).contains("không phát hiện pin"));
        var processes = mapper.readTree("""
                {"metric":"WORKING_SET","sampledAt":"2026-01-01T00:00:00Z","unreadableCount":0,
                 "processes":[{"pid":1,"name":"app.exe","bytes":-1}]}
                """);
        assertFalse(ToolCatalog.validOutput("get_process_memory", processes));
    }
}

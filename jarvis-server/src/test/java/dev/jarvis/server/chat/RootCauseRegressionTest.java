package dev.jarvis.server.chat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RootCauseRegressionTest {
    @Test void evaluateReportedMechanisms() throws Exception {
        evaluate("vi-v3.tsv");
    }

    @Test void evaluateUnseenPhrasing() throws Exception {
        evaluate("vi-v3-holdout.tsv");
    }

    private void evaluate(String filename) throws Exception {
        var failures = new ArrayList<String>();
        int total = 0, correct = 0, unsafe = 0, missed = 0;
        long nanos = 0;
        for (String line : Files.readAllLines(Path.of("../tests/command-intelligence", filename))) {
            if (line.isBlank() || line.startsWith("#")) continue;
            var fields = line.split("\\|");
            for (int index = 1; index < fields.length; index++) {
                long start = System.nanoTime();
                String result = route(fields[index]);
                nanos += System.nanoTime() - start;
                total++;
                if (fields[0].equals(result)) correct++;
                else {
                    failures.add(fields[index] + " -> " + result + " expected=" + fields[0]);
                    if (fields[0].equals("none") && !result.equals("none") && !result.equals("clarify")) unsafe++;
                    if (!fields[0].equals("none") && (result.equals("none") || result.equals("clarify"))) missed++;
                }
            }
        }
        System.out.printf(java.util.Locale.ROOT,
                "%s exact=%d/%d unsafeCandidates=%d missed=%d meanUs=%.1f%n",
                filename, correct, total, unsafe, missed, nanos / (1000.0 * total));
        failures.forEach(System.out::println);
        assertTrue(total >= 12);
        if (!Boolean.getBoolean("rootCause.reportOnly")) {
            assertEquals(0, unsafe, "No negated/question-only request may select an action");
            assertEquals(total, correct, String.join("\n", failures));
        }
    }

    private static String route(String input) {
        if (CommandLanguage.nonExecutable(input)) return "none";
        var plan = TaskIntent.parse(input);
        if (plan != null) {
            if (plan.clarify()) return "clarify";
            var first = plan.steps().getFirst();
            var last = plan.steps().getLast();
            if (first.code().equals("youtube_entities")) {
                String browser = first.args().path("_browser").asText("default");
                String selection = last.args() == null ? "" : last.args().path("_select").asText();
                if (selection.equals("any")) return "any:" + browser;
                if (selection.equals("1")) return "first:" + browser;
                return "entity:" + browser;
            }
            if (first.args() != null && first.args().has("_select")) return "select:" + first.args().path("_select").asText();
            return "plan:" + first.code();
        }
        var tool = AdvancedIntents.match(input);
        if (tool != null) return tool.code() + switch (tool.code()) {
            case "set_system_volume" -> ":" + tool.arguments().path("percent").asInt();
            case "get_process_memory" -> ":" + tool.arguments().path("limit").asInt();
            default -> "";
        };
        return AdvancedIntents.applicationQuery(input) == null ? "none" : "application";
    }
}

package dev.jarvis.server.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.LoggerFactory;

/** Inspection is side-effect free. Production logs contain IDs and grammar outcomes, never user text or slot values. */
record CommandDiagnosis(String normalized, TaskIntent.Plan task, AiProvider.Proposal action,
        List<String> rejectedCandidates, String route, String fallbackReason) {
    static CommandDiagnosis inspect(String input) {
        String normalized = CommandLanguage.command(input);
        var task = TaskIntent.parse(input);
        var action = AdvancedIntents.match(input);
        var rejected = new ArrayList<String>();
        if (CommandLanguage.nonExecutable(input)) rejected.add("ACTION_BLOCKED_BY_NEGATION_OR_QUESTION");
        String plain = CommandLanguage.plain(normalized);
        if (plain.matches(".*\\b(?:pin|battery|ram)\\b.*") && SystemIntent.match(plain) == null) {
            rejected.add("SYSTEM_READ_FAMILY_NO_FULL_MATCH");
        }
        if (plain.matches(".*\\b(?:youtube|video|kenh)\\b.*") && YouTubeIntent.parse(normalized) == null) {
            rejected.add("YOUTUBE_ENTITY_FAMILY_NO_FULL_MATCH");
        }
        String route = task != null ? task.clarify() ? "CLARIFY" : "TASK"
                : action != null ? "TOOL" : CommandLanguage.nonExecutable(input) ? "NO_ACTION" : "CHAT_OR_APPLICATION";
        String fallback = task != null && task.clarify() ? "STRUCTURED_PROPOSAL_REQUIRES_CONSENT"
                : task == null && action == null && !CommandLanguage.nonExecutable(input) ? "NO_DETERMINISTIC_MATCH" : "NONE";
        return new CommandDiagnosis(normalized, task, action, List.copyOf(rejected), route, fallback);
    }

    void log(UUID turn, boolean cloudConsent) {
        var tools = task == null ? action == null ? List.<String>of() : List.of(action.code())
                : task.steps().stream().map(TaskIntent.Step::code).toList();
        LoggerFactory.getLogger(CommandDiagnosis.class).info(
                "Turn {} route={} tools={} rejected={} fallback={} cloudConsent={} dispatch=false",
                turn, route, tools, rejectedCandidates, fallbackReason, cloudConsent);
    }
}

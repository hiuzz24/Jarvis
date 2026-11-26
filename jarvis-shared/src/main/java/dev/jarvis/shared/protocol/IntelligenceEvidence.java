package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Set;

final class IntelligenceEvidence {
    private IntelligenceEvidence() {}

    static boolean processes(JsonNode output) {
        if (output == null || !output.isObject() || output.size() != 4
                || !"WORKING_SET".equals(output.path("metric").asText())
                || !timestamp(output.path("sampledAt")) || !unsigned(output.path("unreadableCount"))) return false;
        var processes = output.path("processes");
        if (!processes.isArray() || processes.size() > 10) return false;
        var ids = new HashSet<Long>();
        long previous = Long.MAX_VALUE;
        for (var row : processes) {
            long pid = row.path("pid").asLong();
            var name = row.path("name");
            long bytes = row.path("bytes").asLong();
            if (!row.isObject() || row.size() != 3 || !unsigned(row.path("pid")) || pid == 0
                    || !ids.add(pid) || !text(name, 120) || name.asText().matches(".*[/\\\\:].*")
                    || !unsigned(row.path("bytes")) || bytes > previous) return false;
            previous = bytes;
        }
        return true;
    }

    static boolean youtube(JsonNode output) {
        if (output == null || !output.isObject() || output.size() != 7
                || !"YOUTUBE_BROWSER".equals(output.path("provider").asText()) || !timestamp(output.path("sampledAt"))) return false;
        var status = output.path("status").asText();
        var order = output.path("order").asText();
        if (!Set.of("FOUND", "NOT_FOUND", "AMBIGUOUS_CHANNEL", "UNSUPPORTED_ORDER").contains(status)
                || !Set.of("relevance", "latest", "oldest").contains(order)) return false;
        var channel = output.path("channel");
        var candidates = output.path("channels");
        if (!candidates.isArray() || candidates.size() > 5 || !channel.isObject()
                || !channel.isEmpty() && !channel(channel)) return false;
        var candidateIds = new HashSet<String>();
        for (var candidate : candidates) {
            if (!channel(candidate) || !candidateIds.add(candidate.path("id").asText())) return false;
        }
        var videos = output.path("videos");
        if (!videos.isArray() || videos.size() > 5) return false;
        var ids = new HashSet<String>();
        for (var video : videos) {
            String id = video.path("id").asText();
            var member = video.path("channelId");
            if (!video.isObject() || video.size() != 4 || !id.matches("[A-Za-z0-9_-]{11}") || !ids.add(id)
                    || !video.path("url").asText().equals("https://www.youtube.com/watch?v=" + id)
                    || !text(video.path("title"), 140)) return false;
            if (channel.isEmpty() ? !member.isNull() : !member.equals(channel.path("id"))) return false;
        }
        return switch (status) {
            case "FOUND" -> candidates.isEmpty() && (!channel.isEmpty() || !videos.isEmpty());
            case "AMBIGUOUS_CHANNEL" -> channel.isEmpty() && candidates.size() >= 2 && videos.isEmpty();
            case "NOT_FOUND" -> candidates.isEmpty() && videos.isEmpty();
            default -> candidates.isEmpty() && channel.isEmpty() && videos.isEmpty() && !order.equals("relevance");
        };
    }

    private static boolean channel(JsonNode channel) {
        String id = channel.path("id").asText();
        var handle = channel.path("handle");
        return channel.isObject() && channel.size() == 4 && id.matches("UC[A-Za-z0-9_-]{22}")
                && text(channel.path("title"), 140) && channel.path("url").asText().equals("https://www.youtube.com/channel/" + id)
                && (handle.isNull() || text(handle, 100) && handle.asText().matches("@[\\p{L}\\p{N}._-]+"));
    }

    static boolean system(String code, JsonNode output) {
        if (output.has("sampledAt") && !timestamp(output.path("sampledAt"))) return false;
        if ("get_battery_information".equals(code)) {
            var ac = output.path("acConnected");
            var percent = output.path("percent");
            var reason = output.path("reason");
            boolean available = output.path("available").asBoolean();
            return (!output.has("acConnected") || ac.isNull() || ac.isBoolean())
                    && (percent.isNull() || unsigned(percent) && percent.asLong() <= 100)
                    && (available ? reason.isNull()
                        : Set.of("UNKNOWN", "NO_BATTERY").contains(reason.asText()) && percent.isNull()
                            && output.path("charging").isNull() && output.path("remainingSeconds").isNull())
                    && (output.path("remainingSeconds").isNull() || unsigned(output.path("remainingSeconds")));
        }
        if (output.has("acConnected")) return false;
        long total = output.path("totalBytes").asLong();
        long available = output.path("availableBytes").asLong();
        long used = output.path("usedBytes").asLong();
        double percentage = output.path("usedPercent").asDouble(-1);
        double cpu = output.path("cpuPercent").asDouble(-1);
        return unsigned(output.path("totalBytes")) && total > 0 && unsigned(output.path("availableBytes"))
                && unsigned(output.path("usedBytes")) && available <= total && used == total - available
                && percentage >= 0 && percentage <= 100 && Math.abs(percentage - used * 100.0 / total) <= 0.051
                && cpu >= 0 && cpu <= 100;
    }

    private static boolean text(JsonNode value, int limit) {
        return value.isTextual() && !value.asText().isBlank() && value.asText().length() <= limit
                && value.asText().chars().noneMatch(Character::isISOControl) && !ToolCatalog.sensitive(value.asText());
    }

    private static boolean unsigned(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() >= 0;
    }

    private static boolean timestamp(JsonNode input) {
        if (!input.isTextual() || input.asText().length() > 40) return false;
        try {
            Instant.parse(input.asText());
            return true;
        } catch (DateTimeParseException malformed) {
            return false;
        }
    }
}

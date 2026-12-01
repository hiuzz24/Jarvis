package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class AgentTasksVerifiedTabTest {

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = AgentProtocol.mapper();

    @Test
    void resolvesVerifiedTabUrlFromPriorSucceededStepNeverFromModelArguments() {
        String tabA = UUID.randomUUID().toString();
        String tabB = UUID.randomUUID().toString();
        OffsetDateTime now = OffsetDateTime.now();

        var step0 = new AgentTasks.StepView(UUID.randomUUID(), 0, "browser_open_url",
                JSON.createObjectNode().put("url", "https://www.youtube.com/watch?v=abcdefghijk"),
                null, "SUCCEEDED", UUID.randomUUID(), "APPROVAL",
                JSON.createObjectNode().put("tabId", tabA).put("url", "https://www.youtube.com/watch?v=abcdefghijk"),
                null, now, now);
        var step1 = new AgentTasks.StepView(UUID.randomUUID(), 1, "browser_open_tab",
                JSON.createObjectNode().put("url", "https://example.com/"),
                step0.id(), "SUCCEEDED", UUID.randomUUID(), "APPROVAL",
                JSON.createObjectNode().put("tabId", tabB).put("url", "https://example.com/"),
                null, now, now);

        assertEquals("https://www.youtube.com/watch?v=abcdefghijk",
                AgentTasks.resolveVerifiedTabUrl(List.of(step0, step1),
                        JSON.createObjectNode().put("tabId", tabA), ignored -> null));

        assertEquals("https://example.com/",
                AgentTasks.resolveVerifiedTabUrl(List.of(step0, step1),
                        JSON.createObjectNode(), ignored -> "https://www.youtube.com/"));

        assertNull(AgentTasks.resolveVerifiedTabUrl(List.of(step0, step1),
                JSON.createObjectNode().put("tabId", UUID.randomUUID().toString())
                        .put("url", "https://www.youtube.com/"),
                ignored -> null));
    }

    @Test
    void returnsNullWhenTargetTabWasClosedInSameTask() {
        String tabId = UUID.randomUUID().toString();
        OffsetDateTime now = OffsetDateTime.now();

        var openStep = new AgentTasks.StepView(UUID.randomUUID(), 0, "browser_open_url",
                JSON.createObjectNode().put("url", "https://github.com/x/y"),
                null, "SUCCEEDED", UUID.randomUUID(), "APPROVAL",
                JSON.createObjectNode().put("tabId", tabId).put("url", "https://github.com/x/y"),
                null, now, now);
        var closeStep = new AgentTasks.StepView(UUID.randomUUID(), 1, "browser_close_tab",
                JSON.createObjectNode().put("tabId", tabId),
                openStep.id(), "SUCCEEDED", UUID.randomUUID(), "APPROVAL",
                JSON.createObjectNode().put("closed", true),
                null, now, now);

        assertNull(AgentTasks.resolveVerifiedTabUrl(List.of(openStep, closeStep),
                JSON.createObjectNode().put("tabId", tabId),
                ignored -> "https://github.com/x/y"));
    }
}

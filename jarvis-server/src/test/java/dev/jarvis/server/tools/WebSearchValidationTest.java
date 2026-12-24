package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WebSearchValidationTest {
    private static final ObjectMapper JSON = AgentProtocol.mapper();

    private static ToolHistory.View view(ObjectNode args, OffsetDateTime dispatchedAt) {
        var exec = new ToolHistory.Execution(dispatchedAt, dispatchedAt, dispatchedAt, null);
        return new ToolHistory.View(UUID.randomUUID(), UUID.randomUUID(), "PC", "web_search", args,
                "LOW", ToolState.SUCCEEDED, null, dispatchedAt, dispatchedAt, null, exec, true, null);
    }

    private static ObjectNode output(String query, Instant retrievedAt, int count) {
        ObjectNode out = JSON.createObjectNode();
        out.put("query", query);
        out.put("retrievedAt", retrievedAt.toString());
        out.put("provider", "public_json");
        var arr = out.putArray("results");
        for (int i = 1; i <= count; i++) {
            arr.addObject()
                    .put("sourceId", "S" + i)
                    .put("url", "https://example.org/p/" + i)
                    .put("title", "Title " + i)
                    .put("snippet", "Snippet " + i);
        }
        out.put("truncated", false);
        return out;
    }

    @Test
    void toolResultsVerifiesQueryLimitAndFreshRetrievedAt() {
        var now = OffsetDateTime.now();
        var args = JSON.createObjectNode().put("query", "Java 21").put("limit", 2);
        var v = view(args, now);

        var ok = output("Java 21", now.toInstant(), 2);
        assertTrue(ToolCatalog.validOutput("web_search", ok));
        assertNull(ToolResults.resultFailure(v, ok));

        var wrongQuery = output("Other query", now.toInstant(), 1);
        assertEquals("WEB_SEARCH_MISMATCH", ToolResults.resultFailure(v, wrongQuery));

        var tooMany = output("Java 21", now.toInstant(), 3);
        assertEquals("WEB_SEARCH_MISMATCH", ToolResults.resultFailure(v, tooMany));

        var stale = output("Java 21", now.toInstant().minusSeconds(300), 1);
        assertEquals("STALE_EVIDENCE", ToolResults.resultFailure(v, stale));

        assertTrue(AiAutoApproval.allows("web_search", null, args));
    }
}

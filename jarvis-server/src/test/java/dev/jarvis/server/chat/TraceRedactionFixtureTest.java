package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.tools.ToolRegistry;
import dev.jarvis.shared.protocol.AgentProtocol;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TraceRedactionFixtureTest {
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final Set<String> ALLOWLISTED_FIELDS = Set.of(
            "releaseId", "turnId", "planVersion", "stepId", "requestId",
            "stage", "reason", "evidenceKind", "elapsedMs");

    private static List<ToolRegistry.Tool> tools() {
        return List.of("youtube_entities", "browser_open_in").stream()
                .map(code -> new ToolRegistry.Tool(
                        UUID.randomUUID(),
                        code,
                        code,
                        "Capability " + code,
                        ToolCatalog.get(code).inputSchema(),
                        "MEDIUM",
                        true,
                        JSON.createArrayNode(),
                        30))
                .toList();
    }

    @Test
    void correlatesTraceV1TupleAcrossStagesUsingOnlyAllowlistedFields() throws Exception {
        UUID turnId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        String releaseId = "nexa-session-12-stabilization-audit";

        List<AiTurns.TraceEvent> events = List.of(
                AiTurns.trace(releaseId, turnId, SemanticPrompt.VERSION, null, requestId, "AI_REQUEST_CREATED", null, null, 0L),
                AiTurns.trace(releaseId, turnId, SemanticPrompt.VERSION, null, requestId, "AI_RESPONSE_RECEIVED", null, null, 142L),
                AiTurns.trace(releaseId, turnId, SemanticPrompt.VERSION, "step_search", requestId, "PLAN_COMPILED", null, "NONE", 150L),
                AiTurns.trace(releaseId, turnId, SemanticPrompt.VERSION, "step_search", requestId, "EVIDENCE_VERIFIED", null, "RESULTS_VERIFIED", 520L),
                AiTurns.trace(releaseId, turnId, SemanticPrompt.VERSION, "step_open", requestId, "VALIDATION_FAILED", "TOOL_ARGUMENTS@/steps/1/arguments", "NONE", 545L),
                AiTurns.trace(releaseId, turnId, SemanticPrompt.VERSION, null, requestId, "FINAL_RESPONSE_CREATED", "SEMANTIC_PROPOSAL_INVALID", null, 550L));

        for (AiTurns.TraceEvent event : events) {
            String serialized = AiTurns.traceJson(JSON, event);
            JsonNode tree = JSON.readTree(serialized);
            List<String> keys = new ArrayList<>();
            tree.fieldNames().forEachRemaining(keys::add);

            assertTrue(ALLOWLISTED_FIELDS.containsAll(keys), "Unexpected trace fields: " + keys);
            assertEquals(releaseId, tree.path("releaseId").asText());
            assertEquals(turnId.toString(), tree.path("turnId").asText());
            assertEquals(requestId.toString(), tree.path("requestId").asText());
            assertEquals(SemanticPrompt.VERSION, tree.path("planVersion").asInt());
            assertTrue(AiTurns.TRACE_STAGES.contains(tree.path("stage").asText()));
            if (tree.has("evidenceKind")) {
                assertTrue(AiTurns.TRACE_EVIDENCE_KINDS.contains(tree.path("evidenceKind").asText()));
            }
        }
    }

    @Test
    void redactsAndRejectsHostileFreeTextSecretsUrlsAndPathsInTraceAndDiagnosticShape() throws Exception {
        UUID turnId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        List<String> hostileSentinels = List.of(
                "hay mo youtube o brave va tim game team dut",
                "truc tiep game team dut",
                "Cookie: SID=fake_session_sentinel_value",
                "fake_session_sentinel_value",
                "Bearer fake_oauth_bearer_sentinel",
                "AIzaFakeGeminiSentinelKey987654321",
                "sk-fake-qwen-sentinel-key-0001",
                "https://evil.example/watch?v=dQw4w9WgXcQ",
                "evil.example",
                "dQw4w9WgXcQ",
                "Video Title Sentinel Stream",
                "C:\\Users\\owner\\AppData\\Local\\BraveSoftware\\User Data\\Profile 2",
                "BraveSoftware");

        for (String sentinel : hostileSentinels) {
            AiTurns.TraceEvent evt = AiTurns.trace(
                    sentinel,
                    turnId,
                    -7,
                    sentinel,
                    requestId,
                    sentinel,
                    sentinel,
                    sentinel,
                    -25L);
            String json = AiTurns.traceJson(JSON, evt);
            String lower = json.toLowerCase(Locale.ROOT);
            assertFalse(lower.contains(sentinel.toLowerCase(Locale.ROOT)), "Sentinel leaked in TraceEvent JSON: " + json);

            JsonNode tree = JSON.readTree(json);
            assertEquals("<invalid>", tree.path("releaseId").asText());
            assertEquals(0, tree.path("planVersion").asInt());
            assertEquals("<invalid>", tree.path("stage").asText());
            assertEquals("<redacted>", tree.path("stepId").asText());
            assertEquals("<redacted>", tree.path("reason").asText());
            assertEquals("<invalid>", tree.path("evidenceKind").asText());
            assertFalse(tree.has("elapsedMs"), "Negative elapsedMs must be dropped");
        }

        SemanticPlans plans = new SemanticPlans(JSON);
        String hostileProposal = """
                {
                  "requestType": "ACTION",
                  "message": "Video Title Sentinel Stream - Cookie: SID=fake_session_sentinel_value - AIzaFakeGeminiSentinelKey987654321",
                  "steps": [
                    {
                      "id": "C:\\\\Users\\\\owner\\\\Profile 2",
                      "tool": "youtube_entities",
                      "arguments": {
                        "query": "truc tiep game team dut",
                        "cookieHeader": "Cookie: SID=fake_session_sentinel_value",
                        "apiKey": "sk-fake-qwen-sentinel-key-0001",
                        "profilePath": "C:\\\\Users\\\\owner\\\\AppData\\\\Local\\\\BraveSoftware\\\\User Data\\\\Profile 2"
                      }
                    },
                    {
                      "tool": "browser_open_in",
                      "arguments": {
                        "browser": "brave",
                        "url": "https://evil.example/watch?v=dQw4w9WgXcQ",
                        "bearer": "Bearer fake_oauth_bearer_sentinel"
                      },
                      "resultReference": {
                        "source": "AIzaFakeGeminiSentinelKey987654321"
                      }
                    }
                  ]
                }
                """;
        JsonNode shape = plans.diagnosticShape(hostileProposal, tools());
        String shapeJson = JSON.writeValueAsString(shape);
        String shapeLower = shapeJson.toLowerCase(Locale.ROOT);
        for (String sentinel : hostileSentinels) {
            assertFalse(shapeLower.contains(sentinel.toLowerCase(Locale.ROOT)), "Sentinel leaked in diagnosticShape: " + shapeJson);
        }
        assertEquals("ACTION", shape.path("requestType").asText());
        assertEquals(2, shape.path("steps").size());
        assertTrue(shape.path("steps").get(0).path("hasId").asBoolean(), "diagnosticShape reports boolean hasId without leaking raw id");
        assertFalse(shape.path("steps").get(0).has("id"), "Raw id value must never appear in diagnosticShape");
        assertEquals("<step>", shape.path("steps").get(1).path("reference").asText());
    }
}

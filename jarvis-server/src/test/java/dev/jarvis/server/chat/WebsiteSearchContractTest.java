package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WebsiteSearchContractTest {
    private final SemanticPlans plans = new SemanticPlans(SemanticPlansTest.JSON);

    static ObjectNode proposal(String browser, String site, String query) {
        var root = SemanticPlansTest.JSON.createObjectNode()
                .put("version", 3).put("requestType", "ACTION").put("message", "");
        root.putObject("goal").put("action", "SEARCH").put("output", "OPEN_RESULTS")
                .put("browser", browser).put("searchContext", site).put("searchTarget", query)
                .put("allowOpenVideo", false).put("allowPlayback", false).put("ambiguous", false);
        root.putArray("steps").addObject().put("tool", "browser_open_in").putObject("arguments");
        return root;
    }

    @Test void preservesAccentedAndMixedLanguageQueriesAndDistinctDestinations() {
        for (var item : Map.of("game team đụt", "youtube", "Minecraft + mods", "youtube",
                "game team dut & DLC", "google", "Valorant", "youtube").entrySet()) {
            for (var browser : new String[]{"brave","edge","chrome"}) {
                var step = plans.proposal(proposal(browser,item.getValue(),item.getKey()).toString(),
                        SemanticPlansTest.tools()).plan().steps().getFirst();
                var url = URI.create(step.args().path("url").asText());
                assertEquals(browser, step.args().path("browser").asText());
                assertEquals(item.getValue().equals("youtube") ? "www.youtube.com" : "www.google.com", url.getHost());
                assertEquals(item.getKey(), URLDecoder.decode(url.getRawQuery().split("=",2)[1], StandardCharsets.UTF_8));
                assertFalse(step.args().has("_playbackRequested"));
            }
        }
    }

    @Test void rejectsMissingGoalFieldBrowserMismatchPlaybackAndDestinationInjection() {
        var missing = proposal("brave","youtube","game team đụt");
        ((ObjectNode)missing.path("goal")).remove("allowPlayback");
        assertEquals("GOAL_SHAPE@/goal/allowPlayback",reject(missing).diagnostic());
        var mismatch = proposal("brave","youtube","Minecraft");
        ((ObjectNode)mismatch.path("steps").get(0).path("arguments")).put("browser","edge");
        assertEquals("BROWSER_IDENTITY_CONFLICT",reject(mismatch).diagnostic());
        var playback = proposal("brave","youtube","Minecraft");
        ((ObjectNode)playback.path("steps").get(0)).put("playbackRequested",true);
        assertEquals("SEARCH_SCOPE",reject(playback).diagnostic());
        assertEquals("SEARCH_DESTINATION",reject(proposal("brave","https://example.org","Minecraft")).diagnostic());
    }

    @Test void geminiPlannerSchemaRequiresVersionAndEveryGoalFieldWhenGoalIsPresent() {
        var schema = new GeminiPlanSchema(SemanticPlansTest.JSON).create(plans.catalog(SemanticPlansTest.tools()).toString());
        assertTrue(schema.path("required").toString().contains("\"version\""));
        var goal = schema.path("properties").path("goal");
        assertEquals(goal.path("properties").size(),goal.path("required").size());
        var stepProps = schema.path("properties").path("steps").path("items").path("properties");
        assertFalse(stepProps.has("id"), "GeminiPlanSchema must not prompt Gemini Flash-Lite to invent step IDs");
        assertFalse(stepProps.has("dependsOn"), "GeminiPlanSchema must express step linkage via resultReference");
        assertTrue(stepProps.has("resultReference"));
    }

    @Test void resultSearchNormalizationCleansUnionBlankSlotsAndAliasDependsOnWithoutWeakeningGuards() {
        var root = proposal("brave", "youtube", "game team đụt");
        var steps = (com.fasterxml.jackson.databind.node.ArrayNode) root.get("steps");
        steps.removeAll();
        steps.addObject().put("tool", "youtube_entities").putObject("arguments")
                .put("query", "game team đụt").put("channel", "").putNull("order").put("browser", "brave");
        steps.addObject().put("tool", "browser_open_in")
                .putArray("dependsOn").add("previous").get(0);
        ((ObjectNode) steps.get(1)).putObject("arguments").put("browser", "brave").put("url", "").put("query", "");
        var decision = plans.proposal(root.toString(), SemanticPlansTest.tools(),
                "mở youtube ở brave và tìm trực tiếp game team đụt");
        assertEquals(1, decision.plan().steps().size());
        assertTrue(decision.plan().steps().getFirst().args().path("url").asText().contains("search_query="));

        // Invalid missing dependency still rejected
        ((com.fasterxml.jackson.databind.node.ArrayNode) steps.get(1).get("dependsOn")).removeAll().add("missing");
        assertEquals("DEPENDENCY", reject(root).diagnostic());
    }


    @Test void searchFixturesRetainSourceWordsInTheUrlAndPersistedGoal() {
        var fixtures = new String[][] {
                {"Mở YouTube ở Brave và tìm trực tiếp game team đụt.", "youtube", "game team đụt", "trực tiếp game team đụt"},
                {"Tìm \"trực tiếp game team đụt\" trên YouTube.", "youtube", "game team đụt", "trực tiếp game team đụt"},
                {"Mở YouTube bằng Brave và tìm Java Spring Boot.", "youtube", "Java Spring Boot", "Java Spring Boot"},
                {"Tìm livestream Minecraft trên YouTube.", "youtube", "Minecraft", "livestream Minecraft"},
                {"Tìm trực tiếp từ khóa Java trên Google.", "google", "Java", "Java"},
                {"Tìm “  C++ & Java  ” trên YouTube.", "youtube", "Java", "  C++ & Java  "},
                {"Search for \"Minecraft + Java\" on YouTube", "youtube", "minecraft java", "Minecraft + Java"},
                {"Tìm trực tiếp nhạc Hoàng Thùy Linh trên YouTube", "youtube", "nhạc Hoàng Thùy Linh", "trực tiếp nhạc Hoàng Thùy Linh"},
                {"Tìm trực tiếp từ khóa Java Spring Boot trên YouTube", "youtube", "Java Spring Boot", "Java Spring Boot"}
        };
        for (var fixture : fixtures) {
            var decision = plans.proposal(proposal("brave", fixture[1], fixture[2]).toString(),
                    SemanticPlansTest.tools(), fixture[0]);
            var step = decision.plan().steps().getFirst();
            assertEquals("browser_open_in", step.code(), fixture[0]);
            assertEquals("brave", step.args().path("browser").asText(), fixture[0]);
            assertEquals(fixture[3], decision.goal().path("searchTarget").asText(), fixture[0]);
            var url = URI.create(step.args().path("url").asText());
            var host = fixture[1].equals("youtube") ? "www.youtube.com" : "www.google.com";
            assertEquals(host, url.getHost(), fixture[0]);
            String parameter = fixture[1].equals("youtube") ? "search_query=" : "q=";
            assertEquals(parameter + fixture[3], URLDecoder.decode(url.getRawQuery(), StandardCharsets.UTF_8), fixture[0]);
            assertFalse(step.args().has("_playbackRequested"), fixture[0]);
        }
    }

    @Test void channelLookupKeepsTheCreatorSeparateFromTopic() {
        var root = proposal("", "youtube", "game team đụt");
        ((ObjectNode) root.get("goal")).put("output", "LIST_VIDEOS");
        var steps = (com.fasterxml.jackson.databind.node.ArrayNode) root.get("steps");
        steps.removeAll().addObject().put("tool", "youtube_entities").putObject("arguments")
                .put("channel", "Trực Tiếp Game").put("query", "game team đụt");
        var decision = plans.proposal(root.toString(), SemanticPlansTest.tools(),
                "Tìm video game team đụt của kênh Trực Tiếp Game.");
        var step = decision.plan().steps().getFirst();
        assertEquals("youtube_entities", step.code());
        assertEquals("Trực Tiếp Game", step.args().path("channel").asText());
        assertEquals("game team đụt", step.args().path("query").asText());
        assertEquals(1, decision.plan().steps().size());
    }

    @Test void groundingDoesNotRepairConflictingPlansOrAlterBrowserRestrictions() {
        var root = proposal("brave", "youtube", "game team đụt");
        ((ObjectNode) root.path("steps").get(0).get("arguments")).put("browser", "edge");
        var failure = assertThrows(AiProvider.Failure.class, () -> plans.proposal(root.toString(),
                SemanticPlansTest.tools(), "Tìm trực tiếp game team đụt"));
        assertEquals("BROWSER_IDENTITY_CONFLICT", failure.diagnostic());
        var conflicting = proposal("brave", "youtube", "game team đụt");
        var steps = (com.fasterxml.jackson.databind.node.ArrayNode) conflicting.get("steps");
        steps.insertObject(0).put("tool", "youtube_entities").putObject("arguments").put("query", "different");
        assertThrows(AiProvider.Failure.class, () -> plans.proposal(conflicting.toString(), SemanticPlansTest.tools(),
                "Tìm \"trực tiếp game team đụt\" trên YouTube."));
        ((ObjectNode) steps.get(0).get("arguments")).put("query", "game team đụt");
        var decision = plans.proposal(conflicting.toString(), SemanticPlansTest.tools(),
                "Tìm \"trực tiếp game team đụt\" trên YouTube.");
        assertEquals(1, decision.plan().steps().size());
        assertEquals("trực tiếp game team đụt", decision.goal().path("searchTarget").asText());
    }

    @Test void nativeReceiptShowsTheActualQueryAndDoesNotClaimPlayback() {
        var receipt = SemanticPlansTest.JSON.createObjectNode().put("browser", "brave").put("launchPid", 77)
                .put("url", "https://www.youtube.com/results?search_query=tr%E1%BB%B1c+ti%E1%BA%BFp+game+team+%C4%91%E1%BB%A5t");
        assertEquals("Đã gửi trang tìm kiếm YouTube với từ khóa ‘trực tiếp game team đụt’ tới Brave.",
                IntelligenceAnswer.browserNavigation(receipt));
        receipt.put("url", "https://www.google.com/search?q=C%2B%2B+%26+Java").put("browser", "edge");
        assertEquals("Đã gửi trang tìm kiếm Google với từ khóa ‘C++ & Java’ tới Edge.",
                IntelligenceAnswer.browserNavigation(receipt));
        receipt.put("url", "https://www.youtube.com/watch?v=abcdefghijk");
        assertEquals("Đã gửi địa chỉ trang tới edge.", IntelligenceAnswer.browserNavigation(receipt));
        receipt.put("browser", "brave").put("_selectedTitle", "Ghost of Tsushima Walkthrough");
        assertEquals("Đã gửi video “Ghost of Tsushima Walkthrough” tới Brave.", IntelligenceAnswer.browserNavigation(receipt));
        receipt.remove("launchPid");
        assertEquals("Đã mở video “Ghost of Tsushima Walkthrough” trên Brave.", IntelligenceAnswer.browserNavigation(receipt));
    }

    @Test void queryPreservationHandlesMultiStepFollowUpClauses() {
        assertEquals("trực tiếp game ghost of tsushima",
                SearchQuerySource.preserve("mở youtube ở brave và tìm trực tiếp game ghost of tsushima và mở video đầu tiên",
                        "youtube", "game ghost of tsushima"));
        assertEquals("trực tiếp game team đụt",
                SearchQuerySource.preserve("Tìm trực tiếp game team đụt trên YouTube rồi mở video thứ 2.",
                        "youtube", "game team đụt"));
    }

    private AiProvider.Failure reject(ObjectNode proposal) {
        return assertThrows(AiProvider.Failure.class,
                () -> plans.proposal(proposal.toString(),SemanticPlansTest.tools()));
    }
}

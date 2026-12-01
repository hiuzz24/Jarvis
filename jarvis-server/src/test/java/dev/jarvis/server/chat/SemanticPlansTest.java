package dev.jarvis.server.chat;

import dev.jarvis.shared.protocol.*;
import dev.jarvis.server.tools.ToolRegistry;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SemanticPlansTest {
    static final ObjectMapper JSON=AgentProtocol.mapper();
    static List<ToolRegistry.Tool> tools() {
        return List.of("get_battery_information","get_system_metrics","open_application","set_system_volume","youtube_entities","browser_open_in")
                .stream().map(code->new ToolRegistry.Tool(UUID.randomUUID(),code,code,"Capability "+code,
                        ToolCatalog.get(code).inputSchema(),"MEDIUM",true,JSON.createArrayNode(),30)).toList();
    }
    private final SemanticPlans plans=new SemanticPlans(JSON);
    static String envelope(String steps) { return "{\"requestType\":\"ACTION\",\"message\":\"\",\"steps\":"+steps+"}"; }
    @Test void validatesTypedPlanWithoutSeeingUserInput() {
        var decision=plans.parse(envelope("[{\"id\":\"battery\",\"tool\":\"get_battery_information\",\"arguments\":{},\"dependsOn\":[]}]"),tools());
        assertEquals("get_battery_information",decision.plan().steps().getFirst().code());
        assertFalse(decision.plan().deterministic());
    }
    @Test void validatesProvenanceAndResolvesOnlyMachineSelectors() {
        var parsed=plans.parse(envelope("""
            [{"id":"search","tool":"youtube_entities","arguments":{"query":"A previously unseen topic"},"dependsOn":[]},
             {"id":"open","tool":"browser_open_in","arguments":{"browser":"brave"},"dependsOn":["search"],
              "resultReference":{"source":"search","kind":"videos","selection":"INDEX","index":2},"playbackRequested":true}]
            """),tools());
        assertEquals("2",parsed.plan().steps().getLast().args().path("_select").asText());
        assertEquals(0,parsed.plan().steps().getLast().args().path("_fromPosition").asInt());
        assertThrows(AiProvider.Failure.class,()->plans.parse(envelope("""
            [{"id":"open","tool":"browser_open_in","arguments":{"browser":"brave"},"dependsOn":[],
              "resultReference":{"source":"invented","kind":"videos","selection":"RANDOM"}}]
            """),tools()));
    }
    @Test void rejectsUnknownToolExtraFieldsDuplicateKeysAndOutOfRangeArguments() {
        for(String raw:List.of(
            envelope("[{\"id\":\"x\",\"tool\":\"shell\",\"arguments\":{},\"dependsOn\":[]}]"),
            envelope("[{\"id\":\"x\",\"tool\":\"set_system_volume\",\"arguments\":{\"percent\":150},\"dependsOn\":[]}]"),
            envelope("[{\"id\":\"x\",\"tool\":\"get_system_metrics\",\"arguments\":{\"_reference\":\"memory\"},\"dependsOn\":[]}]"),
            envelope("[{\"id\":\"x\",\"tool\":\"get_system_metrics\",\"arguments\":{},\"dependsOn\":[\"x\"]}]"),
            "{\"requestType\":\"CHAT\",\"requestType\":\"ACTION\",\"message\":\"x\",\"steps\":[]}",
            "{\"requestType\":\"NO_ACTION\",\"message\":\"x\",\"steps\":[],\"grantPermission\":true}")) {
            assertThrows(AiProvider.Failure.class,()->plans.parse(raw,tools()),raw);
        }
    }
    @Test void compactReferenceBindsOnlyToAdjacentVerifiedSearch() {
        var proposal = envelope("""
            [{"tool":"youtube_entities","arguments":{"query":"turbine maintenance"}},
             {"tool":"browser_open_in","arguments":{"browser":"brave"},
              "resultReference":{"source":"previous","selection":"RANDOM"},"playbackRequested":true}]
            """);
        var step = plans.parse(proposal,tools()).plan().steps().getLast();
        assertEquals(0,step.args().path("_fromPosition").asInt(-1));
        assertEquals("random",step.args().path("_select").asText());
        assertTrue(step.args().path("_playbackRequested").asBoolean());
        var wrong=proposal.replace("youtube_entities","get_system_metrics").replace("{\"query\":\"turbine maintenance\"}","{}");
        assertEquals("REFERENCE_SOURCE@/steps/1/resultReference/source",assertThrows(AiProvider.Failure.class,()->plans.parse(wrong,tools())).diagnostic());
    }

    @Test void formatRepairDoesNotFixOrDispatchInvalidArguments() {
        String action = envelope("[{\"tool\":\"set_system_volume\",\"arguments\":{\"percent\":25}}]");
        assertNotNull(plans.parse("```json\n"+action+"\n```",tools()).plan());
        var invalid = action.replace("25","250");
        assertEquals("TOOL_ARGUMENTS@/steps/0/arguments",assertThrows(AiProvider.Failure.class,
                ()->plans.parse("```json\n"+invalid+"\n```",tools())).diagnostic());
    }

    @Test void repairsOnlyMissingOuterBraceThenValidatesEverything() {
        String valid = envelope("[{\"tool\":\"youtube_entities\",\"arguments\":{\"channel\":\"A multiword channel\",\"view\":\"uploads\"}},{\"tool\":\"browser_open_in\",\"arguments\":{\"browser\":\"brave\"},\"resultReference\":{\"source\":\"previous\",\"selection\":\"INDEX\",\"index\":1},\"playbackRequested\":true}]");
        var plan = plans.parse(valid.substring(0,valid.length()-1),tools()).plan();
        assertEquals("A multiword channel",plan.steps().getFirst().args().path("channel").asText());
        assertEquals("1",plan.steps().getLast().args().path("_select").asText());
        assertThrows(AiProvider.Failure.class, () -> plans.parse(
            valid.substring(0,valid.length()-1).replace("\"index\":1","\"index\":100"),tools()));
        assertThrows(AiProvider.Failure.class, () -> plans.parse(valid.substring(0,valid.length()-2),tools()));
        assertThrows(AiProvider.Failure.class, () -> plans.parse(valid.substring(0,valid.length()-1)+" trailing",tools()));
        assertThrows(AiProvider.Failure.class, () -> plans.parse(
            "{\"requestType\":\"ACTION\",\"message\":\"unfinished ]",tools()));
    }

    @Test void firstVideoSelectorUsesFirstVerifiedItem() throws Exception {
        var result=JSON.readTree("{\"status\":\"FOUND\",\"videos\":[{\"url\":\"https://www.youtube.com/watch?v=abcdefghijk\"},{\"url\":\"https://www.youtube.com/watch?v=12345678901\"}]}");
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk",YouTubeSelection.resolve(result,"1"));
        assertEquals("https://www.youtube.com/watch?v=12345678901",YouTubeSelection.resolve(result,"2"));
    }

    @Test void recentOrdinalUsesInternalReferenceAndAllowsJavaToResolveBrowser() {
        String input = """
                {"version":2,"requestType":"ACTION","message":"","steps":[{
                  "tool":"browser_open_in","arguments":{},
                  "resultReference":{"source":"recent","selection":"INDEX","index":2}
                }]}
                """;
        var args = plans.parse(input,tools()).plan().steps().getFirst().args();
        assertEquals("2",args.path("_select").asText());
        assertTrue(args.path("_recentVideo").asBoolean());
        assertTrue(args.path("_inheritBrowser").asBoolean());
        assertFalse(args.has("_evidenceId"));
        assertThrows(AiProvider.Failure.class,()->plans.parse(input.replace("\"version\":2","\"version\":200"),tools()));
        assertThrows(AiProvider.Failure.class,()->plans.parse(input.replace("\"arguments\":{}","\"arguments\":{\"_evidenceId\":\"fake\"}"),tools()));
    }

    @Test void diagnosticShapeOmitsUntrustedValues() {
        String proposal = envelope("[{\"tool\":\"youtube_entities\",\"arguments\":{\"query\":\"private text\",\"secret-field\":\"private value\"}}]");
        String shape = plans.diagnosticShape(proposal,tools()).toString();
        assertFalse(shape.contains("private"));
        assertFalse(shape.contains("secret-field"));
        assertTrue(shape.contains("query"));
    }

    @Test void nonActionsNeverContainExecutableSteps() {
        assertNull(plans.parse("{\"requestType\":\"CLARIFICATION\",\"message\":\"Bạn muốn chọn ứng dụng nào?\",\"steps\":[]}",tools()).plan());
        assertThrows(AiProvider.Failure.class,()->plans.parse("{\"requestType\":\"CHAT\",\"message\":\"hello\",\"steps\":[{}]}",tools()));
    }
    @Test void productionSourcesCannotDependOnLegacyLanguageParsers() throws Exception {
        var root=java.nio.file.Path.of("src/main/java");
        for(var file:java.nio.file.Files.walk(root).filter(p->p.toString().endsWith(".java")).toList()) {
            String source=java.nio.file.Files.readString(file);
            for(String legacy:List.of("TaskIntent","AdvancedIntents","CommandLanguage","SystemIntent","SystemQuestion","YouTubeIntent","CommandDiagnosis","AudioIntent","opensNotepad"))
                assertFalse(source.contains(legacy),file+" references "+legacy);
        }
    }

    private static final String RESULT_SEARCH = """
        {"version":3,"requestType":"ACTION","message":"","goal":{
          "action":"SEARCH","browser":"brave","searchTarget":"trực tiếp game team đụt",
          "searchContext":"youtube","output":"OPEN_RESULTS","allowOpenVideo":false,
          "allowPlayback":false,"ambiguous":false},"steps":[
          {"tool":"youtube_entities","arguments":{"query":"trực tiếp game team đụt"}},
          {"tool":"browser_open_in","arguments":{"browser":"brave"}}
        ]}
        """;

    @Test void redundantYouTubeLookupBecomesOneBrowserSearch() {
        String linked = RESULT_SEARCH
                .replace("{\"tool\":\"youtube_entities\"", "{\"id\":\"lookup\",\"tool\":\"youtube_entities\"")
                .replace("{\"tool\":\"browser_open_in\"", "{\"dependsOn\":[\"lookup\"],\"tool\":\"browser_open_in\"");
        for (String proposal : List.of(RESULT_SEARCH, linked,
                RESULT_SEARCH.replace("trực tiếp game team đụt", "A new query & a + sign"))) {
            var decision = plans.proposal(proposal, tools());
            var plan = decision.plan();
            assertEquals(1, plan.steps().size());
            var step = plan.steps().getFirst();
            assertEquals("browser_open_in", step.code());
            assertEquals("brave", step.args().path("browser").asText());
            var url = java.net.URI.create(step.args().path("url").asText());
            assertEquals("www.youtube.com", url.getHost());
            assertEquals("/results", url.getPath());
            assertEquals("search_query=" + decision.goal().path("searchTarget").asText(),
                    java.net.URLDecoder.decode(url.getRawQuery(), java.nio.charset.StandardCharsets.UTF_8));
            assertFalse(plan.continueAfterTools());
        }
    }

    @Test void resultSearchCannotRewriteQueriesOrGainAdditionalActions() {
        for (String proposal : List.of(
                RESULT_SEARCH.replace("\"query\":\"trực tiếp game team đụt\"", "\"query\":\"different\""),
                RESULT_SEARCH.replace("\"arguments\":{\"browser\":\"brave\"}", "\"arguments\":{\"browser\":\"edge\"}"),
                RESULT_SEARCH.replace("\"arguments\":{\"browser\":\"brave\"}", "\"arguments\":{\"browser\":\"brave\",\"url\":\"https://example.com/\"}"),
                RESULT_SEARCH.replace("\"tool\":\"browser_open_in\"", "\"tool\":\"browser_open_in\",\"playbackRequested\":true"),
                RESULT_SEARCH.replace("\"tool\":\"browser_open_in\"", "\"tool\":\"browser_open_in\",\"resultReference\":{\"source\":\"previous\"}"),
                RESULT_SEARCH.replace("\"tool\":\"browser_open_in\"", "\"tool\":\"browser_open_in\",\"dependsOn\":[\"missing\"]"),
                RESULT_SEARCH.replace("\"version\":3", "\"version\":3,\"continueAfterTools\":true"),
                RESULT_SEARCH.replace("\"allowOpenVideo\":false", "\"allowOpenVideo\":true"),
                RESULT_SEARCH.replace("\"tool\":\"youtube_entities\"", "\"tool\":\"get_battery_information\""))) {
            assertThrows(AiProvider.Failure.class, () -> plans.proposal(proposal, tools()), proposal);
        }
    }

    @Test void multiStepSearchAndOpenFirstVideoWorksForOpenVideoAndSearchGoalWithQueryPreservation() {
        String request = "mở youtube ở brave và tìm trực tiếp game ghost of tsushima và mở video đầu tiên";
        for (String header : List.of(
                "\"action\":\"OPEN_VIDEO\",\"browser\":\"brave\",\"searchTarget\":\"game ghost of tsushima\",\"searchContext\":\"youtube\",\"output\":\"OPEN_VIDEO\",\"allowOpenVideo\":true,\"allowPlayback\":false,\"ambiguous\":false",
                "\"action\":\"SEARCH\",\"browser\":\"brave\",\"searchTarget\":\"game ghost of tsushima\",\"searchContext\":\"youtube\",\"output\":\"OPEN_RESULTS\",\"allowOpenVideo\":true,\"allowPlayback\":false,\"ambiguous\":false")) {
            String proposal = """
                    {"version":3,"requestType":"ACTION","message":"","goal":{%s},"steps":[
                      {"id":"lookup","tool":"youtube_entities","arguments":{"query":"game ghost of tsushima"},"dependsOn":[]},
                      {"id":"open","tool":"browser_open_in","arguments":{"browser":"brave"},"dependsOn":["lookup"],
                       "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":false}
                    ]}
                    """.formatted(header);
            var decision = plans.proposal(proposal, tools(), request);
            assertEquals("trực tiếp game ghost of tsushima", decision.goal().path("searchTarget").asText());
            var plan = decision.plan();
            assertEquals(2, plan.steps().size());
            var searchStep = plan.steps().getFirst();
            assertEquals("youtube_entities", searchStep.code());
            assertEquals("trực tiếp game ghost of tsushima", searchStep.args().path("query").asText());
            assertEquals("brave", searchStep.args().path("_browser").asText());
            var openStep = plan.steps().getLast();
            assertEquals("browser_open_in", openStep.code());
            assertEquals("brave", openStep.args().path("browser").asText());
            assertEquals("1", openStep.args().path("_select").asText());
            assertEquals(0, openStep.args().path("_fromPosition").asInt());
            assertFalse(openStep.args().path("_playbackRequested").asBoolean());
        }
    }

    @Test void supportsNthRandomOtherAndTitleSelectionAcrossVerifiedResults() throws Exception {
        String byTitle = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"Ghost of Tsushima",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":[
                  {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave"},
                   "resultReference":{"source":"previous","kind":"videos","selection":"TITLE","title":"Director's Cut"}}
                ]}
                """;
        var openTitle = plans.proposal(byTitle, tools(), "Tìm Ghost of Tsushima và mở video Director's Cut").plan().steps().getLast();
        assertEquals("title:Director's Cut", openTitle.args().path("_select").asText());

        String randomOther = byTitle.replace("\"selection\":\"TITLE\",\"title\":\"Director's Cut\"",
                "\"selection\":\"RANDOM_OTHER\"");
        var openRandom = plans.proposal(randomOther, tools()).plan().steps().getLast();
        assertEquals("randomOther", openRandom.args().path("_select").asText());

        var evidence = JSON.readTree("""
                {"status":"FOUND","videos":[
                  {"url":"https://www.youtube.com/watch?v=11111111111","title":"Unrelated Guide"},
                  {"url":"https://www.youtube.com/watch?v=22222222222","title":"Ghost of Tsushima Director's Cut Walkthrough"}
                ]}
                """);
        var resolved = YouTubeSelection.resolveItem(evidence, "title:Director's Cut", null);
        assertNotNull(resolved);
        assertEquals("https://www.youtube.com/watch?v=22222222222", resolved.url());
        assertEquals("Ghost of Tsushima Director's Cut Walkthrough", resolved.title());
    }

    @Test void googleTopResultAutoOpenIsRejectedAsUnsupportedCapability() {
        String googleOpen = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"Minecraft",
                  "searchContext":"google","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":[
                  {"tool":"youtube_entities","arguments":{"query":"Minecraft"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave"},
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}
                ]}
                """;
        var err = assertThrows(AiProvider.Failure.class, () -> plans.proposal(googleOpen, tools()));
        assertEquals("CAPABILITY_UNSUPPORTED", err.diagnostic());
    }

    @Test void normalizesRealWorldGeminiFlashLiteUnionSchemaAndSyntheticDependenciesSafely() {
        // Reproduces exact redacted proposal shapes observed on release 1036:
        // d0957257 -> DEPENDENCY + browser_open_in union fields (incl. placeholder url)
        String promptGhost = "mở youtube ở brave và tìm trực tiếp game ghost of tsushima và mở video đầu tiên";
        for (String depJson : List.of(
                "",
                ",\"dependsOn\":[]",
                ",\"dependsOn\":[\"1\"]",
                ",\"dependsOn\":[\"previous\"]",
                ",\"dependsOn\":[\"youtube_entities\"]",
                ",\"dependsOn\":[\"step_1\"]",
                ",\"dependsOn\":[\"#0\"]")) {
            for (String urlField : List.of(
                    "",
                    ",\"url\":\"\"",
                    ",\"url\":\"https://www.youtube.com/\"",
                    ",\"url\":\"https://www.youtube.com/results?search_query=game+ghost+of+tsushima\"")) {
                String proposal = """
                        {"version":3,"requestType":"ACTION","message":"","goal":{
                          "action":"OPEN_VIDEO","browser":"brave","searchTarget":"game ghost of tsushima",
                          "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                         "steps":[
                          {"tool":"youtube_entities","arguments":{"query":"game ghost of tsushima","channel":"","order":"relevance","browser":"brave"}},
                          {"tool":"browser_open_in"%s,"arguments":{"browser":"brave","query":"game ghost of tsushima","channel":"","order":"relevance"%s},
                           "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":false}
                        ]}
                        """.formatted(depJson, urlField);
                var decision = plans.proposal(proposal, tools(), promptGhost);
                assertEquals("trực tiếp game ghost of tsushima", decision.goal().path("searchTarget").asText());
                assertEquals(2, decision.plan().steps().size());
                assertEquals("trực tiếp game ghost of tsushima", decision.plan().steps().getFirst().args().path("query").asText());
                var open = decision.plan().steps().getLast();
                assertEquals("brave", open.args().path("browser").asText());
                assertEquals("1", open.args().path("_select").asText());
                assertEquals(0, open.args().path("_fromPosition").asInt());
                assertFalse(open.args().has("query"));
                assertFalse(open.args().has("order"));
                assertFalse(open.args().has("channel"));
            }
        }

        // 9f939aeb -> TOOL_ARGUMENTS@/steps/1/arguments with 6 leaked union/reference keys + playback
        String promptTeamDut = "mở youtube ở brave và tìm trực tiếp game team đụt và phát video đầu tiên";
        String proposal9f9 = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"game team đụt",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":true,"ambiguous":false},
                 "steps":[
                  {"tool":"youtube_entities","arguments":{"query":"game team đụt"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave","query":"trực tiếp game team đụt","channel":"","view":"","order":"relevance","source":"previous","selection":"INDEX"},
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":true}
                ]}
                """;
        var decision9f9 = plans.proposal(proposal9f9, tools(), promptTeamDut);
        assertEquals("trực tiếp game team đụt", decision9f9.goal().path("searchTarget").asText());
        var open9f9 = decision9f9.plan().steps().getLast();
        assertEquals("brave", open9f9.args().path("browser").asText());
        assertEquals("1", open9f9.args().path("_select").asText());
        assertTrue(open9f9.args().path("_playbackRequested").asBoolean());
        assertEquals(0, open9f9.args().path("_fromPosition").asInt());
    }


    @Test void requiresVerifiedReferenceWhenOpeningYouTubeResultByTitle() throws Exception {
        String request = "mở youtube ở brave tìm kiếm trực tiếp game garrymod và bật có title là phần 1";
        String goal = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"trực tiếp game garrymod",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":true,"ambiguous":false},
                 "steps":[
                  {"tool":"youtube_entities","arguments":{"query":"trực tiếp game garrymod"}},
                  %s
                 ]}
                """;
        // The runtime trace exposes field names only. Values here are fixtures.
        String missingReference = """
                {"tool":"browser_open_in","arguments":{"browser":"brave","root":"downloads",
                 "searchEngine":"youtube","url":"https://www.youtube.com/"}}
                """;
        assertEquals("RESULT_REFERENCE_REQUIRED@/steps/1/resultReference",
                assertThrows(AiProvider.Failure.class,
                        () -> plans.proposal(goal.formatted(missingReference), tools(), request)).diagnostic());

        String byTitle = """
                {"tool":"browser_open_in","arguments":{"browser":"brave"},
                 "resultReference":{"source":"previous","kind":"videos","selection":"TITLE","title":"phần 1"},
                 "playbackRequested":true}
                """;
        var plan = plans.proposal(goal.formatted(byTitle), tools(), request).plan();
        assertEquals("trực tiếp game garrymod", plan.steps().getFirst().args().path("query").asText());
        var open = plan.steps().getLast().args();
        assertEquals("brave", open.path("browser").asText());
        assertEquals(0, open.path("_fromPosition").asInt(-1));
        assertEquals("title:phần 1", open.path("_select").asText());
        assertTrue(open.path("_playbackRequested").asBoolean());

        var evidence = JSON.readTree("""
                {"status":"FOUND","videos":[
                  {"title":"Garrymod – phần 2","url":"https://www.youtube.com/watch?v=abcdefghijk"},
                  {"title":"Garrymod – phần 1","url":"https://www.youtube.com/watch?v=lmnopqrstuv"}
                ]}
                """);
        assertEquals("https://www.youtube.com/watch?v=lmnopqrstuv",
                YouTubeSelection.resolve(evidence, open.path("_select").asText()));
        assertNull(YouTubeSelection.resolve(evidence, "title:phần 3"));
    }

    @Test void openVideoWithoutReferenceFailsClosedForFreshSearchAndRecentFollowUp() throws Exception {
        String freshGoal = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"Lóng",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":[{"tool":"youtube_entities","arguments":{"query":"Lóng"}},%s]}
                """;
        String freshRequest = "mở youtube ở brave tìm kiếm Lóng và mở video với tiêu đề châu âu đang rơi vào khủng hoảng";
        // Field names mirror the reproduced traces; values are fixtures.
        for (String open : List.of(
                // union fields from other tools, no reference
                "{\"tool\":\"browser_open_in\",\"arguments\":{\"browser\":\"brave\",\"path\":\"x\",\"root\":\"downloads\",\"searchEngine\":\"youtube\"}}",
                // browser only with search URL, no reference
                "{\"tool\":\"browser_open_in\",\"arguments\":{\"browser\":\"brave\",\"url\":\"https://www.youtube.com/results?search_query=x\"}}",
                // selector misplaced inside arguments is not hoisted
                "{\"tool\":\"browser_open_in\",\"arguments\":{\"browser\":\"brave\",\"selection\":\"TITLE\",\"title\":\"châu âu đang rơi vào khủng hoảng\"}}")) {
            assertEquals("RESULT_REFERENCE_REQUIRED@/steps/1/resultReference",
                    assertThrows(AiProvider.Failure.class,
                            () -> plans.proposal(freshGoal.formatted(open), tools(), freshRequest)).diagnostic(), open);
        }
        var fresh = plans.proposal(freshGoal.formatted("""
                {"tool":"browser_open_in","arguments":{"browser":"brave"},
                 "resultReference":{"source":"previous","kind":"videos","selection":"TITLE","title":"châu âu đang rơi vào khủng hoảng"}}
                """), tools(), freshRequest).plan();
        assertEquals("Lóng", fresh.steps().getFirst().args().path("query").asText());
        assertEquals("title:châu âu đang rơi vào khủng hoảng", fresh.steps().getLast().args().path("_select").asText());
        assertFalse(fresh.steps().getLast().args().has("_playbackRequested"));

        String recentGoal = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":[%s]}
                """;
        String recentRequest = "mở video 4 cho tôi từ list bạn vừa trả về";
        assertEquals("RESULT_REFERENCE_REQUIRED@/steps/0/resultReference",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(recentGoal.formatted(
                        "{\"tool\":\"browser_open_in\",\"arguments\":{\"browser\":\"brave\",\"path\":\"x\"}}"),
                        tools(), recentRequest)).diagnostic());
        var recent = plans.proposal(recentGoal.formatted("""
                {"tool":"browser_open_in","arguments":{"browser":"brave"},
                 "resultReference":{"source":"recent","kind":"videos","selection":"INDEX","index":4}}
                """), tools(), recentRequest).plan();
        var args = recent.steps().getFirst().args();
        assertEquals("4", args.path("_select").asText());
        assertTrue(args.path("_recentVideo").asBoolean());
        assertEquals("brave", args.path("browser").asText());
    }

    @Test void openSiteWithoutReferenceIsUnaffectedByResultReferenceGuard() throws Exception {
        var plan = plans.proposal("""
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN","browser":"brave","searchTarget":"","searchContext":"youtube",
                  "output":"OPEN_SITE","allowOpenVideo":false,"allowPlayback":false,"ambiguous":false},
                 "steps":[{"tool":"browser_open_in","arguments":{"browser":"brave","url":"https://www.youtube.com/"}}]}
                """, tools(), "mở youtube ở brave").plan();
        assertEquals("browser_open_in", plan.steps().getFirst().code());
        assertFalse(plan.steps().getFirst().args().has("_select"));
    }

    @Test void geminiSchemaNamesOwningToolsForUnionArgumentFields() {
        var registry = List.of("youtube_entities","browser_open_in","list_directory","browser_search_web").stream()
                .map(code->new ToolRegistry.Tool(UUID.randomUUID(),code,code,"Capability "+code,
                        ToolCatalog.get(code).inputSchema(),"MEDIUM",true,JSON.createArrayNode(),30)).toList();
        var schema = new GeminiPlanSchema(JSON).create(plans.catalog(registry).toString());
        var args = schema.path("properties").path("steps").path("items").path("properties").path("arguments");
        // Grammar shape is unchanged: one flat object, no anyOf/oneOf added.
        assertEquals("object", args.path("type").asText());
        assertFalse(args.has("anyOf"));
        assertFalse(args.has("oneOf"));
        var props = args.path("properties");
        assertTrue(props.path("browser").path("description").asText().contains("browser_open_in"));
        for (String foreign : List.of("path", "root", "searchEngine")) {
            if (!props.has(foreign)) continue;
            String description = props.path(foreign).path("description").asText();
            assertTrue(description.startsWith("Only for tool:"), foreign);
            assertFalse(description.contains("browser_open_in"), foreign);
        }
        assertTrue(props.has("path") || props.has("root") || props.has("searchEngine"));
        assertTrue(props.path("query").path("description").asText().contains("youtube_entities"));
    }


    @Test void enforcesDependencyProvenanceAndRejectsAmbiguousConflictingOrCircularPlans() {
        // Missing/blank step ID + omitted dependsOn with explicit step source -> normalized cleanly
        var blankIdOmittedDep = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"Ghost of Tsushima",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":[
                  {"id":"lookup","tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                  {"id":"","tool":"browser_open_in","arguments":{"browser":"brave"},
                   "resultReference":{"source":"lookup","kind":"videos","selection":"INDEX","index":1}}
                ]}
                """;
        var normalized = plans.proposal(blankIdOmittedDep, tools()).plan();
        assertEquals(0, normalized.steps().getLast().args().path("_fromPosition").asInt());

        // Duplicate step ID -> STEP_ID
        assertEquals("STEP_ID", assertThrows(AiProvider.Failure.class, () -> plans.proposal(envelopeWithGoal("""
                [{"id":"dup","tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"id":"dup","tool":"browser_open_in","arguments":{"browser":"brave"},"resultReference":{"source":"dup","kind":"videos","selection":"INDEX","index":1}}]
                """), tools())).diagnostic());

        // Contradictory dependsOn vs resultReference (explicit step mismatch) -> DEPENDENCY
        assertEquals("DEPENDENCY", assertThrows(AiProvider.Failure.class, () -> plans.proposal(envelopeWithGoal("""
                [{"id":"stepA","tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"id":"stepB","tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"id":"open","tool":"browser_open_in","arguments":{"browser":"brave"},"dependsOn":["stepA"],
                  "resultReference":{"source":"stepB","kind":"videos","selection":"INDEX","index":1}}]
                """), tools())).diagnostic());

        // Explicit id on step 0 + wrong dependsOn on step 1 -> DEPENDENCY
        assertEquals("DEPENDENCY", assertThrows(AiProvider.Failure.class, () -> plans.proposal(envelopeWithGoal("""
                [{"id":"lookup","tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},"dependsOn":["wrong"],
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """), tools())).diagnostic());

        // Recent source with non-empty dependsOn -> DEPENDENCY
        assertEquals("DEPENDENCY", assertThrows(AiProvider.Failure.class, () -> plans.proposal(envelopeWithGoal("""
                [{"id":"lookup","tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},"dependsOn":["lookup"],
                  "resultReference":{"source":"recent","kind":"videos","selection":"INDEX","index":1}}]
                """), tools())).diagnostic());

        // Self-dependency even with synthetic alias id="1" -> DEPENDENCY
        assertEquals("DEPENDENCY", assertThrows(AiProvider.Failure.class, () -> plans.proposal(envelopeWithGoal("""
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"id":"1","tool":"browser_open_in","arguments":{"browser":"brave"},"dependsOn":["1"],
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """), tools())).diagnostic());

        // Nonexistent dependency on single step -> DEPENDENCY
        assertEquals("DEPENDENCY", assertThrows(AiProvider.Failure.class, () -> plans.parse(
                envelope("[{\"tool\":\"get_system_metrics\",\"arguments\":{},\"dependsOn\":[\"missing\"]}]"), tools())).diagnostic());

        // Multiple possible result sources with ambiguous "previous" or omitted dependsOn -> DEPENDENCY
        assertEquals("DEPENDENCY", assertThrows(AiProvider.Failure.class, () -> plans.proposal(envelopeWithGoal("""
                [{"id":"s0","tool":"youtube_entities","arguments":{"query":"A"}},
                 {"id":"s1","tool":"youtube_entities","arguments":{"query":"B"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """), tools())).diagnostic());
        assertEquals("DEPENDENCY", assertThrows(AiProvider.Failure.class, () -> plans.proposal(envelopeWithGoal("""
                [{"id":"s0","tool":"youtube_entities","arguments":{"query":"A"}},
                 {"id":"s1","tool":"youtube_entities","arguments":{"query":"B"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"s0","kind":"videos","selection":"INDEX","index":1}}]
                """), tools())).diagnostic());
        // Disambiguated with both dependsOn and matching source across multiple lookups -> PASS
        var disambiguated = plans.proposal(envelopeWithGoal("""
                [{"id":"s0","tool":"youtube_entities","arguments":{"query":"A"}},
                 {"id":"s1","tool":"youtube_entities","arguments":{"query":"B"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},"dependsOn":["s0"],
                  "resultReference":{"source":"s0","kind":"videos","selection":"INDEX","index":1}}]
                """), tools()).plan();
        assertEquals(0, disambiguated.steps().getLast().args().path("_fromPosition").asInt());

        // Literal watch or external URL alongside resultReference -> REFERENCE_WITH_LITERAL_URL
        for (String badUrl : List.of("https://www.youtube.com/watch?v=abcdefghijk", "https://example.com/")) {
            assertEquals("REFERENCE_WITH_LITERAL_URL", assertThrows(AiProvider.Failure.class, () -> plans.proposal(envelopeWithGoal("""
                    [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                     {"tool":"browser_open_in","arguments":{"browser":"brave","url":"%s"},
                      "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                    """.formatted(badUrl)), tools())).diagnostic());
        }

        // Conflicting browser between goal and youtube_entities step -> BROWSER_IDENTITY_CONFLICT
        assertEquals("BROWSER_IDENTITY_CONFLICT", assertThrows(AiProvider.Failure.class, () -> plans.proposal(envelopeWithGoal("""
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima","browser":"edge"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """), tools())).diagnostic());
    }

    @Test void diagnosticShapeMarksUnionSchemaKeysWithoutLeakingUntrustedValues() {
        String raw = envelope("""
                [{"id":"s0","tool":"youtube_entities","arguments":{"query":"secret query value","custom-x":"hidden"}},
                 {"tool":"browser_open_in","dependsOn":["1"],"arguments":{"browser":"brave","query":"secret query value","url":""},"resultReference":{"source":"previous","selection":"INDEX","index":1}}]
                """);
        var shape = plans.diagnosticShape(raw, tools());
        String encoded = shape.toString();
        assertFalse(encoded.contains("secret"));
        assertFalse(encoded.contains("hidden"));
        assertFalse(encoded.contains("custom-x"));
        assertTrue(shape.path("steps").get(0).path("hasId").asBoolean());
        assertEquals(1, shape.path("steps").get(1).path("dependsOnCount").asInt());
        assertTrue(encoded.contains("<union:query>"));
        assertTrue(encoded.contains("<unknown>"));
    }

    @Test void openSiteNormalizesHomepageAndRejectsScopedOrForeignUrlHijack() {
        for (String site : List.of("youtube", "google")) {
            String withoutUrl = """
                    {"version":3,"requestType":"ACTION","message":"","goal":{
                      "action":"OPEN","browser":"brave","searchTarget":"",
                      "searchContext":"%s","output":"OPEN_SITE","allowOpenVideo":false,"allowPlayback":false,"ambiguous":false},
                     "steps":[{"tool":"browser_open_in","arguments":{"browser":"brave","url":""}}]}
                    """.formatted(site);
            var step = plans.proposal(withoutUrl, tools(), "mở " + site + " ở brave").plan().steps().getFirst();
            assertEquals("browser_open_in", step.code());
            assertEquals("brave", step.args().path("browser").asText());
            assertEquals("https://www." + site + ".com/", step.args().path("url").asText());
        }

        // Foreign watch URL or searchTarget contradiction in OPEN_SITE rejected
        String watchHijack = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN","browser":"brave","searchTarget":"",
                  "searchContext":"youtube","output":"OPEN_SITE","allowOpenVideo":false,"allowPlayback":false,"ambiguous":false},
                 "steps":[{"tool":"browser_open_in","arguments":{"browser":"brave","url":"https://www.youtube.com/watch?v=abcdefghijk"}}]}
                """;
        assertEquals("SEARCH_DESTINATION", assertThrows(AiProvider.Failure.class, () -> plans.proposal(watchHijack, tools())).diagnostic());
    }

    @Test void rejectsHallucinatedChannelSplitExtractedFromSearchPhraseWhilePreservingExplicitChannelLookup() {
        String request = "mở youtube ở brave và tìm trực tiếp game team đụt và phát video đầu tiên";
        // Reproduces exact Turn 3d067797 split: query="game", channel="team đụt"
        String split3d0 = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"trực tiếp game team đụt",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":true,"ambiguous":false},
                 "steps":[
                  {"tool":"youtube_entities","arguments":{"query":"game","channel":"team đụt"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave"},
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":true}
                ]}
                """;
        assertEquals("CHANNEL_SCOPE_CONFLICT",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(split3d0, tools(), request)).diagnostic());

        // Reproduces Turn a849db4c split: query="trực tiếp game team đụt", channel="game team đụt"
        String splitA84 = split3d0.replace("\"query\":\"game\",\"channel\":\"team đụt\"",
                "\"query\":\"trực tiếp game team đụt\",\"channel\":\"game team đụt\"");
        assertEquals("CHANNEL_SCOPE_CONFLICT",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(splitA84, tools(), request)).diagnostic());
    }

    @Test void toleratesGeminiIndexTitleEchoAndPropagatesPlaybackFlag() throws Exception {
        String followUpWithEchoTitle = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"Trực Tiếp Game Ep 2",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":[
                  {"tool":"browser_open_in","arguments":{"browser":"brave","limit":0,"percent":0,"query":"","url":""},
                   "resultReference":{"source":"recent","kind":"videos","selection":"INDEX","index":2,"title":"Trực Tiếp Game Ep 2"}}
                ]}
                """;
        var followStep = plans.proposal(followUpWithEchoTitle, tools(), "mở video thứ 2").plan().steps().getFirst();
        assertEquals("2", followStep.args().path("_select").asText());
        assertFalse(followStep.args().path("_playbackRequested").asBoolean());

        String playOmittedStepFlag = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"game team đụt",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":true,"ambiguous":false},
                 "steps":[
                  {"tool":"youtube_entities","arguments":{"query":"game team đụt"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave","url":""},
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}
                ]}
                """;
        var playSteps = plans.proposal(playOmittedStepFlag, tools(),
                "mở youtube ở brave và tìm trực tiếp game team đụt và phát video đầu tiên").plan().steps();
        assertEquals("trực tiếp game team đụt", playSteps.getFirst().args().path("query").asText());
        assertTrue(playSteps.getLast().args().path("_playbackRequested").asBoolean());

        String conflictingRandomTitle = followUpWithEchoTitle.replace("\"selection\":\"INDEX\",\"index\":2", "\"selection\":\"RANDOM\"");
        assertThrows(AiProvider.Failure.class, () -> plans.proposal(conflictingRandomTitle, tools()));
    }

    @Test void dropsRedundantBrowserLaunchStepMatchingPinnedGoalBrowser() {
        String request = "mở youtube ở brave và tìm Ghost of Tsushima và mở video đầu tiên";
        for (String openAppStep : List.of(
                "{\"tool\":\"open_application\",\"arguments\":{\"name\":\"brave\"}}",
                "{\"tool\":\"open_application\",\"arguments\":{\"appKey\":\"brave\"}}",
                "{\"tool\":\"open_application\",\"arguments\":{},\"applicationQuery\":\"Brave\"}",
                "{\"id\":\"\",\"tool\":\"open_application\",\"arguments\":{\"name\":\"  Brave Browser  \"}}",
                "{\"tool\":\"open_application\",\"arguments\":{\"name\":\"brave.exe\"}}")) {
            String proposal = envelopeWithGoal("""
                    [%s,
                     {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                     {"tool":"browser_open_in","arguments":{"browser":"brave"},
                      "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":false}]
                    """.formatted(openAppStep));
            var plan = plans.proposal(proposal, tools(), request).plan();
            assertEquals(2, plan.steps().size(), openAppStep);
            assertEquals("youtube_entities", plan.steps().get(0).code());
            assertEquals("browser_open_in", plan.steps().get(1).code());
            assertEquals("brave", plan.steps().get(1).args().path("browser").asText());
            assertEquals(0, plan.steps().get(1).args().path("_fromPosition").asInt(-1));
            assertEquals("1", plan.steps().get(1).args().path("_select").asText());
        }

        // Pinned chrome goal with invalid open_application {"appKey":"chrome"}
        String chromeRequest = "mở youtube ở chrome và tìm Ghost of Tsushima và mở video đầu tiên";
        String chromeProposal = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"chrome","searchTarget":"Ghost of Tsushima",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":[
                  {"tool":"open_application","arguments":{"appKey":"chrome"}},
                  {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                  {"tool":"browser_open_in","arguments":{"browser":"chrome"},
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":false}
                ]}
                """;
        var chromePlan = plans.proposal(chromeProposal, tools(), chromeRequest).plan();
        assertEquals(2, chromePlan.steps().size());
        assertEquals("chrome", chromePlan.steps().get(1).args().path("browser").asText());
        assertEquals(0, chromePlan.steps().get(1).args().path("_fromPosition").asInt(-1));
        assertEquals("1", chromePlan.steps().get(1).args().path("_select").asText());

        // Redundant open_application before recent browser_open_in follow-up
        String recentProposal = envelopeWithGoal("""
                [{"tool":"open_application","arguments":{"name":"brave"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"recent","kind":"videos","selection":"INDEX","index":2},"playbackRequested":false}]
                """);
        var recentPlan = plans.proposal(recentProposal, tools(), "mở video thứ 2 ở brave").plan();
        assertEquals(1, recentPlan.steps().size());
        assertEquals("browser_open_in", recentPlan.steps().getFirst().code());
        assertEquals("2", recentPlan.steps().getFirst().args().path("_select").asText());
        assertTrue(recentPlan.steps().getFirst().args().path("_recentVideo").asBoolean());
    }

    @Test void keepsOrRejectsNonRedundantOpenApplicationStepsFailClosed() {
        String request = "mở youtube ở brave và tìm Ghost of Tsushima và mở video đầu tiên";
        // Different app, different browser from goal, double suffix, extra/two fields, Java-owned key
        for (String badLaunch : List.of(
                "{\"tool\":\"open_application\",\"arguments\":{\"appKey\":\"notepad\"}}",
                "{\"tool\":\"open_application\",\"arguments\":{},\"applicationQuery\":\"vscode\"}",
                "{\"tool\":\"open_application\",\"arguments\":{\"name\":\"edge\"}}",
                "{\"tool\":\"open_application\",\"arguments\":{},\"applicationQuery\":\"Edge\"}",
                "{\"tool\":\"open_application\",\"arguments\":{\"name\":\"brave browser.exe\"}}",
                "{\"tool\":\"open_application\",\"arguments\":{\"name\":\"brave\",\"extra\":\"x\"}}",
                "{\"tool\":\"open_application\",\"arguments\":{\"appKey\":\"chrome\",\"name\":\"chrome\"}}",
                "{\"tool\":\"open_application\",\"arguments\":{\"applicationId\":\"brave\"}}")) {
            String proposal = envelopeWithGoal("""
                    [%s,
                     {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                     {"tool":"browser_open_in","arguments":{"browser":"brave"},
                      "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":false}]
                    """.formatted(badLaunch));
            assertThrows(AiProvider.Failure.class, () -> plans.proposal(proposal, tools(), request), badLaunch);
        }

        // open_application not at index 0
        for (String nonZeroPos : List.of(
                """
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"open_application","arguments":{"name":"brave"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """,
                """
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}},
                 {"tool":"open_application","arguments":{},"applicationQuery":"Brave"}]
                """)) {
            assertThrows(AiProvider.Failure.class,
                    () -> plans.proposal(envelopeWithGoal(nonZeroPos), tools(), request), nonZeroPos);
        }

        // Later step has dependsOn pointing to step 0
        for (String depToStep0 : List.of(
                """
                [{"id":"open0","tool":"open_application","arguments":{"name":"brave"}},
                 {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"},"dependsOn":["open0"]},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """,
                """
                [{"id":"open0","tool":"open_application","arguments":{},"applicationQuery":"Brave"},
                 {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"},"dependsOn":["open0"]},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """,
                """
                [{"tool":"open_application","arguments":{"name":"brave"}},
                 {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"},"dependsOn":["#0"]},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """,
                """
                [{"tool":"open_application","arguments":{"name":"brave"}},
                 {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},"dependsOn":["#0"],
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """)) {
            assertThrows(AiProvider.Failure.class,
                    () -> plans.proposal(envelopeWithGoal(depToStep0), tools(), request), depToStep0);
        }

        // Any explicit later dependency keeps step 0: dropping it would shift positional IDs (#1 -> #0), and here
        // "#1" (the lookup) would then point at browser_open_in itself. The kept launch step is rejected by the
        // pinned-browser policy instead of being normalized with a shifted dependency.
        assertEquals("BROWSER_NOT_PINNED", assertThrows(AiProvider.Failure.class, () -> plans.proposal(envelopeWithGoal("""
                [{"tool":"open_application","arguments":{},"applicationQuery":"Brave"},
                 {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},"dependsOn":["#1"],
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """), tools(), request)).diagnostic());

        // Empty goal.browser: valid applicationQuery step is kept; invalid arguments step is still rejected
        String emptyGoalValidApp = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"","searchTarget":"Ghost of Tsushima",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":[
                  {"tool":"open_application","arguments":{},"applicationQuery":"Brave"},
                  {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave"},
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}
                ]}
                """;
        var keptPlan = plans.proposal(emptyGoalValidApp, tools(), "tìm Ghost of Tsushima và mở video đầu tiên").plan();
        assertEquals(3, keptPlan.steps().size());
        assertEquals("open_application", keptPlan.steps().get(0).code());
        assertEquals(1, keptPlan.steps().get(2).args().path("_fromPosition").asInt(-1));

        String emptyGoalInvalidArg = emptyGoalValidApp.replace("\"arguments\":{},\"applicationQuery\":\"Brave\"",
                "\"arguments\":{\"name\":\"brave\"}");
        assertEquals("TOOL_ARGUMENTS@/steps/0/arguments",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(emptyGoalInvalidArg, tools(), request)).diagnostic());

        // Remaining browser_open_in uses a different browser from goal.browser
        String mismatchedOpenBrowser = envelopeWithGoal("""
                [{"tool":"open_application","arguments":{"name":"brave"}},
                 {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"edge"},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """);
        assertEquals("TOOL_ARGUMENTS@/steps/0/arguments",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(mismatchedOpenBrowser, tools(), request)).diagnostic());
        String mismatchedOpenWithValidApp = mismatchedOpenBrowser.replace("\"arguments\":{\"name\":\"brave\"}",
                "\"arguments\":{},\"applicationQuery\":\"Brave\"");
        assertEquals("BROWSER_NOT_PINNED",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(mismatchedOpenWithValidApp, tools(), request)).diagnostic());
    }

    @Test void hoistsNestedBrowserResultReferenceAndPlaybackToMatchTopLevel() {
        String request = "mở youtube ở brave và tìm Ghost of Tsushima và mở video đầu tiên";
        String canonical = envelopeWithGoal("""
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":false}]
                """);
        String nested = envelopeWithGoal("""
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave",
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":false}}]
                """);
        var expectedPlan = plans.proposal(canonical, tools(), request).plan();
        var hoistedPlan = plans.proposal(nested, tools(), request).plan();
        assertEquals(expectedPlan.steps().size(), hoistedPlan.steps().size());
        for (int i = 0; i < expectedPlan.steps().size(); i++) {
            assertEquals(expectedPlan.steps().get(i).code(), hoistedPlan.steps().get(i).code());
            assertEquals(expectedPlan.steps().get(i).args(), hoistedPlan.steps().get(i).args());
        }

        // Combined Deviation A + Deviation B normalizes to the identical canonical plan
        String combinedAB = envelopeWithGoal("""
                [{"tool":"open_application","arguments":{"name":"brave"}},
                 {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave",
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":false}}]
                """);
        var combinedPlan = plans.proposal(combinedAB, tools(), request).plan();
        assertEquals(expectedPlan.steps().size(), combinedPlan.steps().size());
        for (int i = 0; i < expectedPlan.steps().size(); i++) {
            assertEquals(expectedPlan.steps().get(i).args(), combinedPlan.steps().get(i).args());
        }

        // Nested playbackRequested boolean is respected when goal allows playback
        String allowPlayGoal = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"Ghost of Tsushima",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":true,"ambiguous":false},
                 "steps":[
                  {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave",
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":false}}
                ]}
                """;
        var playFalseArgs = plans.proposal(allowPlayGoal, tools(), request).plan().steps().getLast().args();
        assertFalse(playFalseArgs.has("_playbackRequested"));

        var playTrueArgs = plans.proposal(allowPlayGoal.replace("\"playbackRequested\":false", "\"playbackRequested\":true"),
                tools(), "mở youtube ở brave và tìm Ghost of Tsushima và phát video đầu tiên").plan().steps().getLast().args();
        assertTrue(playTrueArgs.path("_playbackRequested").asBoolean());
    }

    @Test void rejectsInvalidOrConflictingNestedResultReferenceAndLooseArgumentsFailClosed() {
        String request = "mở youtube ở brave và tìm Ghost of Tsushima và mở video đầu tiên";

        // Both step-level and nested resultReference -> fail closed (never merge)
        String duplicateRef = envelopeWithGoal("""
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave",
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":2}}]
                """);
        assertEquals("TOOL_ARGUMENTS@/steps/1/arguments",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(duplicateRef, tools(), request)).diagnostic());

        // Non-object nested resultReference (string) -> not hoisted -> RESULT_REFERENCE_REQUIRED
        String stringRef = envelopeWithGoal("""
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave","resultReference":"previous"}}]
                """);
        assertEquals("RESULT_REFERENCE_REQUIRED@/steps/1/resultReference",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(stringRef, tools(), request)).diagnostic());

        // Loose selector fields inside arguments -> not hoisted -> RESULT_REFERENCE_REQUIRED
        for (String looseArgs : List.of(
                "{\"browser\":\"brave\",\"selection\":\"TITLE\",\"title\":\"Ghost of Tsushima Part 1\"}",
                "{\"browser\":\"brave\",\"source\":\"previous\",\"kind\":\"videos\",\"selection\":\"INDEX\",\"index\":1}")) {
            String proposal = envelopeWithGoal("""
                    [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                     {"tool":"browser_open_in","arguments":%s}]
                    """.formatted(looseArgs));
            assertEquals("RESULT_REFERENCE_REQUIRED@/steps/1/resultReference",
                    assertThrows(AiProvider.Failure.class, () -> plans.proposal(proposal, tools(), request)).diagnostic(), looseArgs);
        }

        // Nested playbackRequested:true with goal.allowPlayback:false -> rejected with PLAYBACK_NOT_REQUESTED
        String forbiddenPlayback = envelopeWithGoal("""
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave",
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1},"playbackRequested":true}}]
                """);
        assertEquals("PLAYBACK_NOT_REQUESTED",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(forbiddenPlayback, tools(), request)).diagnostic());

        // Nested resultReference on non-browser_open_in tool -> never hoisted
        String otherToolNested = envelopeWithGoal("""
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima",
                  "resultReference":{"source":"recent","kind":"channel","selection":"channel"}}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}]
                """);
        assertEquals("TOOL_ARGUMENTS@/steps/0/arguments",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(otherToolNested, tools(), request)).diagnostic());

        // Nested resultReference paired with literal watch URL -> REFERENCE_WITH_LITERAL_URL
        String literalWatchUrl = envelopeWithGoal("""
                [{"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                 {"tool":"browser_open_in","arguments":{"browser":"brave","url":"https://www.youtube.com/watch?v=abcdefghijk",
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}}]
                """);
        assertEquals("REFERENCE_WITH_LITERAL_URL",
                assertThrows(AiProvider.Failure.class, () -> plans.proposal(literalWatchUrl, tools(), request)).diagnostic());
    }

    @Test void diagnosticShapeLabelsNestedResultReferenceWithoutLeakingValues() {
        String deviationB = envelopeWithGoal("""
                [{"tool":"youtube_entities","arguments":{"query":"fixture-secret-query"}},
                 {"tool":"browser_open_in","arguments":{
                  "browser":"brave",
                  "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1,"title":"fixture-secret-title"},
                  "playbackRequested":false,
                  "otherUnknown":"fixture-secret-other"}}]
                """);
        var shape = plans.diagnosticShape(deviationB, tools());
        var fields = shape.path("steps").get(1).path("argumentFields");
        var fieldList = new ArrayList<String>();
        fields.forEach(node -> fieldList.add(node.asText()));
        assertEquals(List.of("browser", "<nested:resultReference>", "<union:playbackRequested>", "<unknown>"), fieldList);

        String encoded = shape.toString();
        assertTrue(encoded.contains("<nested:resultReference>"));
        for (String leaked : List.of("fixture-secret", "brave", "previous", "INDEX", "otherUnknown")) {
            assertFalse(encoded.contains(leaked), "Diagnostic shape leaked: " + leaked);
        }
    }

    @Test void diagnosticShapeClassifiesVersionWithoutLeakingValuesAndPreprocessesLikeParse() {
        record Case(String jsonField, String expectedLabel) {}
        var cases = List.of(
                new Case("", "<absent>"),
                new Case("\"version\":null,", "<null>"),
                new Case("\"version\":0,", "<int:0>"),
                new Case("\"version\":2,", "<int:2>"),
                new Case("\"version\":3,", "<int:3>"),
                new Case("\"version\":4,", "<int:4>"),
                new Case("\"version\":99,", "<int:99>"),
                new Case("\"version\":-1,", "<int:out-of-range>"),
                new Case("\"version\":100,", "<int:out-of-range>"),
                new Case("\"version\":2147483648,", "<int:out-of-range>"),
                new Case("\"version\":3.0,", "<float:integral>"),
                new Case("\"version\":3.5,", "<float>"),
                new Case("\"version\":\"3\",", "<string:digits>"),
                new Case("\"version\":\" 3 \",", "<string:digits>"),
                new Case("\"version\":\"v3\",", "<string>"),
                new Case("\"version\":\"\",", "<string>"),
                new Case("\"version\":\"   \",", "<string>"),
                new Case("\"version\":true,", "<boolean>"),
                new Case("\"version\":{},", "<object>"),
                new Case("\"version\":[],", "<array>")
        );
        for (var tc : cases) {
            String raw = "{%s\"requestType\":\"ACTION\",\"message\":\"\",\"steps\":[]}".formatted(tc.jsonField());
            var shape = plans.diagnosticShape(raw, tools());
            assertEquals(tc.expectedLabel(), shape.path("version").asText(), tc.jsonField());
            var fieldOrder = new ArrayList<String>();
            shape.fieldNames().forEachRemaining(fieldOrder::add);
            assertEquals(List.of("version", "requestType", "steps"), fieldOrder, tc.jsonField());
        }

        String secretVersion = "{\"version\":\"fixture-secret-version\",\"requestType\":\"ACTION\",\"message\":\"\",\"steps\":[]}";
        var secretShape = plans.diagnosticShape(secretVersion, tools());
        assertEquals("<string>", secretShape.path("version").asText());
        assertFalse(secretShape.toString().contains("fixture-secret"));

        String fenced = """
                ```json
                {"version":"3","requestType":"ACTION","message":"","steps":[
                  {"tool":"youtube_entities","arguments":{"query":"fixture-query"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave"},
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}
                ]}
                ```
                """;
        var fencedShape = plans.diagnosticShape(fenced, tools());
        assertEquals(
                "{\"version\":\"<string:digits>\",\"requestType\":\"ACTION\",\"steps\":[{\"tool\":\"youtube_entities\",\"argumentFields\":[\"query\"]},{\"tool\":\"browser_open_in\",\"argumentFields\":[\"browser\"],\"reference\":\"previous\"}]}",
                fencedShape.toString());

        String repaired = "{\"version\":3,\"requestType\":\"ACTION\",\"message\":\"\",\"steps\":[]";
        assertEquals("<int:3>", plans.diagnosticShape(repaired, tools()).path("version").asText());

        for (String broken : Arrays.asList("{not-json", null)) {
            var invalidShape = plans.diagnosticShape(broken, tools());
            assertEquals("invalid", invalidShape.path("parse").asText());
            assertFalse(invalidShape.has("version"));
        }
    }

    @Test void versionAcceptsOnlyExactNumericStringsTwoAndThree() {
        String template = """
                {%s"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"Ghost of Tsushima",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":[
                  {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave"},
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}
                ]}
                """;
        var v3StringPlan = plans.proposal(template.formatted("\"version\":\"3\","), tools()).plan();
        assertEquals(2, v3StringPlan.steps().size());

        String v2Legacy = """
                {"version":"2","requestType":"ACTION","message":"","steps":[{
                  "tool":"browser_open_in","arguments":{},
                  "resultReference":{"source":"recent","selection":"INDEX","index":2}
                }]}
                """;
        assertEquals("2", plans.parse(v2Legacy, tools()).plan().steps().getFirst().args().path("_select").asText());

        for (String badVersion : List.of(
                "\" 3\"", "\"3 \"", "\"03\"", "\"+3\"", "\"3.0\"", "\"4\"", "\"v3\"", "\"\"",
                "3.0", "4", "null", "true", "{}", "[]")) {
            assertEquals("VERSION@/version",
                    assertThrows(AiProvider.Failure.class,
                            () -> plans.proposal(template.formatted("\"version\":" + badVersion + ","), tools())).diagnostic(),
                    badVersion);
        }
        for (String nonCurrentVersion : List.of("", "\"version\":2,", "\"version\":\"2\",")) {
            assertEquals("CURRENT_GOAL_CONTRACT_REQUIRED",
                    assertThrows(AiProvider.Failure.class,
                            () -> plans.proposal(template.formatted(nonCurrentVersion), tools())).diagnostic(),
                    nonCurrentVersion);
        }
    }

    @Test void normalizesExactStringVersionThreeEndToEndAndPreservesDiagnosticShape() {
        String template = """
                {"version":%s,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"Ghost of Tsushima",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":[
                  {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave"},
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":2}}
                ]}
                """;
        String request = "mở youtube ở brave và tìm Ghost of Tsushima rồi mở video thứ 2";
        var numericPlan = plans.proposal(template.formatted("3"), tools(), request).plan();
        var stringPlan = plans.proposal(template.formatted("\"3\""), tools(), request).plan();

        assertEquals(2, stringPlan.steps().size());
        assertEquals("2", stringPlan.steps().get(1).args().path("_select").asText());
        assertEquals(0, stringPlan.steps().get(1).args().path("_fromPosition").asInt(-1));
        for (int i = 0; i < numericPlan.steps().size(); i++) {
            assertEquals(numericPlan.steps().get(i).code(), stringPlan.steps().get(i).code());
            assertEquals(numericPlan.steps().get(i).args(), stringPlan.steps().get(i).args());
        }

        assertEquals("<string:digits>",
                plans.diagnosticShape(template.formatted("\"3\""), tools()).path("version").asText());
        assertEquals(3, SemanticPrompt.VERSION);
        assertTrue(SemanticPrompt.SYSTEM.contains("\"version\": 3 as a JSON number"));
    }

    @Test void derivesMinimalGoalForRecentVideoFollowUpsWithoutGoal() {
        record Case(String goalPrefix, String argsJson, String refJson, String expectedBrowser, boolean inheritBrowser,
                    String expectedSelect, String request) {}
        var cases = List.of(
                new Case("", "{\"browser\":\"brave\"}",
                        "{\"source\":\"recent\",\"kind\":\"videos\",\"selection\":\"INDEX\",\"index\":4}",
                        "brave", false, "4", "mở video thứ 4"),
                new Case("\"goal\":null,", "{}",
                        "{\"source\":\"recent\",\"selection\":\"INDEX\",\"index\":4}",
                        "", true, "4", "mở lại video thứ 4"),
                new Case("", "{\"browser\":\"brave\"}",
                        "{\"source\":\"recent\",\"kind\":\"videos\",\"selection\":\"TITLE\",\"title\":\"#10\"}",
                        "brave", false, "title:#10", "mở video có tiêu đề số 10"),
                new Case("", "{\"browser\":\"brave\"}",
                        "{\"source\":\"recent\",\"kind\":\"videos\",\"selection\":\"TITLE\",\"title\":\"10\"}",
                        "brave", false, "title:10", "mở video có tiêu đề 10"),
                new Case("", "{\"browser\":\"brave\"}",
                        "{\"source\":\"recent\",\"kind\":\"videos\",\"selection\":\"RANDOM\"}",
                        "brave", false, "random", "mở ngẫu nhiên một video")
        );

        for (var tc : cases) {
            String raw = """
                    {"version":3,"requestType":"ACTION","message":"",%s"steps":[{
                      "tool":"browser_open_in","arguments":%s,"resultReference":%s
                    }]}
                    """.formatted(tc.goalPrefix(), tc.argsJson(), tc.refJson());
            var decision = plans.proposal(raw, tools(), tc.request());
            assertEquals(1, decision.plan().steps().size(), tc.expectedSelect());
            var step = decision.plan().steps().getFirst();
            assertEquals("browser_open_in", step.code());
            assertTrue(step.args().path("_recentVideo").asBoolean());
            assertEquals(tc.expectedSelect(), step.args().path("_select").asText());
            assertFalse(step.args().has("_playbackRequested"));
            assertEquals(tc.inheritBrowser(), step.args().path("_inheritBrowser").asBoolean());

            var goal = decision.goal();
            assertNotNull(goal);
            assertEquals("OPEN_VIDEO", goal.path("action").asText());
            assertEquals("OPEN_VIDEO", goal.path("output").asText());
            assertEquals(tc.expectedBrowser(), goal.path("browser").asText());
            assertFalse(goal.path("ambiguous").asBoolean());
            assertEquals("", goal.path("searchTarget").asText());
            assertFalse(goal.path("allowPlayback").asBoolean());
            assertEquals("youtube", goal.path("searchContext").asText());
            assertTrue(goal.path("allowOpenVideo").asBoolean());
        }

        // Follow-up with explicit valid goal (including allowPlayback:true) behaves unchanged
        String explicitGoal = """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":true,"ambiguous":false},
                 "steps":[{
                   "tool":"browser_open_in","arguments":{"browser":"brave"},
                   "resultReference":{"source":"recent","kind":"videos","selection":"INDEX","index":4},
                   "playbackRequested":true
                 }]}
                """;
        var explicitDecision = plans.proposal(explicitGoal, tools(), "phát video thứ 4");
        assertTrue(explicitDecision.goal().path("allowPlayback").asBoolean());
        assertEquals("4", explicitDecision.plan().steps().getFirst().args().path("_select").asText());
        assertTrue(explicitDecision.plan().steps().getFirst().args().path("_playbackRequested").asBoolean());

        assertEquals(3, SemanticPrompt.VERSION);
        assertTrue(SemanticPrompt.SYSTEM.contains("For explicit follow-ups on recentVideoList still include the full goal object"));
    }

    @Test void rejectsMissingOrInvalidGoalForNonEligiblePlans() {
        List<String> rejected = List.of(
                // playbackRequested:true must never self-grant allowPlayback via derived goal
                """
                {"version":3,"requestType":"ACTION","message":"","steps":[{
                  "tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"recent","kind":"videos","selection":"INDEX","index":4},
                  "playbackRequested":true
                }]}
                """,
                // Multi-step fresh search + previous open without goal
                """
                {"version":3,"requestType":"ACTION","message":"","steps":[
                  {"tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}},
                  {"tool":"browser_open_in","arguments":{"browser":"brave"},
                   "resultReference":{"source":"previous","kind":"videos","selection":"INDEX","index":1}}
                ]}
                """,
                // Single-step youtube_entities without goal
                """
                {"version":3,"requestType":"ACTION","message":"","steps":[{
                  "tool":"youtube_entities","arguments":{"query":"Ghost of Tsushima"}
                }]}
                """,
                // Recent channel open (not videos) without goal
                """
                {"version":3,"requestType":"ACTION","message":"","steps":[{
                  "tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"recent","kind":"channel","selection":"channel"}
                }]}
                """,
                // Different tool without goal
                """
                {"version":3,"requestType":"ACTION","message":"","steps":[{
                  "tool":"get_system_metrics","arguments":{}
                }]}
                """,
                // Wrong-type goal ("x" and []) even on eligible recent follow-up
                """
                {"version":3,"requestType":"ACTION","message":"","goal":"x","steps":[{
                  "tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"recent","kind":"videos","selection":"INDEX","index":4}
                }]}
                """,
                """
                {"version":3,"requestType":"ACTION","message":"","goal":[],"steps":[{
                  "tool":"browser_open_in","arguments":{"browser":"brave"},
                  "resultReference":{"source":"recent","kind":"videos","selection":"INDEX","index":4}
                }]}
                """
        );
        for (String bad : rejected) {
            assertEquals("GOAL_REQUIRED@/goal",
                    assertThrows(AiProvider.Failure.class, () -> plans.proposal(bad, tools())).diagnostic(),
                    bad);
        }
    }

    private static String envelopeWithGoal(String steps) {
        return """
                {"version":3,"requestType":"ACTION","message":"","goal":{
                  "action":"OPEN_VIDEO","browser":"brave","searchTarget":"Ghost of Tsushima",
                  "searchContext":"youtube","output":"OPEN_VIDEO","allowOpenVideo":true,"allowPlayback":false,"ambiguous":false},
                 "steps":%s}
                """.formatted(steps);
    }
}

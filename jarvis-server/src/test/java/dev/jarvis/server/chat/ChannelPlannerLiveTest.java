package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import dev.jarvis.server.JarvisServerApplication;
import dev.jarvis.server.tools.ToolRegistry;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.nio.file.*;
import java.util.*;

@EnabledIfEnvironmentVariable(named="NEXA_CHANNEL_LIVE",matches="true")
@SpringBootTest(classes=JarvisServerApplication.class,webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,useMainMethod=SpringBootTest.UseMainMethod.ALWAYS,
 properties={"jarvis.ai.qwen.enabled=true"})
class ChannelPlannerLiveTest {
    static final String SCHEMA="semantic_live_"+UUID.randomUUID().toString().replace("-","");
    @DynamicPropertySource static void postgres(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("JARVIS_TEST_DB_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));
        r.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);
    }
    @Autowired QwenCloudProvider qwen;
    @Autowired ToolRegistry registry;
    @Autowired SemanticPlans plans;
    @Autowired ObjectMapper json;

    @Test void evaluateAuthorizedSyntheticCasesWithoutDispatch() throws Exception {
        var results=json.createArrayNode();
        int calls=0,totalTokens=0;
        String catalog=plans.catalog(registry.list()).toString();
        for (String line : Files.readAllLines(Path.of("../tests/command-intelligence/channel-planner-holdout.tsv"))) {
            if (line.isBlank() || line.startsWith("#")) continue;
            if (calls >= 4) throw new IllegalStateException("Live holdout budget exceeded");
            String[] fields = line.split("\\|",3);
            var row = results.addObject().put("model",fields[0]).put("expected",fields[1]).put("synthetic",fields[2])
                    .put("schema",SemanticPrompt.VERSION).put("hash",SemanticPrompt.digest(catalog)).put("catalogBytes",ChatText.bytes(catalog));
            long started = System.nanoTime();
            calls++;
            try {
                var context=json.createObjectNode().put("request",fields[2]).put("reviewAfterVerifiedTools",false);
                row.put("contextBytes",ChatText.bytes(context.toString()));
                var reply=qwen.interpret(fields[0],List.of(new AiProvider.ContextMessage("user",context.toString())),catalog);
                row.put("finish",reply.finishReason()).put("syntheticProposal",reply.text());
                if(reply.usage()!=null) {
                    row.set("usage",json.valueToTree(reply.usage()));
                    totalTokens+=reply.usage().inputTokens()+reply.usage().outputTokens();
                }
                var decision=plans.parse(reply.text(),registry.list());
                row.put("valid",true).put("type",decision.type());
                boolean correct = decision.type().equals("CLARIFICATION") && fields[1].equals("AMBIGUOUS");
                if (decision.plan()!=null && decision.plan().steps().size()==2) {
                    var search=decision.plan().steps().getFirst();
                    var open=decision.plan().steps().getLast();
                    String expected = fields[1].equals("OTHER") ? "Xưởng Mộc Xanh" : "Trực Tiếp Game";
                    boolean target = fields[1].equals("QUERY") ? search.args().path("query").asText().equalsIgnoreCase("game xây dựng")
                        : search.args().path("channel").asText().equalsIgnoreCase(expected) && search.args().path("view").asText().equals("uploads");
                    correct = search.code().equals("youtube_entities") && target && open.code().equals("browser_open_in")
                        && open.args().path("browser").asText().equals("brave") && open.args().path("_select").asText().equals("1")
                        && open.args().path("_playbackRequested").asBoolean();
                }
                row.put("correct",correct);
            } catch(AiProvider.Failure failure) {
                row.put("error",failure.code()).put("diagnostic",failure.diagnostic());
            }
            row.put("latencyMs",(System.nanoTime()-started)/1000000);
            System.out.println("SEMANTIC_LIVE "+row);
            Files.writeString(Path.of("target/channel-planner-holdout.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(results));
        }
        System.out.println("SEMANTIC_EVALUATION_CALLS="+calls+" TOKENS="+totalTokens);
        org.junit.jupiter.api.Assertions.assertTrue(java.util.stream.StreamSupport.stream(results.spliterator(),false)
            .allMatch(row -> row.path("correct").asBoolean()), "Semantic evaluation failed; inspect saved proposals.");
    }
}

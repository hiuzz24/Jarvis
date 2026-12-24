package dev.jarvis.server.chat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@org.springframework.boot.test.context.SpringBootTest(classes=dev.jarvis.server.JarvisServerApplication.class,
    webEnvironment=org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT,
    useMainMethod=org.springframework.boot.test.context.SpringBootTest.UseMainMethod.ALWAYS)
@Import(CommandIssues.class)
@EnabledIfEnvironmentVariable(named="JARVIS_TEST_DB_URL",matches="jdbc:postgresql:.+")
class CommandIssuesPersistenceTest {
    private static final String SCHEMA="issues_"+UUID.randomUUID().toString().replace("-","");
    @DynamicPropertySource static void database(DynamicPropertyRegistry r) {
        String url=System.getenv("JARVIS_TEST_DB_URL");
        r.add("spring.datasource.url",()->url+(url.contains("?")?"&":"?")+"currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));
        r.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);
    }
    @Autowired JdbcClient jdbc; @Autowired CommandIssues issues;
    private final UUID owner=UUID.randomUUID(),conversation=UUID.randomUUID(),deviceA=UUID.randomUUID(),deviceB=UUID.randomUUID();
    private void seed() {
        assertTrue(jdbc.sql("SELECT current_schema()").query(String.class).single().startsWith("issues_"));
        jdbc.sql("INSERT INTO users(id,username,password_hash) VALUES (?,'fixture-issue-owner','fixture-not-a-credential')").param(owner).update();
        jdbc.sql("INSERT INTO conversations(id,owner_id,title) VALUES (?,?,'Synthetic issues')").params(conversation,owner).update();
        for(var d:List.of(deviceA,deviceB))jdbc.sql("INSERT INTO devices(id,owner_id,name,revoked_at) VALUES (?,?,'Fixture device',clock_timestamp())").params(d,owner).update();
    }
    private UUID request(String status,String decision,UUID device,String error,String diagnostic) {
        UUID id=UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO ai_requests(id,conversation_id,client_request_id,provider,model,device_id,cloud_consent,cloud_scope,status,
                decision_type,error_code,failure_diagnostic,failure_tools)
            VALUES (?,?,?,'deepseek','deepseek-flash',?,true,'{}',?,?,?,?, 'site_search')
            """).param(id).param(conversation).param(UUID.randomUUID()).param(device).param(status).param(decision).param(error).param(diagnostic).update();
        jdbc.sql("INSERT INTO messages(id,conversation_id,request_id,kind,content) VALUES (?,?,?,'USER','mở https://example.invalid/private-fixture')")
            .params(UUID.randomUUID(),conversation,id).update();return id;
    }
    @Test void migrationAndWorkflowPreserveHistoryOwnerDeviceBoundariesAndIntentionalOutcomes() {
        seed();
        assertTrue(jdbc.sql("SELECT EXISTS(SELECT 1 FROM flyway_schema_history WHERE success AND version='25')")
                .query(Boolean.class).single());
        UUID a=request("FAILED",null,deviceA,"SEMANTIC_PROPOSAL_INVALID","GOAL_BROWSER");
        UUID b=request("FAILED",null,deviceA,"SEMANTIC_PROPOSAL_INVALID","GOAL_BROWSER");
        request("FAILED",null,deviceB,"SEMANTIC_PROPOSAL_INVALID","GOAL_BROWSER");
        UUID ok=request("SUCCEEDED","CHAT",deviceA,null,null);
        request("SUCCEEDED","NO_ACTION",deviceA,null,null);request("SUCCEEDED","CLARIFICATION",deviceA,null,null);
        request("CANCELLED",null,deviceA,null,null);
        UUID denied=request("FAILED","ACTION",deviceA,"TOOL_DENIED",null);UUID tr=UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO tool_requests(id,owner_id,device_id,tool_id,idempotency_key,arguments,status)
            VALUES (?,?,?,(SELECT id FROM tools WHERE code='site_search'),?,'{}','DENIED')
            """).params(tr,owner,deviceA,UUID.randomUUID()).update();
        jdbc.sql("UPDATE ai_requests SET tool_request_id=? WHERE id=?").params(tr,denied).update();
        var all=issues.list(owner,null,30,false);assertEquals(7,all.occurrenceCount());
        assertTrue(all.performance().stream().anyMatch(p -> p.succeeded()>0));
        assertTrue(issues.list(UUID.randomUUID(),null,30,false).performance().isEmpty());
        assertEquals(6,issues.list(owner,deviceA,30,false).occurrenceCount());
        assertTrue(issues.list(UUID.randomUUID(),null,30,false).groups().isEmpty());
        assertThrows(ResponseStatusException.class,()->issues.list(UUID.randomUUID(),deviceA,30,false));
        assertEquals(1,all.groups().stream().filter(g->g.count()==2).count());
        assertTrue(all.groups().stream().flatMap(g->g.samples().stream()).noneMatch(s->s.command().contains("example.invalid")));
        for(String category:List.of("FAILED","DENIED","CANCELLED","UNSUPPORTED","CLARIFICATION"))assertTrue(all.groups().stream().anyMatch(g->g.category().equals(category)),category);
        issues.report(owner,ok);assertEquals(8,issues.list(owner,null,30,false).occurrenceCount());
        assertTrue(issues.list(owner,null,30,false).groups().stream().anyMatch(g->g.category().equals("OWNER_REPORTED")));
        assertThrows(ResponseStatusException.class,()->issues.review(owner,List.of(ok,UUID.randomUUID()),true));
        assertTrue(jdbc.sql("SELECT issue_reviewed_at IS NULL FROM ai_requests WHERE id=?").param(ok).query(Boolean.class).single(), "Mixed-ID batch must roll back atomically");
        issues.review(owner,List.of(a,b),true);assertEquals(6,issues.list(owner,null,30,false).occurrenceCount());
        assertEquals(8,issues.list(owner,null,30,true).occurrenceCount());
        assertEquals(issues.list(owner,null,30,true).performance(),issues.list(owner,null,30,false).performance());
        assertEquals(2,issues.list(owner,null,30,true).groups().stream().mapToInt(CommandIssues.Group::reviewedCount).sum());
        assertEquals("FAILED",jdbc.sql("SELECT status FROM ai_requests WHERE id=?").param(a).query(String.class).single());
        assertEquals("SUCCEEDED",jdbc.sql("SELECT status FROM ai_requests WHERE id=?").param(ok).query(String.class).single());
        assertThrows(ResponseStatusException.class,()->issues.report(UUID.randomUUID(),ok));
        assertThrows(ResponseStatusException.class,()->issues.review(owner,List.of(a,a),true));
        issues.review(owner,List.of(a,b),false);assertEquals(8,issues.list(owner,null,30,false).occurrenceCount());
        issues.review(owner,List.of(a,b),true);
        request("FAILED",null,deviceA,"SEMANTIC_PROPOSAL_INVALID","GOAL_BROWSER");
        assertEquals(7,issues.list(owner,null,30,false).occurrenceCount(), "A new occurrence is visible even after prior ones were reviewed");
        assertEquals(9,issues.list(owner,null,30,true).occurrenceCount());
        assertThrows(ResponseStatusException.class,()->issues.list(owner,null,0,false));
        assertThrows(ResponseStatusException.class,()->issues.list(owner,null,91,false));
        var store=new ChatStore(jdbc,org.mockito.Mockito.mock(dev.jarvis.server.tools.ToolHistory.class));
        store.failureDetails(a,"UNKNOWN_FIELD@/private_field_name",dev.jarvis.shared.protocol.AgentProtocol.mapper().createObjectNode());
        assertEquals("UNKNOWN_FIELD",jdbc.sql("SELECT failure_diagnostic FROM ai_requests WHERE id=?").param(a).query(String.class).single());
        store.promptMetadata(ok,"a".repeat(64),"catalog-fixture");
        assertEquals("a".repeat(64),jdbc.sql("SELECT prompt_digest FROM ai_requests WHERE id=?").param(ok).query(String.class).single());
        assertEquals(FailureDetails.fingerprint("catalog-fixture"),jdbc.sql("SELECT catalog_digest FROM ai_requests WHERE id=?").param(ok).query(String.class).single());
        store.decision(ok,"CHAT");assertThrows(IllegalArgumentException.class,()->store.decision(ok,"private"));
        jdbc.sql("""
            INSERT INTO ai_requests(id,conversation_id,client_request_id,provider,model,cloud_consent,cloud_scope,status,decision_type)
            SELECT md5('limit-id-'||i)::uuid,?,md5('limit-key-'||i)::uuid,'deepseek','deepseek-flash',true,'{}','SUCCEEDED','NO_ACTION'
            FROM generate_series(1,1001) i
            """).param(conversation).update();
        var bounded=issues.list(owner,null,30,false);assertTrue(bounded.truncated());assertEquals(1000,bounded.occurrenceCount());

    }
}

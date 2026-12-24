package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.server.tools.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;
import java.time.OffsetDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real migrated PostgreSQL; no provider, Agent, microphone or production schema. */
@EnabledIfEnvironmentVariable(named="JARVIS_TEST_DB_URL",matches="jdbc:postgresql:.+")
class TaskHistoryNativeTest {
    static JdbcClient jdbc;
    static final ObjectMapper JSON=new ObjectMapper();
    static final UUID OWNER=UUID.randomUUID();
    ToolHistory tools; TaskHistory tasks; ChatStore chats; LoopStore loops;
    UUID conversation,device,id;
    @BeforeAll static void database() {
        String schema="history_"+UUID.randomUUID().toString().replace("-","");
        String url=System.getenv("JARVIS_TEST_DB_URL");
        var ds=new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,
                System.getenv("JARVIS_TEST_DB_USER"),System.getenv("JARVIS_TEST_DB_PASSWORD"));
        Flyway.configure().dataSource(ds).schemas(schema).defaultSchema(schema).load().migrate();
        jdbc=JdbcClient.create(ds);
        jdbc.sql("INSERT INTO users(id,username,password_hash) VALUES (?,'history-fixture','synthetic')").param(OWNER).update();
    }
    @BeforeEach void seed() {
        tools=mock(ToolHistory.class);tasks=new TaskHistory(jdbc,JSON,tools);chats=new ChatStore(jdbc,tools);loops=new LoopStore(jdbc,JSON);
        conversation=UUID.randomUUID();device=UUID.randomUUID();
        jdbc.sql("INSERT INTO conversations(id,owner_id,title) VALUES (?,?,'Synthetic history')").params(conversation,OWNER).update();
        jdbc.sql("INSERT INTO devices(id,owner_id,name,credential_hash) VALUES (?,?,'Synthetic device',?)").params(device,OWNER,UUID.randomUUID().toString().replace("-","").repeat(2)).update();
        id=chats.enqueue(conversation,UUID.randomUUID(),"deepseek","deepseek-flash",device,"Synthetic task",true,null);
        loops.create(chats.find(id).orElseThrow(),Set.of("uia_snapshot"));
    }
    @Test void readsNativeProgressAndVisibleReplyWithoutModelContext() {
        loops.append(id,"assistant","PRIVATE_MODEL_CONTEXT",null,null);
        jdbc.sql("UPDATE loop_runs SET state='THINKING' WHERE request_id=?").param(id).update();
        var running=tasks.view(OWNER,id);
        assertEquals("RUNNING",running.state());assertEquals(conversation,running.conversationId());
        assertEquals("Synthetic task",running.input());assertNull(running.result());assertTrue(running.steps().isEmpty());
        chats.message(id,conversation,"REPLY","Visible result");
        jdbc.sql("UPDATE loop_runs SET state='COMPLETED' WHERE request_id=?").param(id).update();
        var done=tasks.view(OWNER,id);assertEquals("SUCCEEDED",done.state());assertEquals("Visible result",done.result());
        assertFalse(done.toString().contains("PRIVATE_MODEL_CONTEXT"));verifyNoInteractions(tools);
    }
    @Test void rejectsForeignOwnerAndMissingTaskBeforeChildLookup() {
        assertEquals(404,assertThrows(ResponseStatusException.class,()->tasks.view(UUID.randomUUID(),id)).getStatusCode().value());
        assertEquals(404,assertThrows(ResponseStatusException.class,()->tasks.view(OWNER,UUID.randomUUID())).getStatusCode().value());
        verifyNoInteractions(tools);
    }
    @Test void undisbursedInvalidCallNeverClaimsVerificationOrExportsRawArguments() {
        var args=JSON.createObjectNode().put("privateValue","DO_NOT_PROJECT");
        loops.add(id,new NativeToolCall("invalid","uia_snapshot",args.toString(),args,null),0,"fixture","fixture");
        loops.finish(id,loops.calls(id).getFirst(),JSON.createObjectNode().put("status","failed").put("data","RAW_RECEIPT"));
        var step=tasks.view(OWNER,id).steps().getFirst();
        assertEquals("NOT_VERIFIED",step.state());assertTrue(step.arguments().isEmpty());assertNull(step.verifiedResult());
        assertEquals(step.id(),tasks.view(OWNER,id).steps().getFirst().id());verifyNoInteractions(tools);
    }
    @Test void linkedCallsUseOwnerScopedPublicLedgerInsteadOfPersistedTemporaryReceipt() {
        UUID request=UUID.randomUUID();
        jdbc.sql("INSERT INTO tool_requests(id,owner_id,device_id,tool_id,idempotency_key,arguments,status) SELECT ?,?,?,id,?,'{}','SUCCEEDED' FROM tools WHERE code='uia_snapshot'")
                .params(request,OWNER,device,UUID.randomUUID()).update();
        var args=JSON.createObjectNode();loops.add(id,new NativeToolCall("snapshot","uia_snapshot","{}",args,null),0,"fixture","fixture");
        jdbc.sql("UPDATE loop_calls SET tool_request_id=?,state='FINAL',result=CAST(? AS jsonb) WHERE request_id=?")
                .params(request,"{\"data\":\"EXPIRED_PRIVATE_SCREEN\",\"status\":\"verified\"}",id).update();
        var now=OffsetDateTime.now();
        when(tools.detail(OWNER,request)).thenReturn(new ToolHistory.View(request,device,"Fixture","uia_snapshot",args,"LOW",ToolState.SUCCEEDED,null,now,now,null,new ToolHistory.Execution(now,now,now,null),false,null));
        var step=tasks.view(OWNER,id).steps().getFirst();assertEquals("SUCCEEDED",step.state());assertNull(step.verifiedResult());
        verify(tools).detail(OWNER,request);assertFalse(step.toString().contains("EXPIRED_PRIVATE_SCREEN"));
    }
}

package dev.jarvis.server.tools;

import dev.jarvis.server.JarvisServerApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Concurrent synthetic DB transactions only; no Agent/Windows or provider calls. */
@EnabledIfEnvironmentVariable(named="JARVIS_TEST_DB_URL", matches="jdbc:postgresql:.+")
@SpringBootTest(classes=JarvisServerApplication.class, webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod=SpringBootTest.UseMainMethod.ALWAYS)
class ToolOwnerFenceIntegrationTest {
    static final String SCHEMA="tool_fence_"+UUID.randomUUID().toString().replace("-", "");
    private static final UUID OWNER=UUID.randomUUID();
    @DynamicPropertySource static void db(DynamicPropertyRegistry registry) {
        String url=System.getenv("JARVIS_TEST_DB_URL");
        registry.add("spring.datasource.url",()->url+(url.contains("?")?"&":"?")+"currentSchema="+SCHEMA);
        registry.add("spring.datasource.username",()->System.getenv("JARVIS_TEST_DB_USER"));
        registry.add("spring.datasource.password",()->System.getenv("JARVIS_TEST_DB_PASSWORD"));
        registry.add("spring.flyway.schemas",()->SCHEMA);
    }
    @Autowired JdbcClient jdbc;
    @Autowired ToolRequestStore store;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach void seedOwner() {
        // The schema deliberately permits one owner; each test keeps its own device and ledger rows.
        jdbc.sql("INSERT INTO users(id,username,password_hash) VALUES (?,'tool-fence-owner','unused') ON CONFLICT(id) DO NOTHING")
                .param(OWNER).update();
    }

    @Test void ownerSerializationAllowsDeviceWriterAuditForeignKeys() throws Exception {
        assertEquals(0, race(false), "Owner fence must serialize writers without blocking audit foreign keys");
    }

    @Test void previousExclusiveOwnerLockReproducesDeviceAuditCycle() throws Exception {
        assertTrue(race(true)>0, "Exclusive owner control must reproduce the pre-fix lock cycle");
    }

    @Test void executionCorrelationReturnsActualLedgerIdOnlyForItsOwner() {
        UUID owner=OWNER, device=UUID.randomUUID(), request=UUID.randomUUID(), execution=UUID.randomUUID();
        jdbc.sql("INSERT INTO devices(id,owner_id,name,credential_hash) VALUES (?,?,'fixture',?)")
                .params(device,owner,UUID.randomUUID().toString()).update();
        jdbc.sql("""
                INSERT INTO tool_requests(id,owner_id,device_id,tool_id,idempotency_key,arguments,status)
                SELECT ?,?,?,id,?,'{}'::jsonb,'SUCCEEDED' FROM tools WHERE code='get_system_metrics'
                """).params(request,owner,device,UUID.randomUUID()).update();
        jdbc.sql("""
                INSERT INTO tool_executions(id,request_id,connection_id,claimed_at,expires_at,finished_at)
                VALUES (?,?,?,clock_timestamp(),clock_timestamp()+interval '30 seconds',clock_timestamp())
                """).params(execution,request,UUID.randomUUID()).update();
        var history=new ToolHistory(store);
        assertEquals(java.util.Optional.of(execution),history.executionId(owner,request));
        assertTrue(history.executionId(UUID.randomUUID(),request).isEmpty());
        assertTrue(history.executionId(owner,UUID.randomUUID()).isEmpty());
    }

    private int race(boolean previousExclusive) throws Exception {
        UUID owner=OWNER, device=UUID.randomUUID();
        jdbc.sql("INSERT INTO devices(id,owner_id,name,credential_hash) VALUES (?,?,'fixture',?)")
                .params(device,owner,UUID.randomUUID().toString()).update();
        var ownerLocked=new CountDownLatch(1);
        var deviceLocked=new CountDownLatch(1);
        var tx=new TransactionTemplate(transactions);
        try(var workers=Executors.newFixedThreadPool(2)) {
            var dispatch=workers.submit(()->failure(() -> tx.executeWithoutResult(status -> {
                jdbc.sql("SET LOCAL lock_timeout='3s'").update();
                if(previousExclusive) jdbc.sql("SELECT id FROM users WHERE id=? FOR UPDATE")
                        .param(owner).query(UUID.class).single();
                else store.lockOwner(owner);
                ownerLocked.countDown();
                await(deviceLocked);
                audit(owner,device);
            })));
            var permission=workers.submit(()->failure(() -> tx.executeWithoutResult(status -> {
                jdbc.sql("SET LOCAL lock_timeout='3s'").update();
                await(ownerLocked);
                jdbc.sql("SELECT id FROM devices WHERE id=? FOR UPDATE").param(device).query(UUID.class).single();
                deviceLocked.countDown();
                audit(owner,device);
            })));
            int failures=dispatch.get(8,TimeUnit.SECONDS)+permission.get(8,TimeUnit.SECONDS);
            if(!previousExclusive) assertEquals(2,jdbc.sql("SELECT count(*) FROM audit_events WHERE owner_id=? AND device_id=?")
                    .params(owner,device).query(Integer.class).single());
            return failures;
        }
    }

    private void audit(UUID owner,UUID device) {
        jdbc.sql("INSERT INTO audit_events(id,owner_id,device_id,event_type) VALUES (?,?,?,'TOOL_FINISHED')")
                .params(UUID.randomUUID(),owner,device).update();
    }

    private static void await(CountDownLatch latch) {
        try { assertTrue(latch.await(5,TimeUnit.SECONDS)); }
        catch(InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); }
    }

    private static int failure(Runnable operation) {
        try { operation.run(); return 0; }
        catch(org.springframework.dao.DataAccessException lockFailure) {
            Throwable cause=lockFailure;
            while(cause!=null) {
                if(cause instanceof java.sql.SQLException sql
                        && java.util.Set.of("40P01","55P03").contains(sql.getSQLState())) return 1;
                cause=cause.getCause();
            }
            throw lockFailure;
        }
    }
}

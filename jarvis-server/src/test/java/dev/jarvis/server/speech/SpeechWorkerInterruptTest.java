package dev.jarvis.server.speech;

import dev.jarvis.server.devices.AgentConnections;
import dev.jarvis.shared.protocol.SpeechProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SpeechWorkerInterruptTest {

    @SuppressWarnings("unchecked")
    private static Map<UUID, Object> activeMap(SpeechService service) throws Exception {
        Field f = SpeechService.class.getDeclaredField("active");
        f.setAccessible(true);
        return (Map<UUID, Object>) f.get(service);
    }

    private static Object newActive(UUID id, UUID device, UUID connection) throws Exception {
        Class<?> cls = Class.forName("dev.jarvis.server.speech.SpeechService$Active");
        Constructor<?> ctor = cls.getDeclaredConstructor(UUID.class, UUID.class, UUID.class);
        ctor.setAccessible(true);
        return ctor.newInstance(id, device, connection);
    }

    private static Method finishSafelyMethod() throws Exception {
        Class<?> activeCls = Class.forName("dev.jarvis.server.speech.SpeechService$Active");
        Method m = SpeechService.class.getDeclaredMethod("finishSafely", activeCls, String.class, String.class);
        m.setAccessible(true);
        return m;
    }

    @Test
    void finishSafelyClearsInterruptOnlyAroundJdbcUpdateAndRestoresFlag() throws Exception {
        JdbcClient jdbc = mock(JdbcClient.class);
        JdbcClient.StatementSpec stmt = mock(JdbcClient.StatementSpec.class);
        AgentConnections agents = mock(AgentConnections.class);
        TtsProvider provider = mock(TtsProvider.class);

        AtomicBoolean interruptedDuringUpdate = new AtomicBoolean(true);
        AtomicReference<String> persistedState = new AtomicReference<>();

        when(jdbc.sql(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0, String.class);
            if (sql.startsWith("UPDATE speech_jobs SET status=?")) {
                interruptedDuringUpdate.set(Thread.currentThread().isInterrupted());
            }
            return stmt;
        });
        when(stmt.param(any())).thenAnswer(inv -> {
            Object arg = inv.getArgument(0);
            if ("STOPPED".equals(arg) || "FAILED".equals(arg)) {
                persistedState.set((String) arg);
            }
            return stmt;
        });
        when(stmt.update()).thenReturn(0);

        SpeechService service = new SpeechService(jdbc, agents, provider, "", "");
        UUID id = UUID.randomUUID();
        UUID device = UUID.randomUUID();
        UUID connection = UUID.randomUUID();
        Object active = newActive(id, device, connection);
        activeMap(service).put(device, active);

        Thread.currentThread().interrupt();
        try {
            finishSafelyMethod().invoke(service, active, "STOPPED", null);
            assertFalse(interruptedDuringUpdate.get(), "JDBC update must run with interrupt flag cleared");
            assertTrue(Thread.currentThread().isInterrupted(), "Caller interrupt flag must be restored after cleanup");
            assertEquals("STOPPED", persistedState.get(), "Domain state must remain STOPPED");
            assertTrue(activeMap(service).isEmpty(), "Active slot must be removed immediately");
            verify(agents, never()).sendTool(any(), any(), any(SpeechProtocol.Begin.class));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void finishSafelyRemovesActiveSlotEvenWhenJdbcCleanupFails() throws Exception {
        JdbcClient jdbc = mock(JdbcClient.class);
        AgentConnections agents = mock(AgentConnections.class);
        TtsProvider provider = mock(TtsProvider.class);

        when(jdbc.sql(anyString())).thenThrow(new DataAccessResourceFailureException("Simulated closed socket"));

        SpeechService service = new SpeechService(jdbc, agents, provider, "", "");
        UUID id = UUID.randomUUID();
        UUID device = UUID.randomUUID();
        UUID connection = UUID.randomUUID();
        Object active = newActive(id, device, connection);
        activeMap(service).put(device, active);

        Thread.currentThread().interrupt();
        try {
            assertDoesNotThrow(() -> finishSafelyMethod().invoke(service, active, "STOPPED", null));
            assertTrue(activeMap(service).isEmpty(), "Active slot must be cleared despite DB failure");
            assertTrue(Thread.currentThread().isInterrupted(), "Interrupt flag must be preserved after DB failure");
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void sendStopsImmediatelyWhenInterruptedBeforeBeginOrChunks() throws Exception {
        JdbcClient jdbc = mock(JdbcClient.class);
        JdbcClient.StatementSpec stmt = mock(JdbcClient.StatementSpec.class);
        AgentConnections agents = mock(AgentConnections.class);
        TtsProvider provider = mock(TtsProvider.class);

        when(jdbc.sql(anyString())).thenReturn(stmt);
        when(stmt.param(any())).thenReturn(stmt);
        when(stmt.update()).thenReturn(0);
        when(agents.sendTool(any(), any(), any(SpeechProtocol.Begin.class))).thenReturn(true);

        SpeechService service = new SpeechService(jdbc, agents, provider, "", "");
        UUID id = UUID.randomUUID();
        UUID device = UUID.randomUUID();
        UUID connection = UUID.randomUUID();
        Object active = newActive(id, device, connection);
        activeMap(service).put(device, active);

        Field recField = active.getClass().getDeclaredField("receiving");
        recField.setAccessible(true);
        @SuppressWarnings("unchecked")
        var receiving = (java.util.concurrent.CompletableFuture<Void>) recField.get(active);
        receiving.complete(null);

        Method sendMethod = SpeechService.class.getDeclaredMethod("send", active.getClass(), byte[].class, int.class);
        sendMethod.setAccessible(true);

        Thread.currentThread().interrupt();
        try {
            byte[] largeWav = new byte[SpeechProtocol.CHUNK_BYTES * 3];
            var thrown = assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> sendMethod.invoke(service, active, largeWav, 70));
            assertInstanceOf(InterruptedException.class, thrown.getCause());
            verify(agents, never()).sendTool(any(), any(), any(SpeechProtocol.Chunk.class));
        } finally {
            Thread.interrupted();
        }
    }
}

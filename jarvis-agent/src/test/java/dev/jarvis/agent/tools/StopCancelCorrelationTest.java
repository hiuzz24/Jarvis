package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.ToolProtocol;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** A Cancel that reaches the Agent is always logged with its request, also when the action already returned. */
class StopCancelCorrelationTest {
    @Test
    void cancelAfterTheResultLogsTheRequestAndTheResultItBeat() throws Exception {
        var replies = new CopyOnWriteArrayList<ToolProtocol.Result>();
        var runner = new ToolRunner((request, permit) -> new ToolProtocol.Result(request.requestId(), null, ToolProtocol.Error.NATIVE_ERROR));
        var route = new Object();
        var id = UUID.randomUUID();
        var request = new ToolProtocol.Execute(id, "list_open_windows", Map.of(), Instant.now().plusSeconds(30).toString());
        assertTrue(runner.submit(request, route, () -> true, m -> { if (m instanceof ToolProtocol.Result r) replies.add(r); }));
        long deadline = System.currentTimeMillis() + 3000;
        while (replies.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(5);
        assertEquals(1, replies.size());

        var out = new ByteArrayOutputStream();
        var old = System.out;
        System.setOut(new PrintStream(out, true));
        try {
            runner.cancel(id, route);
            runner.cancel(UUID.randomUUID(), route);
        } finally {
            System.setOut(old);
            runner.close();
        }
        String log = out.toString();
        assertTrue(log.contains("NEXA STOP_CANCEL_RECEIVED request=" + id + " job=FINISHED route=MATCH resultBeforeCancel=NATIVE_ERROR"), log);
        assertTrue(log.contains("NEXA STOP_WORKER request=" + id + " drained=true finishedBeforeCancel=true"), log);
        assertTrue(log.contains("job=UNKNOWN route=NONE"), log);
    }
}

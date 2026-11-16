package dev.jarvis.agent.tools;

import dev.jarvis.shared.protocol.AgentProtocol.Message;
import dev.jarvis.shared.protocol.ToolProtocol;
import dev.jarvis.shared.protocol.ToolProtocol.Accepted;
import dev.jarvis.shared.protocol.ToolProtocol.Error;
import dev.jarvis.shared.protocol.ToolProtocol.Execute;
import dev.jarvis.shared.protocol.ToolProtocol.Result;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ToolRunnerTest {

    private final LinkedBlockingQueue<Message> replies = new LinkedBlockingQueue<>();
    private final Object route = new Object();

    @Test
    void rejectsUnsupportedToolsArgumentsAndExpiredJobsBeforeLaunch() throws Exception {
        try (var runner = new ToolRunner(id -> { throw new AssertionError("Launcher must not run"); })) {
            reject(runner, "powershell", ToolProtocol.NOTEPAD_ARGUMENTS, Instant.now().plusSeconds(30), Error.UNSUPPORTED_TOOL);
            reject(runner, ToolProtocol.OPEN_APPLICATION, Map.of("appKey", "calc"), Instant.now().plusSeconds(30),
                    Error.INVALID_ARGUMENTS);
            reject(runner, ToolProtocol.OPEN_APPLICATION, Map.of("appKey", "notepad", "path", "other"),
                    Instant.now().plusSeconds(30), Error.INVALID_ARGUMENTS);
            reject(runner, ToolProtocol.OPEN_APPLICATION, ToolProtocol.NOTEPAD_ARGUMENTS,
                    Instant.now().minusSeconds(1), Error.DEADLINE_EXCEEDED);
        }
    }

    @Test
    void acknowledgesAndExecutesAnIdOnlyOnceAcrossSocketChanges() throws Exception {
        var launches = new AtomicInteger();
        UUID id = UUID.randomUUID();
        var request = valid(id);
        try (var runner = new ToolRunner(requestId -> {
            launches.incrementAndGet();
            return new Result(requestId, new ToolProtocol.Output("notepad", true, 123), null);
        })) {
            assertTrue(runner.submit(request, route, () -> true, replies::add));
            assertEquals(id, assertInstanceOf(Accepted.class, replies.poll(2, TimeUnit.SECONDS)).requestId());
            assertEquals(id, assertInstanceOf(Result.class, replies.poll(2, TimeUnit.SECONDS)).requestId());
            assertTrue(runner.submit(request, new Object(), () -> true, replies::add));
            assertNull(replies.poll(200, TimeUnit.MILLISECONDS));
            assertEquals(1, launches.get());
        }
    }

    @Test
    void cancellationBeforeLaunchAndFailedAcknowledgementPreventExecution() throws Exception {
        var launches = new AtomicInteger();
        var sendFailed = new CountDownLatch(1);
        try (var runner = new ToolRunner(id -> {
            launches.incrementAndGet();
            return new Result(id, new ToolProtocol.Output("notepad", true, 123), null);
        })) {
            var cancelled = valid(UUID.randomUUID());
            assertTrue(runner.submit(cancelled, route, () -> true, reply -> {
                if (reply instanceof Accepted) {
                    runner.cancel(cancelled.requestId(), route);
                }
                replies.add(reply);
            }));
            assertInstanceOf(Accepted.class, replies.poll(2, TimeUnit.SECONDS));
            assertEquals(Error.CANCELLED, assertInstanceOf(Result.class, replies.poll(2, TimeUnit.SECONDS)).errorCode());
            assertTrue(runner.submit(valid(UUID.randomUUID()), route, () -> true, reply -> {
                sendFailed.countDown();
                throw new IOException("Simulated broken socket");
            }));
            assertTrue(sendFailed.await(2, TimeUnit.SECONDS));
            assertEquals(0, launches.get());
        }
    }

    private void reject(ToolRunner runner, String code, Map<String, String> args, Instant expiry, Error error)
            throws InterruptedException {
        var request = new Execute(UUID.randomUUID(), code, args, expiry.toString());
        assertTrue(runner.submit(request, route, () -> true, replies::add));
        assertEquals(error, assertInstanceOf(Result.class, replies.poll(2, TimeUnit.SECONDS)).errorCode());
    }

    private static Execute valid(UUID id) {
        return new Execute(id, ToolProtocol.OPEN_APPLICATION, ToolProtocol.NOTEPAD_ARGUMENTS, Instant.now().plusSeconds(30).toString());
    }
}

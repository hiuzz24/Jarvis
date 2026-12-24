package dev.jarvis.server.chat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class PlannerFailureLoggingTest {
    @Test void providerBoundaryReasonSurvivesTheLauncherFilter() throws Exception {
        String message=run("CONTENT_EMPTY");
        assertTrue(message.matches(".*Semantic turn .* validation code=PROVIDER_RESPONSE_INVALID diagnostic=CONTENT_EMPTY.*"));
    }
    @Test void untrustedDiagnosticValuesNeverEnterThePersistedLog() throws Exception {
        String message=run("Bearer synthetic_fixture_private_value");
        assertFalse(message.contains("synthetic_fixture_private_value"));assertTrue(message.contains("<redacted>"));
    }
    private String run(String diagnostic) throws Exception {
        var store=mock(ChatStore.class);var turns=mock(AiTurns.class);var work=mock(AiTurns.Work.class);var id=UUID.randomUUID();
        when(store.running(anyBoolean())).thenReturn(List.of());when(store.completedTools()).thenReturn(List.of());
        when(store.next(anyBoolean())).thenReturn(Optional.empty());when(store.next(false)).thenReturn(Optional.of(id));
        when(turns.claim(id)).thenReturn(work);when(turns.respond(work)).thenThrow(new AiProvider.Failure("PROVIDER_RESPONSE_INVALID",diagnostic));
        var failed=new CountDownLatch(1);doAnswer(x->{failed.countDown();return null;}).when(turns).fail(org.mockito.ArgumentMatchers.eq(id),org.mockito.ArgumentMatchers.eq("PROVIDER_RESPONSE_INVALID"),org.mockito.ArgumentMatchers.nullable(String.class));
        var logger=(Logger)LoggerFactory.getLogger(AiWorker.class);var sink=new ListAppender<ILoggingEvent>();sink.start();logger.addAppender(sink);var worker=new AiWorker(store,turns);
        try {
            worker.start();worker.tick();assertTrue(failed.await(5,TimeUnit.SECONDS));
            return sink.list.stream().map(ILoggingEvent::getFormattedMessage).filter(m->m.contains(id.toString())).findFirst().orElseThrow();
        }finally{worker.stop();logger.detachAppender(sink);sink.stop();}
    }
}

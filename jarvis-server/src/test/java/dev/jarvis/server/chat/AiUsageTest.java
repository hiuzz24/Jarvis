package dev.jarvis.server.chat;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AiUsageTest {
    private AiSettings settings(int daily) {
        return new AiSettings(
            new AiSettings.Limits(20, 8000, 512, 30, 8, daily));
    }
    private ChatStore.Row row() {
        var row = mock(ChatStore.Row.class);
        when(row.owner()).thenReturn(UUID.randomUUID());
        when(row.id()).thenReturn(UUID.randomUUID());
        return row;
    }
    private JdbcClient database(int recent, long used) {
        var jdbc = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
        when(jdbc.sql(anyString()).param(any()).query(Integer.class).single()).thenReturn(recent);
        when(jdbc.sql(anyString()).param(any()).query(Long.class).single()).thenReturn(used);
        clearInvocations(jdbc);
        return jdbc;
    }
    @Test void unlimitedStillRecordsUsageAndNeverChecksDailySum() {
        var jdbc = database(0, Long.MAX_VALUE);
        assertNull(new AiUsage(jdbc, settings(0)).reserve(row(), "deepseek-flash", 14000));
        verify(jdbc).sql(startsWith("INSERT INTO ai_usage"));
        verify(jdbc, never()).sql(contains("sum("));
    }
    @Test void unlimitedKeepsRateLimit() {
        var jdbc = database(8, 0);
        assertEquals("CLOUD_RATE_LIMIT", new AiUsage(jdbc, settings(0)).reserve(row(), "deepseek-flash", 14000));
        verify(jdbc, never()).sql(startsWith("INSERT INTO ai_usage"));
        assertTrue(new AiUsage(database(8, 0), settings(0)).minuteIsFull(row().owner()));
        assertFalse(new AiUsage(database(7, 0), settings(0)).minuteIsFull(row().owner()));
    }
    @Test void explicitPositiveCapStillWorks() {
        var jdbc = database(0, 900);
        assertEquals("CLOUD_TOKEN_BUDGET", new AiUsage(jdbc, settings(1000)).reserve(row(), "deepseek-flash", 101));
        assertNull(new AiUsage(jdbc, settings(1000)).reserve(row(), "deepseek-flash", 100));
    }
    @Test void settingsAcceptUnlimitedAndRejectNegative() {
        assertDoesNotThrow(() -> settings(0));
        assertThrows(IllegalArgumentException.class, () -> settings(-1));
    }
}

package dev.jarvis.server.chat;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.io.IOException;
import java.sql.SQLTransientConnectionException;

import static org.junit.jupiter.api.Assertions.*;

/** 1135 Calculator run f92e296e: a pool timeout during re-validation was reported as INVALID_IMAGE. */
class VisionFailureCodeTest {
    @Test
    void eachStageKeepsItsOwnCode() {
        var pool = new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection",
                new SQLTransientConnectionException("HikariPool-1 - Connection is not available"));
        assertEquals("VISION_REVALIDATION_UNAVAILABLE", LoopCoordinator.visionFailureCode(LoopCoordinator.VisionStage.REVALIDATE, pool));
        assertEquals("VISION_REVALIDATION_UNAVAILABLE", LoopCoordinator.visionFailureCode(LoopCoordinator.VisionStage.REVALIDATE,
                new CannotCreateTransactionException("no connection")));
        assertEquals("VISION_REVALIDATION_FAILED", LoopCoordinator.visionFailureCode(LoopCoordinator.VisionStage.REVALIDATE,
                new IllegalStateException("bug")));
        assertEquals("INVALID_IMAGE", LoopCoordinator.visionFailureCode(LoopCoordinator.VisionStage.CLEAN, new IOException()));
        assertEquals("VISION_PROVIDER_FAILED", LoopCoordinator.visionFailureCode(LoopCoordinator.VisionStage.DESCRIBE,
                new IllegalStateException("socket")));
    }

    @Test
    void onlyReadOnlyFailuresWithNoDesktopEffectAreRecoverable() {
        assertTrue(LoopCoordinator.RECOVERABLE_VISION_FAILURES.containsAll(java.util.Set.of(
                "INVALID_IMAGE", "VISION_REVALIDATION_UNAVAILABLE", "VISION_PROVIDER_FAILED")));
        for (String stop : java.util.List.of("VISION_REVALIDATION_FAILED", "CLOUD_CONSENT_REVOKED", "NATIVE_INTERRUPTED",
                "CLOUD_TOKEN_BUDGET", "CLOUD_RATE_LIMIT", "SENSITIVE_CONTENT"))
            assertFalse(LoopCoordinator.RECOVERABLE_VISION_FAILURES.contains(stop), stop);
    }

    /** 1135 Stop run e75d5531 ended NATIVE_PROVIDER_FAILED next to two Hikari timeouts. */
    @Test
    void aDatabaseFaultAroundTheModelCallIsNotReportedAsAProviderFault() {
        assertEquals("NATIVE_DB_UNAVAILABLE", LoopCoordinator.modelCallFailureCode(new CannotGetJdbcConnectionException("x",
                new SQLTransientConnectionException("HikariPool-1 - Connection is not available"))));
        assertEquals("NATIVE_PROVIDER_FAILED", LoopCoordinator.modelCallFailureCode(new IllegalStateException("bad json")));
    }
}

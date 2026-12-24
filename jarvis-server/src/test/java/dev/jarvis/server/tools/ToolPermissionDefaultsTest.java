package dev.jarvis.server.tools;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ToolPermissionDefaultsTest {
    private static final List<String> COMMANDS = List.of(
            "list_open_windows", "focus_window", "media_control", "lock_screen", "read_text_file",
            "write_clipboard", "close_application", "window_control", "audio_control", "display_control",
            "site_search", "video_control", "tab_titles", "media_now_playing",
            "system_info", "network_info", "file_control", "nexa_control");

    @Test void ownerBlockedRowWinsWithoutReadingTheDefault() {
        var device = UUID.randomUUID();
        var tool = UUID.randomUUID();
        var jdbc = mock(JdbcClient.class);
        var lookup = mock(JdbcClient.StatementSpec.class, RETURNS_SELF);
        @SuppressWarnings("unchecked")
        var row = (JdbcClient.MappedQuerySpec<Boolean>) mock(JdbcClient.MappedQuerySpec.class);
        when(jdbc.sql(anyString())).thenReturn(lookup);
        when(lookup.query(Boolean.class)).thenReturn(row);
        when(row.optional()).thenReturn(Optional.of(false));

        var permissions = new ToolPermissions(jdbc, null, null, null, null);
        assertFalse(permissions.allowed(device, tool));
        verify(jdbc).sql("SELECT allowed FROM tool_permissions WHERE device_id = ? AND tool_id = ?");
        verifyNoMoreInteractions(jdbc);
    }

    @Test void migrationChangesOnlyCatalogDefaultsAndNeverGrantsAutomaticApproval() throws Exception {
        try (InputStream migration = getClass().getResourceAsStream("/db/migration/V21__always_ask_tool_defaults.sql")) {
            assertNotNull(migration);
            String sql = new String(migration.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?m)^--.*$", "");
            assertFalse(sql.contains("tool_permissions"));
            assertFalse(sql.contains("trusted_grant_id"));
            assertTrue(sql.contains("DEFAULT FALSE"));
            String updated = sql.substring(sql.indexOf("UPDATE tools SET default_always_ask"));
            for (String code : COMMANDS) {
                assertTrue(updated.contains("'" + code + "'"), code);
                assertTrue(ToolPermissions.defaultAllowed(code, true), code);
                assertFalse(AiAutoApproval.allows(code, null), code);
            }
            assertFalse(ToolPermissions.defaultAllowed("system_info", false));
        }
    }
    @Test void independentSurfaceToolsDoNotInheritPermissionOrAutoApproval(){
        for(String code:List.of("surface_snapshot","surface_pointer")){
            assertFalse(ToolPermissions.defaultAllowed(code,false));
            assertFalse(AiAutoApproval.allows(code,null));
        }
    }
}

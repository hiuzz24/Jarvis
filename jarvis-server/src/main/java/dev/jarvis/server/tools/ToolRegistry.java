package dev.jarvis.server.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public class ToolRegistry {

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    ToolRegistry(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<Tool> list() {
        return jdbc.sql("SELECT * FROM tools ORDER BY (code <> 'open_application'), code").query(this::read).list().stream()
                .filter(tool -> implemented(tool.code())).toList();
    }

    Optional<Tool> find(String code) {
        return "nexa_control".equals(code) ? Optional.empty() : permissionTool(code);
    }

    Optional<Tool> permissionTool(String code) {
        return jdbc.sql("SELECT * FROM tools WHERE code = ?").param(code).query(this::read).optional();
    }

    public static boolean implemented(String code) {
        return ToolCatalog.get(code) != null;
    }

    static boolean validInput(String code, JsonNode input) {
        return ToolCatalog.arguments(code, input) != null;
    }

    private Tool read(ResultSet row, int index) throws SQLException {
        try {
            return new Tool(row.getObject("id", UUID.class), row.getString("code"), row.getString("name"),
                    row.getString("description"), json.readTree(row.getString("input_schema")),
                    row.getString("risk_level"), row.getBoolean("enabled"),
                    json.readTree(row.getString("required_permissions")), row.getInt("timeout_seconds"));
        } catch (java.io.IOException invalid) {
            throw new SQLException("Invalid tool registry metadata", invalid);
        }
    }

    public record Tool(UUID id, String code, String name, String description, JsonNode inputSchema, String riskLevel,
                boolean enabled, JsonNode requiredPermissions, int timeoutSeconds) {
        @com.fasterxml.jackson.annotation.JsonProperty("category")
        public String category() { return ToolCatalog.get(code).category(); }

        @com.fasterxml.jackson.annotation.JsonProperty("resultFields")
        public JsonNode resultFields() { return ToolCatalog.get(code).resultFields(); }

        @com.fasterxml.jackson.annotation.JsonProperty("approvalRequired")
        public boolean approvalRequired() { return true; }
    }
}

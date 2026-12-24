package dev.jarvis.shared.protocol;

import java.util.UUID;

public final class ApplicationProtocol {
    public static final String CAPABILITY = "applications_v7";
    public static final String BROWSER_CAPABILITY = "browser_catalog_v1";
    private ApplicationProtocol() {}

    // Hello metadata only. Never passed to the executor as an application identity.
    public static final String HTTPS_DEFAULT = "https_default.";
    public static final java.util.Set<String> BROWSER_FAMILIES = java.util.Set.of("brave","edge","chrome","firefox");

    public record Entry(String id, String name, String publisher, String target, String mechanism,
                        String source, String fingerprint, boolean available, boolean autoEligible, String reason, String icon) {
        public Entry {
            if (id == null || !id.matches("[a-f0-9]{64}") || fingerprint == null
                    || !fingerprint.matches("[a-f0-9]{64}") || name == null || name.isBlank() || name.length() > 140
                    || target == null || target.length() > 300 || publisher == null || publisher.length() > 180
                    || source == null || source.length() > 60 || reason == null || reason.length() > 180
                    || icon == null || icon.length() > 1800
                    || !icon.matches("[A-Za-z0-9+/=]*")
                    || !("EXE".equals(mechanism) || "AUMID".equals(mechanism))) {
                throw new IllegalArgumentException("Invalid application metadata");
            }
        }
    }
    public record Refresh(UUID revision, String portablePath, @com.fasterxml.jackson.annotation.JsonInclude(
            com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String scope) implements AgentProtocol.Message {
        public Refresh(UUID revision, String portablePath) { this(revision, portablePath, null); }
    }
    public record Item(UUID revision, Entry application, boolean complete, String error) implements AgentProtocol.Message {}
}

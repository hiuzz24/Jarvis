package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class ToolCatalog {
    public static final String BROWSER_TASKS = "browser_tasks_v9";
    public static final String BROWSER_NAVIGATION = "browser_navigation_v11";
    public static final String BROWSER_MODES = "browser_modes_v10";
    public static final String ADVANCED_APPLICATIONS = "applications_v5";
    private static final ObjectMapper JSON = AgentProtocol.mapper();
    private static final Pattern RESERVED = Pattern.compile("(?i)(CON|PRN|AUX|NUL|COM[0-9¹²³]|LPT[0-9¹²³]|CONIN\\$|CONOUT\\$)(\\..*)?");
    private static final Map<String, Definition> TOOLS = new LinkedHashMap<>();

    static {
        add("get_process_memory", "System & Audio", "{\"type\":\"object\",\"properties\":{\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":10},\"name\":{\"type\":\"string\",\"maxLength\":64,\"pattern\":\"^[A-Za-z0-9_. -]+$\"}},\"required\":[\"limit\"],\"additionalProperties\":false}", "{\"metric\":\"string\",\"sampledAt\":\"string\",\"unreadableCount\":\"integer\",\"processes\":\"array\"}");
        add("youtube_entities", "Browser", "{\"type\":\"object\",\"properties\":{\"channel\":{\"type\":\"string\",\"maxLength\":100},\"query\":{\"type\":\"string\",\"maxLength\":100},\"view\":{\"type\":\"string\",\"enum\":[\"uploads\"]},\"order\":{\"type\":\"string\",\"enum\":[\"relevance\",\"latest\",\"oldest\"]}},\"required\":[],\"additionalProperties\":false}", "{\"channel\":\"object\",\"channels\":\"array\",\"videos\":\"array\",\"status\":\"string\",\"provider\":\"string\",\"sampledAt\":\"string\",\"order\":\"string\"}");
        add("browser_open_in", "Browser", "{\"type\":\"object\",\"properties\":{\"mode\":{\"type\":\"string\",\"enum\":[\"normal\",\"managed\"]},\"url\":{\"type\":\"string\",\"format\":\"public-https\",\"maxLength\":600,\"pattern\":\"^https://.+$\"},\"browser\":{\"type\":\"string\",\"enum\":[\"brave\",\"edge\",\"chrome\",\"firefox\"]},\"applicationId\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"},\"fingerprint\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"}},\"required\":[\"url\",\"browser\",\"applicationId\",\"fingerprint\"],\"additionalProperties\":false}", "{\"url\":\"string\",\"browser\":\"string\",\"applicationId\":\"string\",\"tabId\":\"string\",\"status\":\"integer\"}");
        add("youtube_find", "Browser", "{\"type\":\"object\",\"properties\":{\"tabId\":{\"type\":\"string\",\"pattern\":\"^[0-9a-f-]{36}$\"},\"query\":{\"type\":\"string\",\"maxLength\":150}},\"required\":[\"tabId\"],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"videoId\":\"string\",\"url\":\"string\"}");
        add("youtube_media", "Browser", "{\"type\":\"object\",\"properties\":{\"tabId\":{\"type\":\"string\",\"pattern\":\"^[0-9a-f-]{36}$\"},\"action\":{\"type\":\"string\",\"enum\":[\"play\",\"pause\",\"resume\",\"mute\",\"unmute\"]},\"url\":{\"type\":\"string\",\"format\":\"public-https\",\"maxLength\":600,\"pattern\":\"^https://.+$\"}},\"required\":[\"tabId\",\"action\"],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"state\":\"string\",\"url\":\"string\",\"advancedMs\":\"integer\"}");
        add("open_application", "Applications", "{\"type\":\"object\",\"properties\":{\"appKey\":{\"type\":\"string\",\"enum\":[\"notepad\",\"chrome\",\"vscode\",\"intellij\",\"calculator\"]},\"applicationId\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"},\"fingerprint\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"}},\"required\":[],\"oneOf\":[{\"required\":[\"appKey\"],\"maxProperties\":1},{\"required\":[\"applicationId\",\"fingerprint\"],\"maxProperties\":2}],\"additionalProperties\":false}", "{\"appKey\":\"string\",\"started\":\"boolean\",\"processId\":\"integer\"}");
        add("get_system_volume", "System & Audio", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"previousVolume\":\"integer\",\"currentVolume\":\"integer\",\"previousMuted\":\"boolean\",\"muted\":\"boolean\"}");
        add("set_system_volume", "System & Audio", "{\"type\":\"object\",\"properties\":{\"percent\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":100}},\"required\":[\"percent\"],\"additionalProperties\":false}", "{\"previousVolume\":\"integer\",\"currentVolume\":\"integer\",\"previousMuted\":\"boolean\",\"muted\":\"boolean\"}");
        add("adjust_system_volume", "System & Audio", "{\"type\":\"object\",\"properties\":{\"delta\":{\"type\":\"integer\",\"minimum\":-100,\"maximum\":100}},\"required\":[\"delta\"],\"additionalProperties\":false}", "{\"previousVolume\":\"integer\",\"currentVolume\":\"integer\",\"previousMuted\":\"boolean\",\"muted\":\"boolean\"}");
        add("set_system_mute", "System & Audio", "{\"type\":\"object\",\"properties\":{\"mode\":{\"type\":\"string\",\"enum\":[\"mute\",\"unmute\",\"toggle\"]}},\"required\":[\"mode\"],\"additionalProperties\":false}", "{\"previousVolume\":\"integer\",\"currentVolume\":\"integer\",\"previousMuted\":\"boolean\",\"muted\":\"boolean\"}");
        add("get_system_metrics", "System & Audio", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"cpuPercent\":\"number\",\"logicalProcessors\":\"integer\",\"cpuModel\":\"string\",\"totalBytes\":\"integer\",\"availableBytes\":\"integer\",\"usedBytes\":\"integer\",\"usedPercent\":\"number\",\"os\":\"string\"}");
        add("get_disk_information", "System & Audio", "{\"type\":\"object\",\"properties\":{\"drive\":{\"type\":\"string\",\"maxLength\":1,\"pattern\":\"[A-Z]\"}},\"required\":[\"drive\"],\"additionalProperties\":false}", "{\"drive\":\"string\",\"totalBytes\":\"integer\",\"usableBytes\":\"integer\",\"usedBytes\":\"integer\",\"usedPercent\":\"number\"}");
        add("get_battery_information", "System & Audio", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"available\":\"boolean\",\"reason\":\"nullableString\",\"percent\":\"nullableInteger\",\"charging\":\"nullableBoolean\",\"remainingSeconds\":\"nullableInteger\"}");
        add("list_directory", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"path\":{\"type\":\"string\",\"format\":\"relative-path\",\"maxLength\":240},\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":12}},\"required\":[\"root\"],\"additionalProperties\":false}", "{\"entries\":\"array\",\"truncated\":\"boolean\"}");
        add("find_files", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"query\":{\"type\":\"string\",\"maxLength\":80},\"extension\":{\"type\":\"string\",\"maxLength\":12,\"pattern\":\"[a-zA-Z0-9]{1,12}\"},\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":12}},\"required\":[\"root\",\"query\"],\"additionalProperties\":false}", "{\"entries\":\"array\",\"truncated\":\"boolean\"}");
        add("open_file", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"path\":{\"type\":\"string\",\"format\":\"relative-path\",\"maxLength\":240}},\"required\":[\"root\",\"path\"],\"additionalProperties\":false}", "{\"path\":\"string\",\"started\":\"boolean\",\"processId\":\"integer\"}");
        add("create_directory", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"path\":{\"type\":\"string\",\"format\":\"relative-path\",\"maxLength\":240},\"folderName\":{\"type\":\"string\",\"format\":\"windows-name\",\"maxLength\":100}},\"required\":[\"root\",\"folderName\"],\"additionalProperties\":false}", "{\"path\":\"string\",\"created\":\"boolean\"}");
        add("browser_open_url", "Browser", "{\"type\":\"object\",\"properties\":{\"url\":{\"type\":\"string\",\"format\":\"public-https\",\"maxLength\":600}},\"required\":[\"url\"],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"url\":\"string\",\"title\":\"string\",\"status\":\"integer\"}");
        add("browser_search_web", "Browser", "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\",\"maxLength\":180},\"searchEngine\":{\"type\":\"string\",\"enum\":[\"google\"]}},\"required\":[\"query\",\"searchEngine\"],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"url\":\"string\",\"title\":\"string\",\"status\":\"integer\"}");
        add("browser_open_tab", "Browser", "{\"type\":\"object\",\"properties\":{\"url\":{\"type\":\"string\",\"format\":\"public-https\",\"maxLength\":600}},\"required\":[\"url\"],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"url\":\"string\",\"title\":\"string\",\"status\":\"integer\"}");
        add("browser_read_page", "Browser", "{\"type\":\"object\",\"properties\":{\"tabId\":{\"type\":\"string\",\"maxLength\":36,\"pattern\":\"[0-9a-f-]{36}\"}},\"required\":[],\"additionalProperties\":false}", "{\"tabId\":\"string\",\"url\":\"string\",\"title\":\"string\",\"text\":\"string\",\"truncated\":\"boolean\"}");
        add("browser_list_tabs", "Browser", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"tabs\":\"array\"}");
        add("browser_close_tab", "Browser", "{\"type\":\"object\",\"properties\":{\"tabId\":{\"type\":\"string\",\"maxLength\":36,\"pattern\":\"[0-9a-f-]{36}\"}},\"required\":[\"tabId\"],\"additionalProperties\":false}", "{\"closed\":\"boolean\"}");
        add("list_allowed_roots", "File Manager", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"roots\":\"array\"}");
        add("register_allowed_root", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"CUSTOM_[A-Z0-9_]{1,20}\"},\"absolutePath\":{\"type\":\"string\",\"format\":\"local-absolute-path\",\"maxLength\":240}},\"required\":[\"root\",\"absolutePath\"],\"additionalProperties\":false}", "{\"root\":\"string\",\"registered\":\"boolean\"}");
        add("list_open_windows", "Windows", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"windows\":\"array\",\"count\":\"integer\"}");
        add("focus_window", "Windows", "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\",\"maxLength\":60}},\"required\":[\"query\"],\"additionalProperties\":false}", "{\"focused\":\"boolean\",\"app\":\"string\",\"title\":\"string\"}");
        add("media_control", "Windows", "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"play_pause\",\"next\",\"previous\",\"stop\"]}},\"required\":[\"action\"],\"additionalProperties\":false}", "{\"action\":\"string\",\"sent\":\"boolean\"}");
        add("lock_screen", "Windows", "{\"type\":\"object\",\"properties\":{},\"required\":[],\"additionalProperties\":false}", "{\"locked\":\"boolean\"}");
        add("read_text_file", "File Manager", "{\"type\":\"object\",\"properties\":{\"root\":{\"type\":\"string\",\"pattern\":\"DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}\"},\"path\":{\"type\":\"string\",\"format\":\"relative-path\",\"maxLength\":240},\"chunk\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":99}},\"required\":[\"root\",\"path\"],\"additionalProperties\":false}", "{\"path\":\"string\",\"chunk\":\"integer\",\"totalChunks\":\"integer\",\"text\":\"string\",\"truncated\":\"boolean\"}");
        add("write_clipboard", "Windows", "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\",\"maxLength\":240}},\"required\":[\"text\"],\"additionalProperties\":false}", "{\"written\":\"boolean\",\"length\":\"integer\"}");
        add("close_application", "Applications", "{\"type\":\"object\",\"properties\":{\"applicationId\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"},\"fingerprint\":{\"type\":\"string\",\"pattern\":\"^[a-f0-9]{64}$\"}},\"required\":[\"applicationId\",\"fingerprint\"],\"additionalProperties\":false}", "{\"closed\":\"boolean\",\"waitingForUser\":\"boolean\",\"windows\":\"integer\",\"app\":\"string\"}");
    }

    /** Read-only or low-impact window/media tools that the Owner may leave trusted. */
    public static final java.util.Set<String> WINDOW_TOOLS =
            java.util.Set.of("list_open_windows", "focus_window", "media_control", "lock_screen");

    private ToolCatalog() {}

    private static void add(String code, String category, String schema, String output) {
        try {
            TOOLS.put(code, new Definition(code, category, JSON.readTree(schema), JSON.readTree(output)));
        } catch (java.io.IOException malformed) {
            throw new ExceptionInInitializerError(malformed);
        }
    }

    public static Definition get(String code) { return TOOLS.get(code); }

    public static List<String> capabilities() {
        var codes = new java.util.ArrayList<>(TOOLS.keySet());
        codes.add(ADVANCED_APPLICATIONS);
        codes.add(ApplicationProtocol.CAPABILITY);
        codes.add(SpeechProtocol.CAPABILITY);
        codes.add(BROWSER_TASKS);
        codes.add(BROWSER_MODES);
        codes.add(BROWSER_NAVIGATION);
        codes.add(ApplicationProtocol.BROWSER_CAPABILITY);
        codes.removeIf(ToolCatalog::browserTask);
        return List.copyOf(codes);
    }

    public static String capability(String code, Map<String, String> arguments) {
        if ("browser_open_in".equals(code) && arguments.containsKey("mode")) {
            if ("normal".equals(arguments.get("mode")) && (videoUrl(arguments.get("url"))
                    || BrowserDestination.channelUrl(arguments.get("url")))) return "youtube_entities";
            return "normal".equals(arguments.get("mode")) && !BrowserDestination.YOUTUBE.equals(arguments.get("url"))
                    ? BROWSER_NAVIGATION : BROWSER_MODES;
        }
        if (browserTask(code)) return BROWSER_TASKS;
        if (ToolProtocol.OPEN_APPLICATION.equals(code) && arguments.containsKey("applicationId")) return ApplicationProtocol.CAPABILITY;
        return ToolProtocol.OPEN_APPLICATION.equals(code) && !ToolProtocol.NOTEPAD.equals(arguments.get("appKey"))
                ? ADVANCED_APPLICATIONS : code;
    }

    public static boolean browserTask(String code) {
        return "browser_open_in".equals(code) || "youtube_find".equals(code) || "youtube_media".equals(code);
    }

    public static boolean videoUrl(String url) {
        return url != null && url.matches("https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11}");
    }

    public static boolean browserIdentity(String browser, String target, String publisher) {
        if (publisher == null || !browserExecutable(browser, target)) return false;
        String signer = publisher.strip().toLowerCase(Locale.ROOT);
        return switch (browser) {
            case "edge" -> signer.equals("microsoft corporation");
            case "brave" -> signer.equals("brave software, inc.") || signer.equals("brave software inc.");
            case "chrome" -> signer.equals("google llc") || signer.equals("google inc.");
            case "firefox" -> signer.equals("mozilla corporation");
            default -> false;
        };
    }

    public static boolean browserExecutable(String family, String target) {
        if (target == null) return false;
        String path = target.replace('\\', '/').toLowerCase(Locale.ROOT);
        return switch (family) {
            case "edge" -> path.endsWith("/msedge.exe") && !path.contains("/edgewebview/");
            case "brave" -> path.endsWith("/brave.exe");
            case "chrome" -> path.endsWith("/chrome.exe");
            case "firefox" -> path.endsWith("/firefox.exe");
            default -> false;
        };
    }

    public static String browserChannel(String target) {
        String path = target.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (path.matches(".*[/ -](?:sxs|canary)[/ -].*")) return "canary";
        if (path.matches(".*[/ -]beta[/ -].*")) return "beta";
        if (path.matches(".*[/ -](?:dev|nightly)[/ -].*")) return "dev";
        return "stable";
    }

    public static Map<String, String> arguments(String code, JsonNode input) {
        var definition = get(code);
        if (definition == null || input == null || !input.isObject()) return null;
        var result = new LinkedHashMap<String, String>();
        var properties = definition.inputSchema().path("properties");
        var fields = input.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            var schema = properties.path(entry.getKey());
            boolean number = "integer".equals(schema.path("type").asText());
            if (number ? !entry.getValue().isIntegralNumber() : !entry.getValue().isTextual()) return null;
            result.put(entry.getKey(), entry.getValue().asText());
        }
        return valid(code, result) ? Map.copyOf(result) : null;
    }

    public static boolean valid(String code, Map<String, String> args) {
        if (ToolProtocol.OPEN_APPLICATION.equals(code) && args != null && args.containsKey("applicationId")) {
            return args.size() == 2 && args.get("applicationId").matches("[a-f0-9]{64}")
                    && args.getOrDefault("fingerprint", "").matches("[a-f0-9]{64}");
        }
        var tool = get(code);
        if (tool == null || args == null) return false;
        if (ToolProtocol.OPEN_APPLICATION.equals(code) && (args.size() != 1 || !args.containsKey("appKey"))) return false;
        var schema = tool.inputSchema();
        if ("youtube_entities".equals(code) && (args.containsKey("view")
                ? !args.containsKey("channel") || args.containsKey("query")
                : !args.containsKey("channel") && !args.containsKey("query"))) return false;
        for (JsonNode key : schema.path("required")) if (!args.containsKey(key.asText())) return false;
        for (var entry : args.entrySet()) {
            if (!validValue(schema.path("properties").path(entry.getKey()), entry.getValue())) return false;
        }
        return true;
    }

    private static boolean validValue(JsonNode schema, String value) {
        if (value == null || value.isBlank() || value.chars().anyMatch(Character::isISOControl)
                || sensitive(value)) return false;
        if ("integer".equals(schema.path("type").asText())) {
            if (!value.matches("-?[0-9]{1,3}")) return false;
            int number = Integer.parseInt(value);
            return number >= schema.path("minimum").asInt() && number <= schema.path("maximum").asInt();
        }
        if (!"string".equals(schema.path("type").asText()) || value.length() > schema.path("maxLength").asInt(100)) {
            return false;
        }
        if (schema.has("enum")) {
            for (JsonNode option : schema.get("enum")) if (value.equals(option.asText())) return true;
            return false;
        }
        if (schema.has("pattern") && !value.matches(schema.get("pattern").asText())) return false;
        return switch (schema.path("format").asText()) {
            case "windows-name" -> safeName(value);
            case "relative-path" -> safePath(value);
            case "local-absolute-path" -> localAbsolutePath(value);
            case "public-https" -> https(value);
            default -> true;
        };
    }

    public static boolean safeName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return name.length() <= 100 && !name.isBlank() && !name.startsWith(".") && !name.endsWith(".")
                && name.equals(name.strip()) && !name.matches(".*[<>:\"/\\\\|?*\\p{Cntrl}].*")
                && !RESERVED.matcher(name).matches()
                && !lower.matches("(credential[s]?|secret[s]?|password[s]?|browser profiles?|id_rsa|id_ed25519)([. _-].*)?")
                && !lower.matches(".*\\.(pem|pfx|p12|kdbx|key|dpapi|lnk|url)$");
    }

    public static boolean localAbsolutePath(String value) {
        return value != null && value.length() <= 240 && value.length() > 3
                && value.substring(0, 3).matches("[A-Za-z]:[/\\\\]") && safePath(value.substring(3));
    }

    private static boolean safePath(String path) {
        if (path.length() > 240) return false;
        for (String name : path.split("[/\\\\]", -1)) if (!safeName(name)) return false;
        return true;
    }

    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)\\b(?:bearer\\s+\\S+|sk-[a-z0-9._-]{8,}|(?:password|token|credential|api[_ -]?key)\\s*[:=]\\s*\\S+)");

    public static boolean sensitive(String value) { return SENSITIVE.matcher(value).find(); }

    /** Masks secret-looking text so that useful output is not rejected as a whole by {@link #validOutput}. */
    public static String redact(String value) { return SENSITIVE.matcher(value).replaceAll("[đã ẩn]"); }

    public static boolean https(String value) {
        try {
            var uri = URI.create(value);
            String host = uri.getHost();
            return "https".equalsIgnoreCase(uri.getScheme()) && host != null && host.contains(".")
                    && !host.endsWith(".") && host.matches("(?i)[a-z0-9.-]+")
                    && !host.matches("[0-9.]+") && !host.equalsIgnoreCase("localhost")
                    && !host.toLowerCase(Locale.ROOT).matches(".*\\.(localhost|local|internal|onion|home|lan|test|invalid)")
                    && uri.getRawUserInfo() == null && !sensitive(value)
                    && (uri.getPort() == -1 || uri.getPort() == 443);
        } catch (IllegalArgumentException invalid) { return false; }
    }

    public static boolean validOutput(String code, JsonNode output) {
        if ("youtube_entities".equals(code)) return IntelligenceEvidence.youtube(output);
        if ("get_process_memory".equals(code)) return IntelligenceEvidence.processes(output);
        if (output != null && output.isObject()
                && ("get_battery_information".equals(code) || "get_system_metrics".equals(code))) {
            if (!IntelligenceEvidence.system(code, output)) return false;
            var legacy = (com.fasterxml.jackson.databind.node.ObjectNode) output.deepCopy();
            legacy.remove(java.util.List.of("sampledAt", "acConnected"));
            output = legacy;
        }
        if ("browser_open_in".equals(code) && output != null && output.has("launchPid")) {
            return output.size() == 4 && output.path("launchPid").isIntegralNumber()
                    && output.path("launchPid").asLong() > 0 && output.path("browser").isTextual()
                    && output.path("applicationId").asText().matches("[a-f0-9]{64}")
                    && BrowserDestination.navigation(output.path("url").asText()) && !sensitive(output.path("url").asText());
        }
        if (ToolProtocol.OPEN_APPLICATION.equals(code) && output != null && output.has("applicationId")) {
            return output.path("applicationId").asText().matches("[a-f0-9]{64}")
                    && output.path("name").isTextual() && output.path("started").asBoolean()
                    && output.path("processId").asLong() > 0;
        }
        var definition = get(code);
        if (definition == null || output == null || !output.isObject()
                || output.size() != definition.resultFields().size()) return false;
        var fields = definition.resultFields().fields();
        while (fields.hasNext()) {
            var field = fields.next();
            var value = output.path(field.getKey());
            String type = field.getValue().asText();
            if (type.startsWith("nullable") && value.isNull()) continue;
            if (type.startsWith("nullable")) type = type.substring(8).toLowerCase(Locale.ROOT);
            boolean valid = switch (type) {
                case "string" -> value.isTextual() && value.asText().length() <= 800 && !sensitive(value.asText());
                case "integer" -> value.isIntegralNumber();
                case "number" -> value.isNumber() && Double.isFinite(value.asDouble());
                case "boolean" -> value.isBoolean();
                case "array" -> validEntries(field.getKey(), value);
                default -> false;
            };
            if (!valid) return false;
        }
        return true;
    }

    private static boolean validEntries(String key, JsonNode value) {
        if (!value.isArray() || value.size() > 12) return false;
        for (JsonNode entry : value) {
            if ("roots".equals(key)) {
                if (!entry.isTextual() || !entry.asText().matches("DOCUMENTS|DOWNLOADS|DESKTOP|CUSTOM_[A-Z0-9_]{1,20}")) return false;
                continue;
            }
            if (!entry.isObject()) return false;
            if ("windows".equals(key)) {
                if (entry.size() != 2 || !entry.path("app").isTextual() || entry.path("app").asText().length() > 60
                        || sensitive(entry.path("app").asText()) || !entry.path("title").isTextual()
                        || entry.path("title").asText().length() > 60 || sensitive(entry.path("title").asText())) return false;
                continue;
            }
            if ("entries".equals(key)) {
                if (entry.size() != 2 || !entry.path("path").isTextual() || !safePath(entry.path("path").asText())
                        || !entry.path("directory").isBoolean()) return false;
            } else if (entry.size() != 3 || !entry.path("tabId").asText().matches("[0-9a-f-]{36}")
                    || !entry.path("url").isTextual() || (!entry.path("url").asText().isEmpty()
                        && !https(entry.path("url").asText()))
                    || !entry.path("title").isTextual() || sensitive(entry.path("title").asText())) {
                return false;
            }
        }
        return true;
    }

    public record Definition(String code, String category, JsonNode inputSchema, JsonNode resultFields) {}
}

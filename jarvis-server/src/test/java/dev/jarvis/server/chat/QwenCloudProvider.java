package dev.jarvis.server.chat;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

import static dev.jarvis.server.chat.AiProvider.*;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
class QwenCloudProvider {

    private static final Set<String> LEGACY_HOSTS = Set.of("dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com",
            "cn-hongkong.dashscope.aliyuncs.com", "dashscope-us.aliyuncs.com");
    static final List<String> MODELS = List.of("qwen-plus-character", "qwen-flash-character", "qwen-plus", "qwen3.7-plus", "qwen3.8-flash");
    private static final Set<String> STRUCTURED_MODELS = Set.of("qwen-plus", "qwen3.7-plus", "qwen3.8-flash");
    private static final int MAX_RESPONSE_BYTES = 65_536;
    static final String SYSTEM = """
            Reply briefly in the user's language. NEXA has a Windows Agent that can open supported apps
            and websites, adjust audio, inspect system status and perform registered file operations
            within approved folders. The NEXA router and policy handle direct actions separately.
            Never claim an action has run without an Agent result. Do not emit action calls or shell commands,
            or request secrets, arbitrary file access, executable paths or permission changes.
            """;

    private final LegacyAiSettings.Qwen settings;
    private final AiSettings.Limits limits;
    private final URI endpoint;
    private final ObjectMapper json;
    private final HttpClient http;
    private final TransportTestPrefix prompts;
    private final Map<String, Observation> observations = new ConcurrentHashMap<>();

    QwenCloudProvider(LegacyAiSettings settings, ObjectMapper json) {
        this(settings, json, TransportTestPrefix.legacy());
    }

    @Autowired
    QwenCloudProvider(LegacyAiSettings settings, ObjectMapper json, TransportTestPrefix prompts) {
        this(settings, json, HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(Math.min(10, settings.limits().requestTimeoutSeconds()))).build(), prompts);
    }

    QwenCloudProvider(LegacyAiSettings settings, ObjectMapper json, HttpClient http) {
        this(settings, json, http, TransportTestPrefix.legacy());
    }

    QwenCloudProvider(LegacyAiSettings settings, ObjectMapper json, HttpClient http, TransportTestPrefix prompts) {
        this.prompts = prompts;
        this.settings = settings.qwen();
        this.limits = settings.limits();
        this.endpoint = endpoint(this.settings.baseUrl());
        this.json = json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.http = http;
    }

    Status status(String model) {
        String reason = null;
        if (!settings.enabled()) {
            reason = "PROVIDER_DISABLED";
        } else if (endpoint == null || settings.apiKey() == null || settings.apiKey().isBlank()
                || !settings.apiKey().matches("[!-~]{12,256}")) {
            reason = "PROVIDER_CONFIG_INVALID";
        } else if (model == null || !MODELS.contains(model)) {
            reason = "MODEL_NOT_ALLOWED";
        }
        return new Status("qwen", model, reason == null, reason, model == null ? null : observations.get(model));
    }

    boolean containsConfiguredKey(String text) {
        return settings.apiKey() != null && settings.apiKey().length() >= 12 && text.contains(settings.apiKey());
    }

    Reply respond(String model, List<ContextMessage> context) throws InterruptedException {
        return respond(model, context, SYSTEM, false);
    }

    Reply interpret(String model, List<ContextMessage> context, String catalog) throws InterruptedException {
        return respond(model, context, prompts.message("qwen", catalog), true);
    }
    private Reply respond(String model, List<ContextMessage> context, String system, boolean planner) throws InterruptedException {
        if (!status(model).available()) {
            throw new Failure("PROVIDER_UNAVAILABLE");
        }
        for (ContextMessage message : context) {
            if (ChatText.containsCredential(message.content()) || containsConfiguredKey(message.content())) {
                throw new Failure("SENSITIVE_CONTENT");
            }
        }
        long started = System.nanoTime();
        Integer status = null;
        try {
            var body = json.createObjectNode();
            body.put("model", model).put("stream", false).put("max_tokens", limits.maxOutputTokens());
            if (STRUCTURED_MODELS.contains(model) && planner) {
                body.putObject("response_format").put("type", "json_object");
                if (model.equals("qwen-plus")) body.put("enable_thinking", false);
            }
            var messages = body.putArray("messages");
            messages.add(json.valueToTree(new ContextMessage("system", system)));
            context.forEach(message -> messages.add(json.valueToTree(message)));
            var request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(limits.requestTimeoutSeconds()))
                    .header("Authorization", "Bearer " + settings.apiKey())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
            var pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
            HttpResponse<byte[]> response;
            try {
                response = pending.get(limits.requestTimeoutSeconds(), TimeUnit.SECONDS);
            } catch (TimeoutException timeout) {
                pending.cancel(true);
                throw new Failure("PROVIDER_TIMEOUT");
            } catch (InterruptedException cancelled) {
                pending.cancel(true);
                throw cancelled;
            } catch (ExecutionException failed) {
                throw new Failure(failed.getCause() instanceof java.net.http.HttpTimeoutException
                        ? "PROVIDER_TIMEOUT" : "PROVIDER_UNAVAILABLE");
            }
            status = response.statusCode();
            if (status != 200) {
                throw new Failure(httpFailure(status, response.body()));
            }
            Reply reply = planner ? parsePlan(response.body()) : parse(response.body());
            if (reply.text() != null && (containsConfiguredKey(reply.text()) || ChatText.containsCredential(reply.text()))) {
                throw new Failure("SENSITIVE_CONTENT");
            }
            observe(model, status, started, reply.usage(), null);
            return reply;
        } catch (IOException invalid) {
            observe(model, status, started, null, "PROVIDER_RESPONSE_INVALID");
            throw new Failure("PROVIDER_RESPONSE_INVALID");
        } catch (Failure failure) {
            observe(model, status, started, null, failure.code());
            throw failure;
        }
    }

    private void observe(String model, Integer status, long started, Usage usage, String error) {
        observations.put(model, new Observation(Instant.now(), status,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), usage, error));
    }

    Reply parse(byte[] data) throws IOException { return parse(data, 4000); }
    // Match the legacy transport envelope bound; keep conversational replies at 4000 characters.
    Reply parsePlan(byte[] data) throws IOException { return parse(data, 16000); }
    private Reply parse(byte[] data, int maxChars) throws IOException {
        if (data.length == 0 || data.length > MAX_RESPONSE_BYTES) {
            throw new Failure("PROVIDER_RESPONSE_INVALID", "BODY_SIZE");
        }
        var root = json.readTree(data);
        var choices = root.path("choices");
        if (!choices.isArray() || choices.size() != 1) {
            throw new Failure("PROVIDER_RESPONSE_INVALID", "CHOICES_SHAPE");
        }
        var choice = choices.get(0);
        String finishReason = choice.path("finish_reason").asText();
        if (finishReason.equals("length")) throw new Failure("PROVIDER_RESPONSE_TRUNCATED", "FINISH_LENGTH");
        var message = choice.path("message");
        if (!message.isObject()
                || "content_filter".equals(choice.path("finish_reason").asText())) {
            throw new Failure("PROVIDER_RESPONSE_INVALID", "MESSAGE_SHAPE");
        }
        var calls = message.path("tool_calls");
        if ((!calls.isMissingNode() && !calls.isNull() && !(calls.isArray() && calls.isEmpty()))
                || message.hasNonNull("function_call")) {
            throw new Failure("PROVIDER_RESPONSE_INVALID", "UNEXPECTED_TOOL_CALLS");
        }
        var usage = usage(root.path("usage"));
        String text = message.path("content").textValue();
        if (text == null) throw new Failure("PROVIDER_RESPONSE_INVALID", "CONTENT_TYPE");
        if (text.isBlank()) throw new Failure("PROVIDER_RESPONSE_INVALID", "CONTENT_EMPTY");
        if (text.length() > maxChars) throw new Failure("PROVIDER_RESPONSE_INVALID", "CONTENT_LIMIT");
        return new Reply(text.strip(), null, usage, Set.of("stop","length","content_filter","tool_calls").contains(finishReason) ? finishReason : "unknown");
    }

    private static Usage usage(JsonNode usage) {
        JsonNode input = usage.path("prompt_tokens");
        JsonNode output = usage.path("completion_tokens");
        return input.isIntegralNumber() && output.isIntegralNumber() && input.canConvertToInt()
                && output.canConvertToInt() && input.intValue() >= 0 && output.intValue() >= 0
                ? new Usage(input.intValue(), output.intValue()) : null;
    }

    static String httpFailure(int status, byte[] body) {
        String error = new String(body, 0, Math.min(body.length, 4096), java.nio.charset.StandardCharsets.UTF_8)
                .toLowerCase(Locale.ROOT);
        if (status == 402 || ((status == 400 || status == 403 || status == 429)
                && (error.contains("quota") || error.contains("freetieronly") || error.contains("insufficient")))) {
            return "PROVIDER_QUOTA";
        }
        if (status == 401 || status == 403) {
            return "PROVIDER_AUTH";
        }
        if (status == 429) {
            return "PROVIDER_RATE_LIMIT";
        }
        return "PROVIDER_UNAVAILABLE";
    }

    static URI endpoint(String base) {
        if (base == null || base.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(base.strip());
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getPort() != -1
                    || !"/compatible-mode/v1".equals(uri.getRawPath().replaceFirst("/$", ""))) {
                return null;
            }
            if (!LEGACY_HOSTS.contains(host) && !host.matches("[a-z0-9-]+\\.[a-z0-9-]+\\.maas\\.aliyuncs\\.com")) {
                return null;
            }
            return URI.create("https://" + host + "/compatible-mode/v1/chat/completions");
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}

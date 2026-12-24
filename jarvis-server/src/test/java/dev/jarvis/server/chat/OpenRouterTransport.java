package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.core.JsonParser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

class OpenRouterTransport {
    static final URI ENDPOINT = URI.create("https://openrouter.ai/api/v1/chat/completions");
    private final OpenRouterSettings settings;
    private final ObjectMapper json;
    private final GeminiPlanSchema schemas;
    private final QwenCloudProvider decoder;
    private final HttpClient http;
    private final TransportTestPrefix prompts;
    OpenRouterTransport(OpenRouterSettings settings, ObjectMapper json, GeminiPlanSchema schemas, QwenCloudProvider decoder) {
        this(settings, json, schemas, decoder, TransportTestPrefix.legacy());
    }
    @Autowired OpenRouterTransport(OpenRouterSettings settings, ObjectMapper json, GeminiPlanSchema schemas, QwenCloudProvider decoder, TransportTestPrefix prompts) {
        this(settings, json, schemas, decoder, HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10)).build(), prompts);
    }
    OpenRouterTransport(OpenRouterSettings settings, ObjectMapper json, GeminiPlanSchema schemas, QwenCloudProvider decoder, HttpClient http) {
        this(settings, json, schemas, decoder, http, TransportTestPrefix.legacy());
    }
    OpenRouterTransport(OpenRouterSettings settings, ObjectMapper json, GeminiPlanSchema schemas, QwenCloudProvider decoder, HttpClient http, TransportTestPrefix prompts) {
        this.prompts = prompts;
        this.settings = settings; this.schemas = schemas; this.decoder = decoder; this.http = http;
        this.json = json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }
    ObjectNode request(OpenRouterPreferences.Model model, String context, String catalog) {
        if (!OpenRouterPreferences.freeId(model.id())) throw new AiProvider.Failure("MODEL_NOT_ALLOWED");
        var body = json.createObjectNode().put("model", model.id()).put("stream", false)
                .put("max_tokens", settings.maxOutputTokens());
        body.putObject("provider").put("allow_fallbacks", false).put("require_parameters", true).putObject("max_price")
                .put("prompt", 0).put("completion", 0).put("request", 0);
        // Route each model ourselves: OpenRouter's models[] fallback can also retry moderation refusals.
        if (model.format() == OpenRouterPreferences.Format.JSON_SCHEMA) {
            var schema = body.putObject("response_format").put("type", "json_schema").putObject("json_schema");
            schema.put("name", "nexa_plan").put("strict", true).set("schema", schemas.create(catalog));
        } else if (model.format() == OpenRouterPreferences.Format.JSON) {
            body.putObject("response_format").put("type", "json_object");
        }
        if (model.id().equals("meta/muse-ember-1.1:free")) body.putObject("reasoning").put("effort", "minimal");
        // Free Ultra defaults to high reasoning; avoid that optional mode for bounded-latency planning.
        if (model.id().equals("nvidia/nemotron-3-ultra-550b-a55b:free")) body.putObject("reasoning").put("effort", "none");
        var messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", prompts.message("openrouter", catalog));
        messages.addObject().put("role", "user").put("content", context);
        return body;
    }
    AiProvider.Reply call(OpenRouterPreferences.Model model, String context, String catalog, Duration timeout) throws InterruptedException {
        if (!settings.configured()) throw new AiProvider.Failure("PROVIDER_CONFIG_INVALID");
        if (ChatText.containsCredential(context) || settings.containsKey(context)
                || ChatText.containsCredential(catalog) || settings.containsKey(catalog)) throw new AiProvider.Failure("SENSITIVE_CONTENT");
        CompletableFuture<HttpResponse<byte[]>> pending = null;
        try {
            var request = HttpRequest.newBuilder(ENDPOINT).timeout(timeout).header("Authorization", "Bearer " + settings.apiKey())
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(request(model, context, catalog)))).build();
            pending = http.sendAsync(request, info -> new BoundedBody());
            HttpResponse<byte[]> response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            byte[] data = response.body();
            if (data.length == 0 || data.length > 65_536) throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID", "BODY_SIZE");
            if (response.statusCode() != 200) throw fault(response.statusCode(), data, response.headers(), Instant.now());
            var root = json.readTree(data);
            if (root.hasNonNull("error")) throw fault(root.path("error").path("code").asInt(500), data, response.headers(), Instant.now());
            String actual = root.path("model").asText();
            if (!actual.equals(model.id()) && !actual.equals(model.id().replace(":free", "")))
                throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID", "MODEL_IDENTITY");
            if (root.path("choices").path(0).path("message").hasNonNull("refusal"))
                throw new AiProvider.Failure("PROVIDER_CONTENT_FILTER");
            var reply = decoder.parsePlan(data);
            if (!"stop".equals(reply.finishReason())) throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID", "FINISH_REASON");
            if (ChatText.containsCredential(reply.text()) || settings.containsKey(reply.text())) throw new AiProvider.Failure("SENSITIVE_CONTENT");
            return reply;
        } catch (InterruptedException interrupted) {
            if (pending != null) pending.cancel(true);
            throw interrupted;
        } catch (TimeoutException timeoutFailure) {
            if (pending != null) pending.cancel(true);
            throw new AiProvider.Failure("PROVIDER_TIMEOUT");
        } catch (ExecutionException unavailable) {
            throw new AiProvider.Failure(unavailable.getCause() instanceof AiProvider.Failure ? "PROVIDER_RESPONSE_INVALID" : "PROVIDER_UNAVAILABLE");
        } catch (IOException invalid) {
            throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID", "RESPONSE_JSON");
        }
    }
    // Complete only after the bounded body arrives, so the same deadline covers headers and body.
    static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private java.util.concurrent.Flow.Subscription subscription;
        public CompletionStage<byte[]> getBody() { return result; }
        public void onSubscribe(java.util.concurrent.Flow.Subscription value) {
            subscription = value;
            result.whenComplete((body, failure) -> { if (result.isCancelled()) value.cancel(); });
            value.request(1);
        }
        public void onNext(List<java.nio.ByteBuffer> buffers) {
            for (var buffer : buffers) {
                if (buffer.remaining() > 65_536 - bytes.size()) {
                    subscription.cancel(); result.completeExceptionally(new AiProvider.Failure("PROVIDER_RESPONSE_INVALID")); return;
                }
                byte[] chunk = new byte[buffer.remaining()]; buffer.get(chunk); bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        public void onError(Throwable failure) { result.completeExceptionally(failure); }
        public void onComplete() { result.complete(bytes.toByteArray()); }
    }
    static Fault fault(int status, byte[] body, HttpHeaders headers, Instant now) {
        String text = new String(body, java.nio.charset.StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        // Only explicit shared daily-limit evidence is labelled account-wide; an arbitrary 429 is not.
        boolean account = status == 429 && (text.contains("free-models-per-day")
                || text.contains("free model requests per day") || text.contains("free requests per day"));
        String code = account ? "OPENROUTER_ACCOUNT_QUOTA" : switch (status) {
            case 401, 403 -> "PROVIDER_AUTH";
            case 402 -> "OPENROUTER_ACCOUNT_CREDIT";
            case 429 -> "OPENROUTER_MODEL_RATE_LIMIT";
            case 404 -> "OPENROUTER_MODEL_UNAVAILABLE";
            case 502, 503 -> "PROVIDER_OVERLOADED";
            default -> "PROVIDER_REQUEST_REJECTED";
        };
        long seconds = account ? 3600 : status == 404 ? 600 : 60;
        String retry = headers.firstValue("Retry-After").orElse("");
        try { seconds = Long.parseLong(retry); }
        catch (NumberFormatException invalid) {
            try { seconds = Duration.between(now, ZonedDateTime.parse(retry, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()).getSeconds(); }
            catch (java.time.DateTimeException ignored) { /* Keep the conservative default when no valid retry time is supplied. */ }
        }
        return new Fault(code, now.plusSeconds(Math.clamp(seconds, 1, 86_400)), status == 429 && !account || Set.of(404,502,503).contains(status));
    }
    static final class Fault extends RuntimeException {
        final String code; final Instant retryAt; final boolean fallback;
        Fault(String code, Instant retryAt, boolean fallback) { super(code); this.code = code; this.retryAt = retryAt; this.fallback = fallback; }
    }
}

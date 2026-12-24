package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.JsonParser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;

/** Provider-reported shared quota and content-free observations; never invent a per-model balance. */
class OpenRouterQuota {
    static final URI ENDPOINT = URI.create("https://openrouter.ai/api/v1/key");
    record Snapshot(Instant checkedAt, String errorCode, Long dailyLimit, Long dailyUsed, Long dailyRemaining, boolean stale) {}
    record ModelView(String model, Long quotaRemaining, long attempts, long succeeded, long failed,
                     long inputTokens, long outputTokens, long unreportedUsage, String lastError, Instant lastAttemptAt) {}
    private static final class Counts {
        long attempts, succeeded, failed, input, output, unreported;
        String lastError; Instant lastAttempt;
        synchronized void add(AiProvider.Usage usage, String error, Instant at) {
            attempts++; if (error == null) succeeded++; else failed++;
            if (usage == null) unreported++; else { input += usage.inputTokens(); output += usage.outputTokens(); }
            lastError = error; lastAttempt = at;
        }
        synchronized ModelView view(String id) { return new ModelView(id, null, attempts, succeeded, failed, input, output, unreported, lastError, lastAttempt); }
    }
    private final OpenRouterSettings settings;
    private final ObjectMapper json;
    private final HttpClient http;
    private final Clock clock;
    private final Map<String, Counts> observed = new ConcurrentHashMap<>();
    private final LongAdder calls = new LongAdder();
    private volatile Snapshot snapshot = new Snapshot(null, "QUOTA_NOT_CHECKED", null, null, null, false);
    private volatile Instant lastRefresh;
    private volatile long callsAtCheck;
    @Autowired OpenRouterQuota(OpenRouterSettings settings, ObjectMapper json) {
        this(settings, json, HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5)).build(), Clock.systemUTC());
    }
    OpenRouterQuota(OpenRouterSettings settings, ObjectMapper json, HttpClient http, Clock clock) {
        this.settings = settings; this.json = json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS); this.http = http; this.clock = clock;
    }
    Snapshot snapshot() {
        var s = snapshot;
        return new Snapshot(s.checkedAt(), s.errorCode(), s.dailyLimit(), s.dailyUsed(), s.dailyRemaining(), calls.sum() > callsAtCheck);
    }
    synchronized Snapshot refresh() {
        Instant now = clock.instant();
        if (lastRefresh != null && now.isBefore(lastRefresh.plusSeconds(30))) return snapshot();
        lastRefresh = now;
        long before = calls.sum();
        if (!settings.configured()) { snapshot = unavailable(now, "PROVIDER_CONFIG_INVALID"); callsAtCheck = before; return snapshot(); }
        CompletableFuture<HttpResponse<byte[]>> pending = null;
        try {
            var request = HttpRequest.newBuilder(ENDPOINT).timeout(Duration.ofSeconds(5))
                    .header("Authorization", "Bearer " + settings.apiKey()).GET().build();
            pending = http.sendAsync(request, info -> new OpenRouterTransport.BoundedBody());
            var response = pending.get(5, TimeUnit.SECONDS);
            if (response.statusCode() != 200) {
                snapshot = unavailable(now, response.statusCode() == 401 || response.statusCode() == 403 ? "PROVIDER_AUTH"
                        : response.statusCode() == 429 ? "QUOTA_REFRESH_RATE_LIMIT" : "QUOTA_REFRESH_UNAVAILABLE");
            } else { snapshot = parse(response.body(), now); }
        } catch (InterruptedException interrupted) {
            if (pending != null) pending.cancel(true);
            Thread.currentThread().interrupt(); snapshot = unavailable(now, "QUOTA_REFRESH_INTERRUPTED");
        } catch (TimeoutException timeout) {
            if (pending != null) pending.cancel(true);
            snapshot = unavailable(now, "PROVIDER_TIMEOUT");
        } catch (ExecutionException | java.io.IOException invalid) { snapshot = unavailable(now, "QUOTA_REFRESH_UNAVAILABLE"); }
        callsAtCheck = before;
        return snapshot();
    }
    Snapshot parse(byte[] data, Instant at) throws java.io.IOException {
        if (data == null || data.length == 0 || data.length > 65_536) return unavailable(at, "QUOTA_RESPONSE_INVALID");
        var root = json.readTree(data);
        if (root == null || !root.path("data").isObject()) return unavailable(at, "QUOTA_RESPONSE_INVALID");
        var daily = root.path("data").path("free_model_daily_requests");
        Long limit = number(daily.path("limit")), used = number(daily.path("used")), remaining = number(daily.path("remaining"));
        if (remaining == null && limit != null && used != null) remaining = Math.max(0, limit - used);
        if (remaining != null && limit != null && remaining > limit) return unavailable(at, "QUOTA_RESPONSE_INVALID");
        return new Snapshot(at, limit == null && used == null && remaining == null ? "QUOTA_NOT_REPORTED" : null, limit, used, remaining, false);
    }
    private static Long number(JsonNode n) { return n.isIntegralNumber() && n.canConvertToLong() && n.longValue() >= 0 ? n.longValue() : null; }
    private static Snapshot unavailable(Instant at, String error) { return new Snapshot(at, error, null, null, null, false); }
    void observe(String model, AiProvider.Usage usage, String error) {
        if (!OpenRouterPreferences.freeId(model)) return;
        calls.increment();
        // Only the configured models are displayed; bound observations when owners replace their lists repeatedly.
        if (!observed.containsKey(model) && observed.size() >= 64) return;
        observed.computeIfAbsent(model, id -> new Counts()).add(usage, error, clock.instant());
    }
    List<ModelView> models(List<OpenRouterPreferences.Model> models) {
        return models.stream().map(model -> {
            Counts count = observed.get(model.id());
            return count == null ? new ModelView(model.id(), null, 0, 0, 0, 0, 0, 0, null, null) : count.view(model.id());
        }).toList();
    }
}

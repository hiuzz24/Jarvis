package dev.jarvis.server.chat;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
class GroqTransport {
    static final URI ENDPOINT=URI.create("https://api.groq.com/openai/v1/chat/completions");
    record Limits(Integer remainingRequests, Integer remainingTokens, String resetRequests, String resetTokens, Instant observedAt) {}
    private final GroqSettings settings; private final ObjectMapper json; private final GroqPlanSchema schemas;
    private final QwenCloudProvider decoder; private final HttpClient http; private final TransportTestPrefix prompts;
    private final Map<String,Limits> limits=new ConcurrentHashMap<>();
    GroqTransport(GroqSettings settings,ObjectMapper json,GroqPlanSchema schemas,QwenCloudProvider decoder) {
        this(settings,json,schemas,decoder,TransportTestPrefix.legacy());
    }
    @Autowired GroqTransport(GroqSettings settings,ObjectMapper json,GroqPlanSchema schemas,QwenCloudProvider decoder,TransportTestPrefix prompts) {
        this(settings,json,schemas,decoder,HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(10)).build(),prompts);
    }
    GroqTransport(GroqSettings settings,ObjectMapper json,GroqPlanSchema schemas,QwenCloudProvider decoder,HttpClient http) {
        this(settings,json,schemas,decoder,http,TransportTestPrefix.legacy());
    }
    GroqTransport(GroqSettings settings,ObjectMapper json,GroqPlanSchema schemas,QwenCloudProvider decoder,HttpClient http,TransportTestPrefix prompts) {
        this.prompts=prompts;
        this.settings=settings;this.schemas=schemas;this.decoder=decoder;this.http=http;
        this.json=json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }
    Map<String,Limits> limits() { return Map.copyOf(limits); }
    ObjectNode request(String model,String context,String catalog) {
        if(!GroqPreferences.MODELS.contains(model))throw new AiProvider.Failure("MODEL_NOT_ALLOWED");
        var body=json.createObjectNode().put("model",model).put("stream",false).put("max_completion_tokens",settings.maxOutputTokens()).put("temperature",0)
                .put("reasoning_effort",model.startsWith("qwen/")?"none":"low");
        if(model.startsWith("openai/"))body.put("include_reasoning",false);else body.put("reasoning_format","hidden");
        var schema=body.putObject("response_format").put("type","json_schema").putObject("json_schema");
        schema.put("name","nexa_plan").put("strict",true).set("schema",schemas.create(catalog));
        var messages=body.putArray("messages");
        messages.addObject().put("role","system").put("content",prompts.message("groq",catalog));
        messages.addObject().put("role","user").put("content",context);
        return body;
    }
    AiProvider.Reply call(String model,String context,String catalog,Duration timeout) throws InterruptedException {
        if(!settings.configured())throw new AiProvider.Failure("PROVIDER_CONFIG_INVALID");
        if(ChatText.containsCredential(context)||ChatText.containsCredential(catalog)||settings.containsKey(context)||settings.containsKey(catalog))
            throw new AiProvider.Failure("SENSITIVE_CONTENT");
        CompletableFuture<HttpResponse<byte[]>> pending=null;
        try {
            var body=request(model,context,catalog);
            var req=HttpRequest.newBuilder(ENDPOINT).timeout(timeout).header("Authorization","Bearer "+settings.apiKey())
                    .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();
            pending=http.sendAsync(req,info->new OpenRouterTransport.BoundedBody());
            var response=pending.get(timeout.toMillis(),TimeUnit.MILLISECONDS);
            observe(model,response.headers());
            var raw=response.body();if(raw.length==0||raw.length>65536)throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID","BODY_SIZE");
            if(response.statusCode()!=200) {
                if(response.statusCode()==400&&json.readTree(raw).path("error").path("code").asText().equals("json_validate_failed"))
                    throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID","JSON_SCHEMA_VALIDATION");
                throw fault(response.statusCode(),response.headers(),Instant.now());
            }
            var root=json.readTree(raw);
            if(!root.path("model").asText().equals(model))throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID","MODEL_IDENTITY");
            if(root.hasNonNull("error"))throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID","ERROR_ENVELOPE");
            if(root.path("choices").path(0).path("message").hasNonNull("refusal"))throw new AiProvider.Failure("PROVIDER_CONTENT_FILTER");
            var reply=decoder.parsePlan(raw);
            if(!reply.finishReason().equals("stop"))throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID","FINISH_REASON");
            if(ChatText.containsCredential(reply.text())||settings.containsKey(reply.text()))throw new AiProvider.Failure("SENSITIVE_CONTENT");
            var normalized=schemas.omitOptionalNulls(json.readTree(reply.text()),schemas.create(catalog));
            return new AiProvider.Reply(normalized.toString(),null,reply.usage(),reply.finishReason());
        } catch(InterruptedException e) { if(pending!=null)pending.cancel(true);throw e;
        } catch(TimeoutException e) { if(pending!=null)pending.cancel(true);throw new AiProvider.Failure("PROVIDER_TIMEOUT");
        } catch(ExecutionException e) { throw new AiProvider.Failure(e.getCause() instanceof AiProvider.Failure?"PROVIDER_RESPONSE_INVALID":"PROVIDER_UNAVAILABLE");
        } catch(IOException e) { throw new AiProvider.Failure("PROVIDER_RESPONSE_INVALID","RESPONSE_JSON"); }
    }
    private void observe(String model,HttpHeaders h) {
        limits.put(model,new Limits(count(h,"x-ratelimit-remaining-requests"),count(h,"x-ratelimit-remaining-tokens"),
                reset(h,"x-ratelimit-reset-requests"),reset(h,"x-ratelimit-reset-tokens"),Instant.now()));
    }
    private static Integer count(HttpHeaders h,String name) {
        try {int value=Integer.parseInt(h.firstValue(name).orElse(""));return value>=0?value:null;}catch(NumberFormatException invalid){return null;}
    }
    private static String reset(HttpHeaders h,String name) {
        String value=h.firstValue(name).orElse("");return value.matches("[0-9.dhms]{1,32}")?value:null;
    }
    static Fault fault(int status,HttpHeaders headers,Instant now) {
        String code=switch(status) {case 401,403->"PROVIDER_AUTH";case 402->"PROVIDER_QUOTA";case 429->"PROVIDER_RATE_LIMIT";
            case 404->"MODEL_NOT_AVAILABLE";case 502,503->"PROVIDER_OVERLOADED";default->"PROVIDER_REQUEST_REJECTED";};
        long seconds=60;try{seconds=(long)Math.ceil(Double.parseDouble(headers.firstValue("retry-after").orElse("60")));}catch(NumberFormatException invalid){/* Conservative cooldown. */}
        return new Fault(code,now.plusSeconds(Math.clamp(seconds,1,86400)),Set.of(404,429,502,503).contains(status));
    }
    static final class Fault extends RuntimeException {
        final String code;final Instant retryAt;final boolean fallback;
        Fault(String code,Instant retryAt,boolean fallback){super(code);this.code=code;this.retryAt=retryAt;this.fallback=fallback;}
    }
}

package dev.jarvis.server.devices;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import dev.jarvis.shared.protocol.VoiceAudio;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.http.*;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;
@Component
@EnableConfigurationProperties(GroqAsrSettings.class)
class GroqAsr {
    static final URI ENDPOINT=URI.create("https://api.groq.com/openai/v1/audio/transcriptions");
    static final String MODEL="whisper-large-v3";
    // Static vocabulary only. Do not include device data, conversation history or example commands.
    private static final String SPELLING="Lời nói tiếng Việt xen tên riêng tiếng Anh. Trình duyệt Brave, Chrome, Edge. Dịch vụ YouTube, Spotify, GitHub. Trợ lý NEXA trên Windows.";
    private final GroqAsrSettings settings;private final ObjectMapper json;private final HttpClient http;
    @Autowired GroqAsr(GroqAsrSettings settings,ObjectMapper json) {
        this(settings,json,HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NEVER).build());
    }
    GroqAsr(GroqAsrSettings settings,ObjectMapper json,HttpClient http) {
        this.settings=settings;this.json=json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);this.http=http;
    }
    boolean available(){return settings.configured();}
    static byte[] multipart(byte[] pcm,String boundary) {
        if(pcm==null||pcm.length<2||pcm.length>VoiceAudio.MAX_PCM||pcm.length%2!=0||!boundary.matches("[a-zA-Z0-9-]{1,80}"))throw new IllegalArgumentException("Invalid audio frame");
        var bytes=new ByteArrayOutputStream();
        for(var field:java.util.Map.of("model",MODEL,"response_format","json","language","vi","prompt",SPELLING).entrySet())
            bytes.writeBytes(("--"+boundary+"\r\nContent-Disposition: form-data; name=\""+field.getKey()+"\"\r\n\r\n"+field.getValue()+"\r\n").getBytes(StandardCharsets.UTF_8));
        bytes.writeBytes(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"command.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        bytes.writeBytes(PcmWav.encode(levelCommand(pcm)));bytes.writeBytes(("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.US_ASCII));return bytes.toByteArray();
    }
    // One fixed gain per utterance. Preserve pauses and never boost near-silence or loud input.
    private static byte[] levelCommand(byte[] pcm) {
        var source = java.nio.ByteBuffer.wrap(pcm).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int peak = 0;
        while (source.hasRemaining()) peak = Math.max(peak, Math.abs((int) source.get()));
        if (peak < 128 || peak >= 8192) return pcm;
        double gain = Math.min(4.0, 8192.0 / peak);
        byte[] result = new byte[pcm.length];
        var target = java.nio.ByteBuffer.wrap(result).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        source.rewind();
        while (source.hasRemaining()) target.put((short) Math.round(source.get() * gain));
        return result;
    }

    enum Failure { GROQ_NOT_CONFIGURED, GROQ_AUTH, GROQ_RATE_LIMIT, GROQ_UNAVAILABLE, GROQ_INVALID_RESPONSE, NO_SPEECH }

    static final class Rejected extends RuntimeException {
        final Failure failure;
        Rejected(Failure failure) { super(failure.name()); this.failure=failure; }
    }

    static String errorCode(Throwable error) {
        while (error instanceof CompletionException && error.getCause()!=null) error=error.getCause();
        return error instanceof Rejected rejected ? rejected.failure.name() : Failure.GROQ_UNAVAILABLE.name();
    }

    CompletableFuture<String> recognize(byte[] pcm) {
        if(!available())return CompletableFuture.failedFuture(new Rejected(Failure.GROQ_NOT_CONFIGURED));
        try {
            String boundary="nexa-"+UUID.randomUUID();
            var request=HttpRequest.newBuilder(ENDPOINT).timeout(Duration.ofSeconds(8)).header("Authorization","Bearer "+settings.apiKey())
                    .header("Content-Type","multipart/form-data; boundary="+boundary).POST(HttpRequest.BodyPublishers.ofByteArray(multipart(pcm,boundary))).build();
            return http.sendAsync(request,HttpResponse.BodyHandlers.ofInputStream()).thenCompose(response->{
                var in=response.body();
                return CompletableFuture.supplyAsync(()->{
                    try(in){
                        if(response.statusCode()!=200) throw new Rejected(switch(response.statusCode()) {
                            case 401, 403 -> Failure.GROQ_AUTH;
                            case 429 -> Failure.GROQ_RATE_LIMIT;
                            default -> Failure.GROQ_UNAVAILABLE;
                        });
                        byte[] bytes=in.readNBytes(32769);
                        if(bytes.length>32768) throw new Rejected(Failure.GROQ_INVALID_RESPONSE);
                        var body=json.readTree(bytes);
                        if(body==null || !body.path("text").isTextual()) throw new Rejected(Failure.GROQ_INVALID_RESPONSE);
                        String text=body.path("text").asText().strip();
                        if(text.length()>1000 || settings.containsKey(text)) throw new Rejected(Failure.GROQ_INVALID_RESPONSE);
                        if(text.isEmpty()) throw new Rejected(Failure.NO_SPEECH);
                        return text;
                    } catch(com.fasterxml.jackson.core.JsonProcessingException malformed) {
                        throw new Rejected(Failure.GROQ_INVALID_RESPONSE);
                    } catch(java.io.IOException network) {
                        throw new Rejected(Failure.GROQ_UNAVAILABLE);
                    }
                }).orTimeout(2,TimeUnit.SECONDS).whenComplete((text,failure)->{
                    if(failure!=null)try{in.close();}catch(java.io.IOException ignored){/* Request already failed closed. */}
                });
            });
        } catch(RuntimeException unavailable) {
            return CompletableFuture.failedFuture(new Rejected(Failure.GROQ_UNAVAILABLE));
        }
    }
}

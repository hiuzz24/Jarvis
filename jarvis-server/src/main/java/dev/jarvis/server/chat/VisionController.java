package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.io.*;
import java.util.*;

/** A single user-reviewed image. Never creates a conversation, task, memory or tool call. */
@RestController
final class VisionController {
    static final int MAX_BODY = 1_450_000;
    private final ObjectMapper json;
    private final CloudConsents consent;
    private final DeepSeekCloudProvider provider;
    private final AiUsage usage;

    VisionController(ObjectMapper json, CloudConsents consent, DeepSeekCloudProvider provider, AiUsage usage) {
        this.json = json.copy().enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.consent = consent;
        this.provider = provider;
        this.usage = usage;
    }

    @PostMapping(path="/api/v1/ai/vision", consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String,String>> describe(Authentication auth, HttpServletRequest request) throws IOException {
        UUID owner=UUID.fromString(auth.getName());
        if(request.getContentLengthLong()>MAX_BODY) return error(413,"IMAGE_SIZE");
        byte[] body=request.getInputStream().readNBytes(MAX_BODY+1);
        try {
            if(body.length>MAX_BODY)return error(413,"IMAGE_SIZE");
            JsonNode input=json.readTree(body);
            if(input==null || !input.isObject() || input.size()!=3 || !input.path("question").isTextual()
                    || !input.path("jpeg").isTextual())return error(400,"INVALID_INPUT");
            if(!input.path("shareImage").isBoolean() || !input.path("shareImage").booleanValue())
                return error(403,"IMAGE_CONSENT_REQUIRED");
            String question=input.path("question").textValue().strip();
            if(question.isBlank() || question.length()>800)return error(400,"INVALID_INPUT");
            if(ChatText.containsCredential(question)||provider.containsConfiguredKey(question))
                return error(400,"SENSITIVE_CONTENT");
            // Text consent alone can never authorize pixels. NEVER still blocks this request.
            var policy=consent.authorize(owner,"deepseek",true);
            if(!provider.status(DeepSeekCloudProvider.MODEL).available())return error(503,"PROVIDER_UNAVAILABLE");
            byte[] pixels=clean(input.path("jpeg").textValue());
            try {
                var receipt=usage.reserveImage(owner,ChatText.bytes(question));
                if(consent.authorize(owner,"deepseek",true).revision()!=policy.revision())
                    return error(403,"CLOUD_CONSENT_REVOKED");
                var reply=provider.describeImage(question,pixels);
                usage.recordImage(receipt,reply.usage());
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("answer",reply.text()));
            }finally{Arrays.fill(pixels,(byte)0);}
        }catch(ResponseStatusException denied){
            return error(403,"CLOUD_CONSENT_DENIED");
        }catch(AiProvider.Failure invalid){
            return error(invalid.code().startsWith("CLOUD_")?429:502,invalid.code());
        }catch(InterruptedException cancelled){
            Thread.currentThread().interrupt();
            return error(503,"INTERRUPTED");
        }catch(IOException|IllegalArgumentException malformed){
            return error(400,"INVALID_IMAGE");
        }finally{Arrays.fill(body,(byte)0);}
    }

    private static ResponseEntity<Map<String,String>> error(int status,String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("code",code));
    }

    // Decode only JPEG. Re-encode visible pixels to strip EXIF, thumbnails and trailing data.
    static byte[] clean(String encoded) throws IOException {
        return cleanJpegBytes(Base64.getDecoder().decode(encoded));
    }

    static byte[] cleanJpegBytes(byte[] data) throws IOException {
        if(data==null || data.length<4 || data.length>1_048_576 || data[0]!=-1 || data[1]!=(byte)0xd8) {
            if(data!=null) Arrays.fill(data,(byte)0);
            throw new IOException();
        }
        var reader=ImageIO.getImageReadersByFormatName("jpeg").next();
        try(var stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(data))){
            reader.setInput(stream,true,true);
            int w=reader.getWidth(0),h=reader.getHeight(0);
            if(w<1 || h<1 || w>1600 || h>1600)throw new IOException();
            var image=reader.read(0);
            var out=new ByteArrayOutputStream();
            try(var sink=new MemoryCacheImageOutputStream(out)){
                if(!ImageIO.write(image,"jpg",sink))throw new IOException();
            }finally{image.flush();}
            if(out.size()>1_048_576)throw new IOException();
            return out.toByteArray();
        }finally{reader.dispose();Arrays.fill(data,(byte)0);}
    }
}

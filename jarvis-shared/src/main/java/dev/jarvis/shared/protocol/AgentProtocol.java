package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;

public final class AgentProtocol {

    public static final int MAX_MESSAGE_BYTES = 1048576;
    public static final int REPLACED = 4001;
    public static final int REVOKED = 4003;
    public static final int HEARTBEAT_SECONDS = 4;

    private AgentProtocol() {
    }

    public static ObjectMapper mapper() {
        return new ObjectMapper()
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
            @JsonSubTypes.Type(value=VoiceProtocol.Control.class,name="voice.control"),
            @JsonSubTypes.Type(value=VoiceProtocol.Start.class,name="voice.start"),
            @JsonSubTypes.Type(value=VoiceProtocol.Stop.class,name="voice.stop"),
            @JsonSubTypes.Type(value=VoiceProtocol.Event.class,name="voice.event"),
            @JsonSubTypes.Type(value = Hello.class, name = "agent.hello"),
            @JsonSubTypes.Type(value = SpeechProtocol.Begin.class, name = "speech.begin"),
            @JsonSubTypes.Type(value = SpeechProtocol.Chunk.class, name = "speech.chunk"),
            @JsonSubTypes.Type(value = SpeechProtocol.Stop.class, name = "speech.stop"),
            @JsonSubTypes.Type(value = SpeechProtocol.Status.class, name = "speech.status"),
            @JsonSubTypes.Type(value = ApplicationProtocol.Refresh.class, name = "applications.refresh"),
            @JsonSubTypes.Type(value = ApplicationProtocol.Item.class, name = "applications.item"),
            @JsonSubTypes.Type(value = Heartbeat.class, name = "agent.heartbeat"),
            @JsonSubTypes.Type(value = HeartbeatAck.class, name = "agent.heartbeat_ack"),
            @JsonSubTypes.Type(value = ToolProtocol.Execute.class, name = "tool.execute"),
            @JsonSubTypes.Type(value = ToolProtocol.Accepted.class, name = "tool.accepted"),
            @JsonSubTypes.Type(value = ToolProtocol.Result.class, name = "tool.result"),
            @JsonSubTypes.Type(value = ToolProtocol.Cancel.class, name = "tool.cancel"),
            @JsonSubTypes.Type(value = ToolProtocol.Halted.class, name = "tool.halted"),
            @JsonSubTypes.Type(value = ToolProtocol.HaltRecorded.class, name = "tool.halt_recorded")
    })
    public sealed interface Message permits Hello, Heartbeat, HeartbeatAck,
            VoiceProtocol.Control, VoiceProtocol.Start, VoiceProtocol.Stop, VoiceProtocol.Event,
            ToolProtocol.Execute, ToolProtocol.Accepted, ToolProtocol.Result, ToolProtocol.Cancel, ToolProtocol.Halted, ToolProtocol.HaltRecorded,
            ApplicationProtocol.Refresh, ApplicationProtocol.Item,
            SpeechProtocol.Begin, SpeechProtocol.Chunk, SpeechProtocol.Stop, SpeechProtocol.Status {
    }

    /** Every tool code plus a few version markers; 32 was exceeded once the tool list passed 25, 64 at 57. */
    public static final int MAX_CAPABILITIES = 96;

    public record Hello(String version, String platform, List<String> capabilities) implements Message {
        public Hello {
            if (version == null || !version.matches("[A-Za-z0-9][A-Za-z0-9.+_-]{0,31}")
                    || platform == null || !platform.matches("[A-Za-z0-9][A-Za-z0-9 ._-]{0,63}")
                    || capabilities == null || capabilities.size() > MAX_CAPABILITIES
                    || capabilities.stream().anyMatch(value -> value == null || !value.matches("[a-z][a-z0-9._-]{0,31}"))) {
                throw new IllegalArgumentException("Invalid agent hello");
            }
            capabilities = List.copyOf(capabilities);
        }
    }

    public record Heartbeat(long sequence, String sentAt,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
            List<String> connectedBrowsers) implements Message {
        public Heartbeat(long sequence,String sentAt){this(sequence,sentAt,List.of());}
        public Heartbeat {
            connectedBrowsers=connectedBrowsers==null?List.of():List.copyOf(connectedBrowsers);
            if(connectedBrowsers.size()>3 || connectedBrowsers.stream().distinct().count()!=connectedBrowsers.size()
                    || !List.of("brave","chrome","edge").containsAll(connectedBrowsers))
                throw new IllegalArgumentException("Invalid browser status");
            validateHeartbeat(sequence, sentAt);
        }
    }

    public record HeartbeatAck(long sequence, String receivedAt,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            Boolean reconcileStops) implements Message {
        public HeartbeatAck(long sequence, String receivedAt) { this(sequence, receivedAt, null); }
        public HeartbeatAck {
            validateHeartbeat(sequence, receivedAt);
        }
    }

    private static void validateHeartbeat(long sequence, String timestamp) {
        if (sequence < 1 || timestamp == null || timestamp.length() > 35) {
            throw new IllegalArgumentException("Invalid heartbeat");
        }
        Instant.parse(timestamp);
    }

    public record PairRequest(String code, String name) {
        @Override
        public String toString() {
            return "PairRequest[code=redacted]";
        }
    }

    public record PairResponse(java.util.UUID deviceId, String credential) {
        @Override
        public String toString() {
            return "PairResponse[deviceId=" + deviceId + "]";
        }
    }
}

package dev.jarvis.shared.protocol;
import java.util.*;
public final class VoiceProtocol {
 public static final String CAPABILITY="voice.capture_v1";
 private VoiceProtocol(){}
 public record Control(boolean enabled) implements AgentProtocol.Message {}
 public record Start(UUID id) implements AgentProtocol.Message {public Start{Objects.requireNonNull(id);}}
 public record Stop(UUID id) implements AgentProtocol.Message {}
 public record Event(UUID id,String state,String transcript) implements AgentProtocol.Message {
  public Event {Objects.requireNonNull(id);if(!Set.of("ACTIVATED","LISTENING","PARTIAL","FINAL","CANCELLED","ERROR").contains(state)||transcript==null||transcript.length()>1000)throw new IllegalArgumentException("Invalid voice event");}
 }
}

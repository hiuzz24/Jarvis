package dev.jarvis.agent.voice;

import dev.jarvis.shared.protocol.VoiceProtocol;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VoiceCaptureTest {
    @Test void missingPermissionNeverTouchesWakeCaptureOrAudio() {
        var events = new ArrayList<VoiceProtocol.Event>();
        try (var capture = new VoiceCapture(events::add, () -> fail("device access"), a -> fail("audio"))) {
            UUID id = UUID.randomUUID();
            capture.start(id, false, () -> fail("wake handoff"));
            assertFalse(capture.active());
            assertEquals(List.of(new VoiceProtocol.Event(id, "ERROR", "GROQ_CONSENT_REQUIRED")), events);
        }
    }

    @Test void unavailableDeviceNeverOpensMicrophone() throws Exception {
        var events = new java.util.concurrent.LinkedBlockingQueue<VoiceProtocol.Event>();
        try (var capture = new VoiceCapture(events::add, () -> false, a -> fail("audio"))) {
            UUID id = UUID.randomUUID();
            capture.start(id, true, () -> fail("wake handoff"));
            assertEquals(new VoiceProtocol.Event(id, "ERROR", "VOICE_DEVICE_UNAVAILABLE"),
                    events.poll(2,java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    @Test void capturesOneBoundedCommandWithoutPartialOrClientTranscript() throws Exception {
        var closed = new java.util.concurrent.atomic.AtomicBoolean();
        var handedOff = new java.util.concurrent.atomic.AtomicBoolean();
        var frames = new java.util.concurrent.atomic.AtomicInteger();
        var events = new java.util.concurrent.LinkedBlockingQueue<VoiceProtocol.Event>();
        var audio = new java.util.concurrent.LinkedBlockingQueue<dev.jarvis.shared.protocol.VoiceAudio>();
        var line = (javax.sound.sampled.TargetDataLine) java.lang.reflect.Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class[]{javax.sound.sampled.TargetDataLine.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "available" -> 3200;
                case "read" -> {
                    int i=frames.getAndIncrement();
                    if (i==4 || i==5) Arrays.fill((byte[])args[0],(int)args[1],(int)args[1]+3200,(byte)2);
                    yield 3200;
                }
                case "open","start" -> null;
                case "close" -> { closed.set(true); yield null; }
                default -> throw new AssertionError(method.getName());
            });
        try (var capture = new VoiceCapture(events::add, ()->true, a->{
            assertTrue(closed.get());
            audio.add(a);
        }, format->{
            assertTrue(handedOff.get());
            assertEquals(16000f,format.getSampleRate());
            assertEquals(1,format.getChannels());
            assertFalse(format.isBigEndian());
            return line;
        })) {
            UUID id=UUID.randomUUID();
            capture.start(id,true,()->handedOff.set(true));
            var result=audio.poll(2,java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(result);
            assertEquals(id,result.id());
            assertEquals(19*3200,result.pcm().length);
            var sent = List.copyOf(events);
            assertEquals(new VoiceProtocol.Event(id,"LISTENING",""),sent.getFirst());
            assertEquals(4,sent.size());
            assertTrue(sent.stream().skip(1).allMatch(e -> e.id().equals(id) &&
                    e.state().equals("PARTIAL") && e.transcript().matches("LEVEL_[0-9]")));
        }
    }
}

package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import dev.jarvis.shared.protocol.InputInterruption;
import dev.jarvis.shared.protocol.WindowTransition;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class InputEmissionTest {
    @Test void fiveShortWritesReleaseOnlyAnUnpairedDownAndReportWholeCharacters() {
        for (int prefix : new int[]{1,2,3,5,7}) {
            var calls=new AtomicInteger();
            var sender=new WindowInputController.Win32InputSender(events->{
                if (calls.getAndIncrement()==0) return prefix;
                assertEquals(1,events.length);
                assertEquals(6,events[0].input.ki.dwFlags.intValue()); // KEYEVENTF_UNICODE|KEYUP
                assertEquals("a🦊xyz".charAt(prefix/2),events[0].input.ki.wScan.intValue());
                return 1;
            });
            var progress=new InputEmission();
            assertThrows(InputEmission.ShortWrite.class,()->sender.typeTracked("a🦊xyz",()->true,progress));
            sender.releaseHeldInputs();
            assertEquals((prefix&1)==0 ? 1 : 2,calls.get());
            assertFalse(sender.hasHeldInputs());
            var result=progress.interrupted(JsonNodeFactory.instance.objectNode().put("action","type"),"a🦊xyz");
            assertEquals(prefix<5?1:prefix==5?2:3,result.at("/interruption/charactersSent").asInt(-1));
            assertEquals(prefix!=3,result.at("/interruption/exact").asBoolean());
            assertTrue(InputInterruption.bound(result,"type","a🦊xyz"));
            assertEquals(WindowTransition.UNKNOWN,WindowTransition.receipt(result));
            assertFalse(result.toString().contains("🦊"));
        }
    }

    @Test void failedReleaseStaysVisibleToTheStopBarrierAndNeverReissuesADown() {
        for (String kind : new String[]{"type","chord","drag"}) {
            var calls=new AtomicInteger();
            var releases=new ArrayList<Integer>();
            var sender=new WindowInputController.Win32InputSender(events->{
                int n=calls.getAndIncrement();
                if (n==0) return 1;
                assertEquals(1,events.length);
                if ("drag".equals(kind)) assertEquals(4,events[0].input.mi.dwFlags.intValue());
                else {
                    assertEquals(2,events[0].input.ki.dwFlags.intValue() & 2);
                    if ("chord".equals(kind)) assertEquals(17,events[0].input.ki.wVk.intValue());
                }
                releases.add(n);
                return n<3 ? 0 : 1;
            });
            if ("drag".equals(kind)) {
                sender.pressLeft();
                assertFalse(sender.releasePointer());
            } else if ("chord".equals(kind))
                assertThrows(IllegalStateException.class,()->sender.sendHotkey("ctrl+a"));
            else assertThrows(IllegalStateException.class,()->sender.typeUnicode("x"));
            assertTrue(sender.hasHeldInputs());
            sender.releaseHeldInputs();
            assertTrue(sender.hasHeldInputs());
            sender.releaseHeldInputs();
            assertFalse(sender.hasHeldInputs());
            sender.releaseHeldInputs();
            assertEquals(java.util.List.of(1,2,3),releases);
        }
    }

    @Test void cancellationBeforeTheNextChunkCountsLineBreaksOnceAndDoesNotSubmit() {
        var calls=new AtomicInteger();
        var sender=new WindowInputController.Win32InputSender(events->{
            calls.incrementAndGet();
            return events.length;
        });
        var emission=new InputEmission();
        String text="abc\r\n🦊defghijk";
        assertThrows(IllegalStateException.class,()->sender.typeTracked(text,()->calls.get()<3,emission));
        var out=emission.interrupted(JsonNodeFactory.instance.objectNode().put("action","type_and_submit"),text);
        assertEquals(12,out.at("/interruption/charactersSent").asInt(-1));
        assertEquals("PARTIAL",out.path("typedStatus").asText());
        assertEquals("NOT_SENT",out.path("submitStatus").asText());
        assertEquals(3,calls.get());
        assertFalse(sender.hasHeldInputs());
    }
}

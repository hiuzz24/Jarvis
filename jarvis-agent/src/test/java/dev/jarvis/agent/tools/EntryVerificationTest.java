package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.EntryVerification.Check;
import dev.jarvis.agent.tools.EntryVerification.Comparison;
import dev.jarvis.agent.tools.WindowInputController.ControlProbe;
import dev.jarvis.agent.tools.WindowLayout.Bounds;
import dev.jarvis.shared.protocol.ToolCatalog;
import dev.jarvis.shared.protocol.WindowTransition;
import java.text.Normalizer;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EntryVerificationTest {
    private static final String EXPECTED="Thử nhập ờ 🎈";
    private static Check read(String value) {
        var b = new Bounds(0,0,250,24);
        var field=new ControlProbe(b,b,true,false,"",value,true,false);
        return new Check(field.submitRefusal(EXPECTED),field);
    }

    @Test void canonicallyEquivalentOrOnlyTrailingEolNeverCompatibilityCaseOrWhitespace() {
        var d=Normalizer.normalize(EXPECTED,Normalizer.Form.NFD);
        assertEquals(Comparison.UNICODE_ONLY, EntryVerification.compare(EXPECTED,d));
        assertEquals(Comparison.UNICODE_ONLY, EntryVerification.compare(d,EXPECTED));
        for (var eol:List.of("\n","\r","\r\n")) {
            assertEquals(Comparison.TRAILING_NEWLINE, EntryVerification.compare(EXPECTED,EXPECTED+eol));
            assertEquals(Comparison.UNICODE_AND_NEWLINE, EntryVerification.compare(EXPECTED,d+eol));
        }
        for(var extra:List.of(" ", "\t", "\u200b", "x", "\n ", "\u00a0", "\u2028"))
            assertEquals(Comparison.EXTRA_SUFFIX,EntryVerification.compare(EXPECTED,EXPECTED+extra));
        for(var other:List.of(EXPECTED.toLowerCase(java.util.Locale.ROOT), " "+EXPECTED,
                EXPECTED.replace("ờ","ơ"), EXPECTED.replace(" ","\n"), EXPECTED.replace(" ","  ")))
            assertEquals(Comparison.DIFFERENT,EntryVerification.compare(EXPECTED,other));
        assertEquals(Comparison.DIFFERENT,EntryVerification.compare("123","１２３"));
    }

    @Test void oneInterruptibleHalfSecondWaitOnlyForEmptyOrPrefix() {
        for (String early:List.of("", "Thử nhập ",Normalizer.normalize("Thử",Normalizer.Form.NFD),"Thu")) {
            var reads=new AtomicInteger();
            var ms=new AtomicInteger();
            var result=EntryVerification.verify(EXPECTED,true,() -> true,
                    () -> read(reads.getAndIncrement()==0 ? early : EXPECTED),n -> ms.addAndGet((int)n));
            assertNull(result.refusal());
            assertEquals(EXPECTED,result.control().textValue());
            assertEquals(2,reads.get());
            assertEquals(500,ms.get());
        }
        for (String early:List.of("wrong", " "+EXPECTED, EXPECTED+"wrong")) {
            var reads=new AtomicInteger();
            var result=EntryVerification.verify(EXPECTED,true,() -> true,
                    () -> read(reads.getAndIncrement()==0 ? early : EXPECTED),n -> fail("no wait"));
            assertEquals("ENTRY_VALUE_MISMATCH", result.refusal());
            assertEquals(1,reads.get());
        }
    }

    @Test void stillShortFocusLossAndReadFailureNeverTriggerAThirdRead() {
        for (Check second : List.of(read("Thử"),read(""),read("other"),read(null),
                new Check("CONTROL_LOST_FOCUS_BEFORE_SUBMIT",read(EXPECTED).control()),
                new Check("ENTRY_TARGET_CHANGED",null),new Check("PASSWORD_FIELD_VISIBLE",null))) {
            var reads=new AtomicInteger();
            var result=EntryVerification.verify(EXPECTED,true,()->true,
                    () -> reads.getAndIncrement()==0 ? read("") : second,n -> {});
            assertEquals(second.refusal(),result.refusal());
            assertEquals(2,reads.get());
        }
    }

    @Test void cancelledPermitStopTakeoverOrInterruptionAlwaysWins() {
        for (int stop:List.of(0,1,7,25,26)) {
            var ticks=new AtomicInteger();
            var reads=new AtomicInteger();
            var active=new AtomicBoolean(stop!=0);
            var result=EntryVerification.verify(EXPECTED,true,active::get,()->{
                if (reads.getAndIncrement()==0) return read("Thử");
                active.set(false);
                return read(EXPECTED);
            },n -> {if (ticks.incrementAndGet()==stop) active.set(false);});
            assertEquals("ENTRY_CANCELLED",result.refusal());
            assertNull(result.difference());
            assertEquals(stop==0?0:stop==26?2:1,reads.get());
        }
        try {
            assertEquals("ENTRY_CANCELLED", EntryVerification.verify(EXPECTED,true,()->true,()->read(""),
                    n -> {throw new InterruptedException();}).refusal());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
    }

    @Test void noNewBehaviorForReviewOrAnythingOutsideAnOrdinaryEntry() {
        var args=new java.util.HashMap<>(Map.of("input_policy","ROUTINE","effect_class","LOCAL_UI","action","type_and_submit","execution_mode","DRIVE"));
        assertTrue(EntryVerification.routine(args));
        for(var change:Map.of("action","type","effect_class","SUBMIT_OR_WRITE","input_policy","REVIEW","consequence","FINANCIAL",
                "execution_mode","GUIDE","chain_from","FIRST","retry_of","REF","link_policy","UNKNOWN").entrySet()) {
            var copy=new java.util.HashMap<>(args);
            copy.put(change.getKey(),change.getValue());
            assertFalse(EntryVerification.routine(copy));
        }
        for (String value:List.of("", "Thử", EXPECTED+"\n",Normalizer.normalize(EXPECTED,Normalizer.Form.NFD))) {
            var result=EntryVerification.verify(EXPECTED,false,()->true,() -> read(value),n -> fail("no wait"));
            assertEquals("ENTRY_VALUE_MISMATCH",result.refusal());
            assertNull(result.difference());
        }
    }

    @Test void onlyCompletedWriteWithoutEnterCanCarryDifference() {
        var out=WindowInputController.result("UNKNOWN","win_1234567890abcdef","uia_1234567890abcdef",
                "u1","type_and_submit","LOCAL_UI","unknown","NONE","ENTRY_VALUE_MISMATCH")
                .put("typedStatus","COMPLETE").put("submitStatus","NOT_SENT").put("entryDifference","DIFFERENT");
        assertTrue(WindowTransition.withheldEntry(out));
        assertTrue(ToolCatalog.validOutput("window_input_action",out));
        for (var change:Map.of("action","click","status","SENT_UNVERIFIED","entryDifference","unsafe raw text",
                "typedStatus","PARTIAL","submitStatus","UNKNOWN","reason","ENTRY_READ_FAILED",
                "effectOccurred","true","verification","UNVERIFIED","targetState","TRACKED").entrySet()) {
            var other=out.deepCopy().put(change.getKey(),change.getValue());
            assertFalse(WindowTransition.withheldEntry(other));
            assertFalse(ToolCatalog.validOutput("window_input_action",other));
        }
    }
}

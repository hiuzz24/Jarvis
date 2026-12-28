package dev.jarvis.agent.tools;

import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DraftAppendTest {
    final WindowCandidate window=new WindowCandidate(3,12,67,"Editor","Draft",true,false,false,false,false);
    final String first="uia_0000000000000001",second="uia_0000000000000002";
    Map<String,String> type(String txt) {
        return new HashMap<>(Map.of("action","type","text",txt,"input_policy","ROUTINE","execution_mode","DRIVE","snapshot_id",first));
    }
    WindowInputController.ControlProbe end(String value) {
        return new WindowInputController.ControlProbe(null,null,true,false,"",value,true,false,
                value==null ? null : "text:"+value.length()+":"+value.length());
    }
    @Test void onlyTheExactSuffixAtTheSameCaretCanBeAppended() {
        var proof=DraftAppend.begin(window,"edit",type("abcdef"),8,end("Owner "));
        assertNotNull(proof);
        var next=type("def"); next.put("retry_of",first); next.put("snapshot_id",second);
        assertTrue(proof.accepts(window,"edit",next,8,end("Owner abc")));
        assertEquals(0,proof.appended(window,"edit",8,end("Owner ")));
        assertFalse(proof.accepts(window,"edit",next,8,end("Owner abcd")));
        assertFalse(proof.accepts(window,"edit",next,8,end("Owner abcdef")));
        assertFalse(proof.accepts(window,"edit",next,8,end(null)));
        assertFalse(proof.accepts(window,"edit",next,8,end("other abc")));
        assertFalse(proof.accepts(window,"edit",next,9,end("Owner abc")));
        assertFalse(proof.accepts(window,"else",next,8,end("Owner abc")));
        assertFalse(proof.accepts(new WindowCandidate(3,12,69,"Editor","Draft",true,false,false,false,false),"edit",next,8,end("Owner abc")));
        next.put("text","abcdef");
        assertFalse(proof.accepts(window,"edit",next,8,end("Owner abc")));
        assertFalse(proof.toString().contains("Owner"));
    }
    @Test void unreadableSelectedMovedPrivateAndNonRoutineDoNotIssueProof() {
        for (var probe:java.util.List.of(
                new WindowInputController.ControlProbe(null,null,true,false,"","A",true,true,"0:1"),
                new WindowInputController.ControlProbe(null,null,true,false,"","A",true,false,"0:0"),
                new WindowInputController.ControlProbe(null,null,true,false,"","A",false,false,"1:1"),
                new WindowInputController.ControlProbe(null,null,true,true,"","A",true,false,"1:1"),
                new WindowInputController.ControlProbe(null,null,true,false,"","A",true,false,null),end(null)))
            assertNull(DraftAppend.begin(window,"edit",type("abc"),2,probe));
        var args=type("abc"); args.put("input_policy","REVIEW");
        assertNull(DraftAppend.begin(window,"edit",args,2,end("")));
        args=type("abc"); args.put("action","type_and_submit");
        assertNull(DraftAppend.begin(window,"edit",args,2,end("")));
    }

    @Test void fiveExplicitContinuationsUseOnlyFreshMissingSuffixesAndKeepOwnerEdits() {
        var pending=new InterruptedInput();
        var old=new WindowReaction(first,3,12,67,true);
        var now=new WindowReaction(second,3,12,67,true);
        String text="🦊abcde";
        for (int i=1;i<=5;i++) {
            var request=java.util.UUID.randomUUID();
            var proof=DraftAppend.begin(window,"edit",type(text),8,end("Owner "));
            pending.beginning(request,old,proof,"type",12L);
            var next=pending.take(request,11L,23L);
            assertNotNull(next);
            assertNull(pending.take(request,11L,24L),"single use");
            var emitted=text.substring(0,text.offsetByCodePoints(0,i));
            var suffix=text.substring(emitted.length());
            var input=type(suffix);
            input.put("snapshot_id",second);
            input.put("retry_of",first);
            assertTrue(next.allows(now,input));
            assertFalse(next.allows(old,input));
            assertFalse(next.allows(new WindowReaction(second,3,12,68,true),input));
            assertTrue(next.draft().accepts(window,"edit",input,11,end("Owner "+emitted)));
            assertEquals("Owner "+text,"Owner "+emitted+input.get("text"));
            assertFalse(next.draft().accepts(window,"edit",input,11,end("Owner "+emitted+"!")));
            assertFalse(next.draft().accepts(window,"edit",input,11,end("Owner "+"x".repeat(emitted.length()))),
                    "an Owner replacement of equal length must never pass the final content check");
            assertFalse(next.draft().accepts(window,"edit",input,11,end("Other "+emitted)));
            assertFalse(next.draft().accepts(window,"edit",input,11,end(null)));
            assertFalse(next.draft().accepts(window,"edit",input,11,end("Owner "+text)));
            assertFalse(next.draft().accepts(window,"edit",input,12,end("Owner "+emitted)));
            input.put("text",text);
            assertFalse(next.draft().accepts(window,"edit",input,11,end("Owner "+emitted)));
            input.remove("retry_of");
            assertFalse(next.allows(now,input));
        }
    }

    @Test void anOldSessionOrDifferentWindowCannotInheritAReadback() {
        var witness=new InterruptedInput();
        var req=java.util.UUID.randomUUID();
        var old=new WindowReaction(first,3,12,67,true);
        var args=Map.of("action","drag","execution_mode","DRIVE","input_policy","ROUTINE");
        witness.beginning(req,old,null,"drag",7);
        assertNull(witness.take(java.util.UUID.randomUUID(),0,8));
        assertNull(witness.take(req,0,9));
        witness.beginning(req,old,null,"drag",7);
        assertNull(witness.take(null,0,9),"an unrelated new task is not a continuation");
        witness.beginning(req,old,null,"drag",7);
        assertNull(witness.take(req,0,java.time.Duration.ofMinutes(16).toNanos()));
        witness.beginning(req,old,null,"drag",7);
        var read=witness.take(req,0,9);
        assertNotNull(read);
        assertFalse(read.allows(old,args));
        assertFalse(read.allows(new WindowReaction(second,1,12,67,true),args));
        assertFalse(read.allows(new WindowReaction(second,3,11,67,true),args));
        assertFalse(read.allows(new WindowReaction(second,3,12,68,true),args));
        assertFalse(read.allows(new WindowReaction(second,3,12,67,false),args));
        assertTrue(read.allows(new WindowReaction(second,3,12,67,true),args));
    }
}

package dev.jarvis.shared.protocol;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class InputInterruptionTest {
    @Test void countsAreBoundedTypedAndNeverAnEditorOffsetOrAPayload() {
        var one=InputInterruption.text(1,true);
        assertTrue(InputInterruption.matches(one,"type","🦊"));
        assertFalse(InputInterruption.matches(InputInterruption.text(2,true),"type","🦊"));
        assertFalse(InputInterruption.matches(InputInterruption.text(2,true),"type","\r\n"));
        assertFalse(InputInterruption.matches(one,"drag","x"));
        assertFalse(InputInterruption.valid(one.deepCopy().put("text","sensitive")));
        assertFalse(InputInterruption.valid(one.deepCopy().put("charactersSent",1.0)));
        assertFalse(InputInterruption.valid(one.deepCopy().put("charactersSent",-1)));
        assertFalse(InputInterruption.valid(one.deepCopy().put("exact","true")));
        assertThrows(IllegalArgumentException.class,()->InputInterruption.text(262145,true));
        assertFalse(InputInterruption.valid(JsonNodeFactory.instance.objectNode()
                .put("buttonPressed","NO").put("buttonReleased","YES")));
        assertFalse(InputInterruption.matches(InputInterruption.drag(InputInterruption.Edge.YES,
                InputInterruption.Edge.YES),"click",""));
    }

    @Test void partialEmissionCannotVerifyAnEffectOrTurnTheUnknownBranchIntoAnAutomaticRetry() {
        var output=JsonNodeFactory.instance.objectNode().put("bindingId","win_0123456789abcdef")
                .put("snapshotId","uia_0123456789abcdef").put("ref","u1").put("action","type")
                .put("effectClass","LOCAL_UI").put("effectOccurred","unknown").put("status","UNKNOWN")
                .put("verification","NONE").put("typedStatus","PARTIAL").put("reason","CUA_ACTION_FAILED");
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,output));
        output.set("interruption",InputInterruption.text(2,true));
        assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,output));
        assertFalse(WindowTransition.settledUnknown(output));
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,output.deepCopy().put("transition","EXPECTED")));
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,output.deepCopy().put("typedStatus","NOT_SENT")));
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,output.deepCopy().put("errorDetail","invalid")));
        output.put("effectOccurred","true").put("status","VERIFIED").put("verification","UIA_STATE_CHANGED");
        assertEquals(WindowTransition.UNKNOWN,WindowTransition.receipt(output));
        assertFalse(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,output));
    }

    @Test void cancelledAndHaltedFramesRemainBackwardCompatibleAndRejectUnrelatedReceipts() throws Exception {
        var id=UUID.randomUUID();
        var mapper=AgentProtocol.mapper();
        var count=InputInterruption.text(3,false);
        var cancelled=new ToolProtocol.Result(id,null,ToolProtocol.Error.CANCELLED,count);
        var halted=new ToolProtocol.Halted(List.of(id),Map.of(id,count));
        for (var message:List.of(cancelled,halted)) {
            var bytes=mapper.writerFor(AgentProtocol.Message.class).writeValueAsBytes(message);
            assertEquals(message,mapper.readValue(bytes,AgentProtocol.Message.class));
        }
        assertFalse(mapper.writeValueAsString(new ToolProtocol.Halted(List.of(id))).contains("interruption"));
        assertFalse(mapper.writeValueAsString(new ToolProtocol.Result(id,null,ToolProtocol.Error.CANCELLED)).contains("interruption"));
        assertThrows(IllegalArgumentException.class,()->new ToolProtocol.Halted(List.of(id),Map.of(UUID.randomUUID(),count)));
        assertThrows(IllegalArgumentException.class,()->new ToolProtocol.Result(id,null,ToolProtocol.Error.CANCELLED,
                count.deepCopy().put("leak","x")));
        assertThrows(IllegalArgumentException.class,()->new ToolProtocol.Result(id,new ToolProtocol.Output(count),null,count));
        count.put("text","not forwarded");
        assertFalse(cancelled.interruption().has("text"));
        assertFalse(halted.interruptions().get(id).has("text"));
    }
}

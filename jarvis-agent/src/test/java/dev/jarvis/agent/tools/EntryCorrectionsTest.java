package dev.jarvis.agent.tools;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jarvis.agent.tools.WindowsUiaInspector.WindowCandidate;
import dev.jarvis.shared.protocol.ToolCatalog;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EntryCorrectionsTest {
    final EntryCorrections corrections=new EntryCorrections();
    final String origin="uia_aaaaaaaaaaaaaaaa", current="uia_bbbbbbbbbbbbbbbb";
    final String runtime="local-only-editor";
    final WindowCandidate window=new WindowCandidate(918,68,88,"Reader","",true,false,false,false,false);
    final EntryCorrections.Field field=new EntryCorrections.Field(918,68,88,runtime);

    Map<String,String> entry(String sid) {
        return new HashMap<>(Map.of("execution_mode","DRIVE","input_policy","ROUTINE","effect_class","LOCAL_UI","binding_id","win_aaaaaaaaaaaaaaaa",
                "snapshot_id",sid,"ref","u1","action","type_and_submit","text","local-only-input"));
    }
    ObjectNode withheld(String sid) {
        return WindowInputController.result("UNKNOWN","win_aaaaaaaaaaaaaaaa",sid,"u1","type_and_submit",
                "LOCAL_UI","unknown","NONE","ENTRY_VALUE_MISMATCH")
                .put("typedStatus","COMPLETE").put("submitStatus","NOT_SENT").put("entryDifference","EMPTY");
    }
    ObjectNode view(WindowCandidate w, String runtimeId, long epoch) {
        var view=WindowsTools.JSON.objectNode().put("app","Reader").put("title","").put("status","OK")
                .put("bindingId","win_bbbbbbbbbbbbbbbb").put("snapshotId",current).put("focus","MATCHED").put("truncated",false);
        view.putArray("refs").addObject().put("r","u6").put("k","combo").put("n","Find").put("f",true).putArray("p").add("value");
        view.putArray("candidates");
        corrections.annotate(view,w,(bid,sid,ref)->runtimeId,epoch);
        assertTrue(ToolCatalog.validOutput("uia_snapshot",view));
        assertFalse(view.toString().contains("local-only"));
        return view;
    }

    @Test void freshFieldProofBindsWindowProcessStartRuntimeAndEpoch() {
        corrections.finish(field,entry(origin),withheld(origin),9);
        var seen=view(window,runtime,9);
        assertEquals(origin,seen.at("/refs/0/repairOf").textValue());
        assertFalse(seen.at("/refs/0/repairSpent").booleanValue());
        assertTrue(view(window,runtime,10).at("/refs/0/repairSpent").booleanValue());
        assertFalse(view(window,"other",9).at("/refs/0").has("repairOf"));
        for (var w:java.util.List.of(new WindowCandidate(1,68,88,"Reader","",true,false,false,false,false),
                new WindowCandidate(918,1,88,"Reader","",true,false,false,false,false),
                new WindowCandidate(918,68,1,"Reader","",true,false,false,false,false)))
            assertFalse(view(w,runtime,9).at("/refs/0").has("repairOf"));
        ((ObjectNode)seen.at("/refs/0")).remove("repairSpent");
        assertFalse(ToolCatalog.validOutput("uia_snapshot",seen));
    }

    @Test void noRepairFromSameObservationOtherEpochReviewOrBareEnter() {
        corrections.finish(field,entry(origin),withheld(origin),9);
        assertFalse(corrections.admit(field,entry(origin),9));
        assertFalse(corrections.admit(field,entry(current),10));
        var action=entry(current);
        action.put("input_policy","REVIEW");
        assertFalse(corrections.admit(field,action,9));
        action.put("input_policy","ROUTINE");
        action.put("action","type");
        assertFalse(corrections.admit(field,action,9));
        action.put("action","hotkey");
        action.put("text","enter");
        assertFalse(corrections.admit(field,action,9));
        action.put("text","ctrl+a");
        assertTrue(corrections.admit(field,action,9));
        assertTrue(corrections.admit(field,entry(current),9));
        assertFalse(corrections.admit(field,entry(current),9));
    }

    @Test void oneCorrectionPerFieldSurvivesOtherReadsAndRefNumbers() {
        corrections.finish(field,entry(origin),withheld(origin),9);
        assertTrue(corrections.admit(field,entry(current),9));
        corrections.finish(field,entry(current),withheld(current),9);
        var next=entry("uia_cccccccccccccccc");
        next.put("ref","u11");
        assertFalse(corrections.admit(field,next,9));
        assertTrue(corrections.admit(new EntryCorrections.Field(918,68,88,"other"),next,9));
        assertTrue(new EntryCorrections().admit(field,next,9));
    }

    @Test void zeroDeliveryDoesNotSpendCorrectionButTimeoutDoes() {
        corrections.finish(field,entry(origin),withheld(origin),9);
        assertTrue(corrections.admit(field,entry(current),9));
        var pre=WindowInputController.result("TARGET_MISMATCH","win_aaaaaaaaaaaaaaaa",current,"u1","type_and_submit",
                "LOCAL_UI","false","NONE","ENTRY_NOT_SELECTED").put("typedStatus","NOT_SENT").put("submitStatus","NOT_SENT");
        corrections.finish(field,entry(current),pre,9);
        assertTrue(corrections.admit(field,entry(current),9));
        corrections.finish(field,entry(current),null,9);
        assertFalse(corrections.admit(field,entry(current),9));
    }
}

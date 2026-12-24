package dev.jarvis.server.chat;

import java.util.List;
import com.fasterxml.jackson.databind.node.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class DraftSelectionTest {
    ObjectNode obj(){return JsonNodeFactory.instance.objectNode();}
    ObjectNode action(String id){
        return obj().put("binding_id","b"+id).put("snapshot_id",id).put("ref","u3").put("action","hotkey").put("text","ctrl+a");
    }
    LoopStore.Call read(String id,String tab) {
        var data=obj().put("status","OK").put("bindingId","b"+id).put("snapshotId",id);
        data.putArray("refs").add(obj().put("r","u3").put("k","edit").put("n","NEXA_DRAFT_123456abcdef_"+tab+".txt"));
        return new LoopStore.Call(id,0,"uia_snapshot",obj(),"","","FINAL",null,obj().put("status","verified").set("data",data));
    }
    @Test void onlySuppressProvenSelectionOfSameDraftEditor(){
        var result=obj().put("status","verified").put("code","APP_STATE_CHANGED");
        result.putObject("data").put("cursorSurface","APP_BOUND");
        var selected=new LoopStore.Call("a",1,"window_input_action",action("1"),"","","FINAL",null,result);
        var calls=List.of(read("1","B"),selected,read("2","B"));
        assertTrue(LoopCoordinator.repeatedDraftSelection(calls,action("2")));
        assertFalse(LoopCoordinator.repeatedDraftSelection(calls,action("2").put("action","type")));
        assertFalse(LoopCoordinator.repeatedDraftSelection(calls,action("3")));
        assertFalse(LoopCoordinator.repeatedDraftSelection(List.of(read("1","A"),selected,read("2","B")),action("2")));
        result.put("status","unknown");
        assertFalse(LoopCoordinator.repeatedDraftSelection(calls,action("2")));
    }
}

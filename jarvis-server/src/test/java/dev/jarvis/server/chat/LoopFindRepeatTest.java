package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class LoopFindRepeatTest {
 final ObjectMapper j=new ObjectMapper(); final String doc="NEXA_DRAFT_123456abcdef_B.txt";
 ObjectNode args(String id,String text){return j.createObjectNode().put("action","type").put("text",text).put("binding_id",id).put("snapshot_id",id).put("ref","u4");}
 LoopStore.Call call(String code,ObjectNode args,ObjectNode result){return new LoopStore.Call("call",0,code,args,"fp","target","FINAL",null,result);}
 LoopStore.Call snap(String id,String document){var r=j.createObjectNode().put("status","verified");var d=r.putObject("data").put("status","OK").put("bindingId",id).put("snapshotId",id);var refs=d.putArray("refs");refs.addObject().put("k","edit").put("n",document).put("r","u3");refs.addObject().put("k","edit").put("n","Find").put("r","u4");return call("uia_snapshot",j.createObjectNode(),r);}
 LoopStore.Call find(String status){var r=j.createObjectNode().put("status",status).put("verifiedEffect","NO_LITERAL_MATCH_IN_DOCUMENT");r.putObject("data").put("cursorSurface","APP_BOUND");return call("window_input_action",args("old","RIVER"),r);}
 @Test void rotatingIdsCannotRepeatKnownQuery(){assertTrue(LoopCoordinator.repeatedOwnedFind(List.of(snap("old",doc),find("verified"),snap("new",doc)),args("new","RIVER")));}
 @Test void differentQueryAndDocumentRemainPossible(){var old=List.of(snap("old",doc),find("verified"),snap("new",doc));assertFalse(LoopCoordinator.repeatedOwnedFind(old,args("new","MINT")));assertFalse(LoopCoordinator.repeatedOwnedFind(List.of(snap("old",doc),find("verified"),snap("new","NEXA_DRAFT_123456abcdef_A.txt")),args("new","RIVER")));}
 @Test void mutationAndUnknownAreNeverAssumedUnchanged(){var r=j.createObjectNode().put("status","verified");r.putObject("data").put("cursorSurface","APP_BOUND");assertFalse(LoopCoordinator.repeatedOwnedFind(List.of(snap("old",doc),find("verified"),call("window_input_action",j.createObjectNode().put("action","hotkey").put("text","Escape"),r),snap("new",doc)),args("new","RIVER")));assertFalse(LoopCoordinator.repeatedOwnedFind(List.of(snap("old",doc),find("unknown"),snap("new",doc)),args("new","RIVER")));}
 @Test void ordinaryEditorsAndUnboundRefsAreNotClassifiedAsSearch(){assertFalse(LoopCoordinator.repeatedOwnedFind(List.of(snap("old",doc),find("verified"),snap("new","Personal.txt")),args("new","RIVER")));var a=args("new","RIVER").put("ref","u3");assertFalse(LoopCoordinator.repeatedOwnedFind(List.of(snap("old",doc),find("verified"),snap("new",doc)),a));}
 @Test void nonDispatchedRejectionCannotResetNoProgressEvidence(){
 var rejected=call("window_input_action",args("new","RIVER"),j.createObjectNode().put("status","failed").put("code","INVALID_ARGUMENTS").put("effectOccurred",false));
 assertTrue(LoopCoordinator.repeatedOwnedFind(List.of(snap("old",doc),find("verified"),rejected,snap("new",doc)),args("new","RIVER")));
 }
}

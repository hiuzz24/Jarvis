package dev.jarvis.server.chat;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import dev.jarvis.shared.protocol.*;
import dev.jarvis.server.tools.AiAutoApproval;
import java.util.*;
class SurfacePointerContractTest {
 final com.fasterxml.jackson.databind.ObjectMapper json=AgentProtocol.mapper();
 com.fasterxml.jackson.databind.node.ObjectNode args(){return json.createObjectNode().put("surface_id","srf_1111222233334444").put("snapshot_id","snp_1111222233334444").put("action","click").put("ref","p1").put("target_ref","p1");}
 LoopStore.Call call(String code,com.fasterxml.jackson.databind.JsonNode data){var c=mock(LoopStore.Call.class);when(c.code()).thenReturn(code);when(c.result()).thenReturn(json.createObjectNode().put("status","verified").set("data",data));when(c.arguments()).thenReturn(args());return c;}
 com.fasterxml.jackson.databind.node.ObjectNode observation(){var s=json.createObjectNode().put("status","OK").put("surfaceId","srf_1111222233334444").put("snapshotId","snp_1111222233334444").put("epoch",1).put("text","Count0");s.putArray("refs").addObject().put("ref","p1").put("name","Increment").put("kind","button");return s;}
 @Test void schemaIsStrictAndHidesInternalAuthority(){assertNull(NativeToolSchema.validationError("surface_pointer",args()));var schema=NativeToolSchema.function("surface_pointer").at("/function/parameters/properties");assertFalse(schema.has("permit_id"));assertFalse(schema.has("execution_mode"));assertNotNull(NativeToolSchema.validationError("surface_pointer",args().put("permit_id","inp_"+"1".repeat(32))));assertTrue(ToolCatalog.interactiveOnly("surface_pointer"));assertFalse(AiAutoApproval.allows("surface_pointer",null));}
 @Test void snapshotRefsCannotCrossSurfaceOrBeReused(){var read=call("surface_snapshot",observation());assertTrue(LoopCoordinator.surfaceMatches(List.of(read),args()));assertFalse(LoopCoordinator.surfaceMatches(List.of(read),args().put("surface_id","srf_aaaabbbbccccdddd")));var sent=call("surface_pointer",json.createObjectNode().put("status","DISPATCHED_UNVERIFIED"));assertFalse(LoopCoordinator.surfaceMatches(List.of(read,sent),args()));}
 @Test void dispatchCannotCompleteBeforeSameSurfaceObservation(){var sent=call("surface_pointer",json.createObjectNode().put("status","DISPATCHED_UNVERIFIED"));assertTrue(LoopCoordinator.surfaceNeedsObservation(List.of(sent)));assertTrue(LoopCoordinator.surfaceNeedsObservation(List.of(sent,call("surface_snapshot",observation().put("surfaceId","srf_aaaabbbbccccdddd")))));assertFalse(LoopCoordinator.surfaceNeedsObservation(List.of(sent,call("surface_snapshot",observation()))));}
 @Test void resultContractRejectsForgedSuccessAndExtraFields(){assertTrue(ToolCatalog.validOutput("surface_snapshot",observation()));assertFalse(ToolCatalog.validOutput("surface_snapshot",observation().put("secret","unexpected")));var out=json.createObjectNode().put("surfaceId","srf_1111222233334444").put("snapshotId","snp_1111222233334444").put("action","click").put("ref","p1").put("target_ref","p1").put("released",true).put("status","VERIFIED");assertFalse(ToolCatalog.validOutput("surface_pointer",out));}
 @Test void readAfterDispatchedGestureIsProgressButRepeatedReadAndUnknownAreNot(){
  var read=call("surface_snapshot",observation());when(read.fingerprint()).thenReturn("read-fp");
  assertTrue(LoopCoordinator.isNoProgressDuplicate(List.of(read),"surface_snapshot","read-fp"));
  var dispatched=call("surface_pointer",json.createObjectNode().put("status","DISPATCHED_UNVERIFIED"));when(dispatched.fingerprint()).thenReturn("input-fp");
  assertFalse(LoopCoordinator.isNoProgressDuplicate(List.of(read,dispatched),"surface_snapshot","read-fp"));
  var unknown=call("surface_pointer",json.createObjectNode().put("status","INPUT_UNKNOWN"));when(unknown.fingerprint()).thenReturn("input-fp");
  assertFalse(LoopCoordinator.isNoProgressDuplicate(List.of(read,unknown),"surface_snapshot","read-fp"),"An uncertain gesture may be observed without being replayed");
  when(unknown.result()).thenReturn(json.createObjectNode().put("status","unknown"));assertTrue(LoopCoordinator.isNoProgressDuplicate(List.of(unknown),"surface_pointer","input-fp"));
 }
}

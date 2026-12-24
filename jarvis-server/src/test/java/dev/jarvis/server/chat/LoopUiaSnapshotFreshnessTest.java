package dev.jarvis.server.chat;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class LoopUiaSnapshotFreshnessTest {
 private final ObjectMapper json=new ObjectMapper();
 private LoopStore.Call snapshot(String id) {
  ObjectNode result=json.createObjectNode().put("status","verified");
  result.putObject("data").put("status","OK").put("bindingId","window").put("snapshotId",id);
  return call("uia_snapshot",json.createObjectNode(),result);
 }
 private LoopStore.Call input(String key,String effect,String status) {
  return call("window_input_action",json.createObjectNode().put("action","hotkey").put("text",key),
    json.createObjectNode().put("status",status).put("verifiedEffect",effect));
 }
 private LoopStore.Call call(String code,ObjectNode args,ObjectNode result) {
  return new LoopStore.Call("call",0,code,args,"fp","target","FINAL",null,result);
 }
 @Test void findCannotReuseTheEditorObservation() {
  assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snapshot("before"),input("CTRL+F","FIND_FIELD_FOCUSED","verified"))));
 }
 @Test void freshObservationRestoresInputAfterFind() {
  var latest=LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snapshot("before"),input("CTRL+F","FIND_FIELD_FOCUSED","verified"),snapshot("after")));
  assertNotNull(latest);assertTrue(latest.matches("window","after"));assertFalse(latest.matches("window","before"));
 }
 @Test void selectAllAlsoRequiresFreshObservation() {
  assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snapshot("before"),input("CTRL+A","ALL_DRAFT_TEXT_SELECTED","verified"))));
 }
 @Test void tabSelectionInvalidatesEvenWithoutHotkey() {
  assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snapshot("before"),call("window_input_action",json.createObjectNode().put("action","click"),json.createObjectNode().put("status","verified").put("verifiedEffect","TAB_SELECTED")))));
 }
 @Test void unknownInputCannotLeaveReusableObservation() {
  assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snapshot("before"),input("CTRL+A","","unknown"))));
 }
 @Test void failedObservationCannotReviveAnOlderSnapshot() {
  assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snapshot("before"),call("uia_snapshot",json.createObjectNode(),json.createObjectNode().put("status","failed")))));
 }
 @Test void preDispatchSchemaRejectionDoesNotPretendInputOccurred() {
  var rejection=call("window_input_action",json.createObjectNode().put("action","hotkey").put("text","CTRL+HOME"),json.createObjectNode().put("status","failed").put("code","INVALID_ARGUMENTS").put("effectOccurred",false));
  assertNotNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snapshot("before"),rejection)));
 }
 @Test void noEffectRejectionCannotRestoreAnAlreadyInvalidatedSnapshot() {
  var rejection=call("window_input_action",json.createObjectNode().put("action","hotkey").put("text","CTRL+HOME"),json.createObjectNode().put("status","failed").put("code","INVALID_ARGUMENTS").put("effectOccurred",false));
  assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snapshot("before"),input("CTRL+F","FIND_FIELD_FOCUSED","verified"),rejection)));
 }
 @Test void dispatchedFailureStillInvalidatesEvenWhenReportingNoEffect() {
  var rejection=new LoopStore.Call("x",1,"window_input_action",json.createObjectNode().put("action","hotkey").put("text","CTRL+HOME"),"fp","target","FINAL",java.util.UUID.randomUUID(),json.createObjectNode().put("status","failed").put("code","INVALID_ARGUMENTS").put("effectOccurred",false));
  assertNull(LoopCoordinator.latestVerifiedUiaSnapshot(List.of(snapshot("before"),rejection)));
 }
}

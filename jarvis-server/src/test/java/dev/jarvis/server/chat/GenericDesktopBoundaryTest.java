package dev.jarvis.server.chat;
import dev.jarvis.server.tools.ToolState;
import dev.jarvis.shared.protocol.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
/** New contract, not a replay of retired app-specific success cases. No cloud or native input. */
class GenericDesktopBoundaryTest {
 static void legacyRejected(String code)throws Exception {
  var s=new Phase11RealPathVerificationTest.Scenario();var r=s.runRef.get();
  // Simulate even a persisted run claiming the retired capability: global allowlist wins.
  s.runRef.set(new LoopStore.Run(r.id(),r.owner(),r.device(),r.state(),r.revision(),r.epoch(),r.requests(),r.calls(),r.deadline(),Set.of(code),r.repairs(),r.stop(),r.promptVersion(),r.schemaVersion()));
  when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(s.tc("retired",code,s.json.createObjectNode())),null,"tool_calls"));
  s.coordinator.process(s.runId);
  assertEquals("QUEUED",s.runRef.get().state());assertTrue(s.calls.isEmpty());assertTrue(s.toolViews.isEmpty());
  assertEquals("NATIVE_TOOL_UNAUTHORIZED",NativeRecovery.latest(s.runRef.get()).code());
  assertTrue(NativeToolSchema.tools(Set.of(code)).isEmpty());
 }
 @Test void everyRetiredAppShortcutIsRejectedBeforeAnyToolRequestEvenInPersistedRuns()throws Exception {
  for(var code:NativeToolSchema.PILOT)if(!DesktopInteractionPolicy.allows(code))legacyRejected(code);
 }
 @Test void anExistingWindowRequestNeverExpandsToDesktopBeforeAcquiringTheWindow() throws Exception {
  for (var selector : List.of("DESKTOP","DESKTOP_SHELL")) {
   var s=new Phase11RealPathVerificationTest.Scenario();
   var row=s.chats.find(s.runId).orElseThrow();
   var locked=spy(row);
   doReturn("Chỉ dùng cửa sổ đang mở.").when(locked).input();
   when(s.chats.find(s.runId)).thenReturn(Optional.of(locked));
   var args=s.json.createObjectNode().put("app",selector);
   when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(
           s.tc("unauthorized","uia_snapshot",args)),null,"tool_calls"));
   s.coordinator.process(s.runId);
   assertEquals("QUEUED",s.runRef.get().state());
   assertEquals("NATIVE_TOOL_UNAUTHORIZED",NativeRecovery.latest(s.runRef.get()).code());
   assertTrue(s.calls.isEmpty());
   assertTrue(s.toolViews.isEmpty());
  }
 }
 static void privateAndUacHandoff()throws Exception {
  for(var status:List.of("PRIVATE","UAC_SECURE_DESKTOP")){
   var s=new Phase11RealPathVerificationTest.Scenario();
   when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(
    s.tc("observe1","uia_snapshot",s.json.createObjectNode().put("app","Synthetic One")),
    s.tc("observe2","uia_snapshot",s.json.createObjectNode().put("app","Synthetic Two"))),null,"tool_calls"));
   s.coordinator.process(s.runId);
   var out=s.json.createObjectNode().put("status",status).put("app","Synthetic").put("title","").put("bindingId","").put("snapshotId","").put("truncated",false);out.putArray("refs");out.putArray("candidates");
   s.finishActive(ToolState.SUCCEEDED,out);s.coordinator.reconcile();
   assertEquals("WAITING_USER",s.runRef.get().state());assertEquals(status,s.runRef.get().handoffReason());
   assertEquals("NOT_EXECUTED",s.calls.get(1).result().path("code").asText());assertNull(s.calls.get(1).request());
   verify(s.provider,times(1)).requestNative(anyList(),anySet());
  }
  var resumed=new Phase11RealPathVerificationTest.Scenario();var r=resumed.runRef.get();
  resumed.runRef.set(new LoopStore.Run(r.id(),r.owner(),r.device(),r.state(),r.revision(),r.epoch(),r.requests(),r.calls(),r.deadline(),r.tools(),r.repairs(),r.stop(),r.promptVersion(),r.schemaVersion(),"PRIVATE",0,UUID.randomUUID()));
  when(resumed.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply("Đã hoàn tất đăng nhập trên ứng dụng.",List.of(),null,"stop"));
   resumed.coordinator.process(resumed.runId);
   assertEquals("QUEUED",resumed.runRef.get().state());
   assertEquals("NATIVE_OBSERVATION_REQUIRED",NativeRecovery.latest(resumed.runRef.get()).code());
   resumed.coordinator.process(resumed.runId);
   assertEquals("FAILED",resumed.runRef.get().state());
   verify(resumed.chats,never()).state(any(),eq(ChatStore.State.SUCCEEDED),any(),any());
   verify(resumed.chats,never()).controlReply(any(),contains("Đã hoàn tất đăng nhập"));
 }
 @Test void genericPrivateAndUacCancelTheRemainingBatchAndResumeCannotAssumeSuccess()throws Exception {privateAndUacHandoff();}
 static void denialStopsGenericBatch()throws Exception{
  var s=new Phase11RealPathVerificationTest.Scenario();
  when(s.provider.requestNative(anyList(),anySet())).thenReturn(new NativeReply(null,List.of(
   s.tc("first","uia_snapshot",s.json.createObjectNode().put("app","Synthetic One")),
   s.tc("next","uia_snapshot",s.json.createObjectNode().put("app","Synthetic Two"))),null,"tool_calls"));
  s.coordinator.process(s.runId);s.finishActive(ToolState.DENIED,null);s.coordinator.reconcile();
  assertEquals("FAILED",s.runRef.get().state());assertEquals("NOT_EXECUTED",s.calls.get(1).result().path("code").asText());assertNull(s.calls.get(1).request());
 }
 @Test void deniedGenericObservationCannotContinueTheBatch()throws Exception{denialStopsGenericBatch();}
}

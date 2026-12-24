package dev.jarvis.server.chat;
import dev.jarvis.server.tools.ToolState;
import dev.jarvis.shared.protocol.ToolCatalog;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class GenericOwnerHandoffTest {
 @Test void ownerCorrectionAfterDispatchRetainsUnknownEffectAndDoesNotRequestAnotherModelTurn() throws Exception {
  var s=new Phase11RealPathVerificationTest.Scenario();s.snapshotFixture();
  var args=s.json.createObjectNode().put("binding_id","win_1111222233334444").put("snapshot_id","uia_aaaabbbbccccdddd")
    .put("ref","u1").put("action","click").put("effect_class","LOCAL_UI").put("text","");
  when(s.provider.requestNative(anyList(),anySet())).thenReturn(
    new NativeReply(null,List.of(s.tc("input",ToolCatalog.WINDOW_INPUT_ACTION,args)),null,"tool_calls"));
  s.coordinator.process(s.runId);
  var output=s.json.createObjectNode().put("bindingId","win_1111222233334444").put("snapshotId","uia_aaaabbbbccccdddd")
    .put("ref","u1").put("action","click").put("effectClass","LOCAL_UI").put("status","UNKNOWN")
    .put("verification","NONE").put("effectOccurred","unknown").put("reason","OWNER_INPUT_DURING_VERIFICATION");
  assertTrue(ToolCatalog.validOutput(ToolCatalog.WINDOW_INPUT_ACTION,output));
  s.finishActive(ToolState.SUCCEEDED,output);s.coordinator.reconcile();
  assertEquals("WAITING_USER",s.runRef.get().state());
  var result=s.calls.get(1).result();
  assertEquals("waiting_user",result.path("status").asText());
  assertEquals("unknown",result.path("effectOccurred").asText());
  assertEquals("unknown",result.path("data").path("effectOccurred").asText());
  verify(s.chats).controlReply(any(),eq("Bạn vừa tiếp quản; tôi đã dừng. Kết quả trước đó chưa được xác minh."));
  verify(s.provider,times(2)).requestNative(anyList(),anySet());
 }
}

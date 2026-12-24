package dev.jarvis.server.chat;
import dev.jarvis.shared.protocol.*;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class CursorReceiptTest {
 @Test void cursorReadbackIsTypedAndDoesNotExpandModelInputAuthority(){
  var j=AgentProtocol.mapper();var o=j.createObjectNode().put("status","VERIFIED").put("bindingId","win_0123456789abcdef").put("snapshotId","uia_0123456789abcdef").put("ref","u1").put("action","click").put("effectClass","LOCAL_UI").put("effectOccurred","true").put("verification","APP_STATE_CHANGED");
  assertTrue(ToolCatalog.validOutput("window_input_action",o));o.put("cursorVisible",true).put("cursorState","VERIFIED").put("cursorSurface","APP_BOUND");assertTrue(ToolCatalog.validOutput("window_input_action",o));
  assertFalse(ToolCatalog.validOutput("window_input_action",o.deepCopy().put("cursorVisible","true")));assertFalse(ToolCatalog.validOutput("window_input_action",o.deepCopy().put("cursorSurface","OS_MOUSE")));var partial=o.deepCopy();partial.remove("cursorState");assertFalse(ToolCatalog.validOutput("window_input_action",partial));
  assertFalse(NativeToolSchema.function("window_input_action").at("/function/parameters/properties").has("cursorVisible"));assertFalse(NativeToolSchema.function("window_input_action").at("/function/parameters/properties").has("permit_id"));
 }
}
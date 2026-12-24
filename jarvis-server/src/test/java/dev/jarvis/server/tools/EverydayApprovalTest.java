package dev.jarvis.server.tools;
import dev.jarvis.shared.protocol.AgentProtocol;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class EverydayApprovalTest {
 @Test void reversibleWindowChangesRequireValidTargets() {
  var args=AgentProtocol.mapper().createObjectNode();
  for (String action:new String[]{"previous","move_monitor"})
   assertTrue(AiAutoApproval.allows("window_control",null,args.put("action",action)),action);
  for (String action:new String[]{"tab_next","tab_previous","scroll_up","scroll_down"}) {
   args.remove("query");
   assertFalse(AiAutoApproval.allows("window_control",null,args.put("action",action)));
   assertTrue(AiAutoApproval.allows("window_control",null,args.put("query","Word")));
  }
  assertFalse(AiAutoApproval.allows("window_control",null,args.put("query","Unknown")));
  assertFalse(AiAutoApproval.allows("display_control",null,args.removeAll().put("action","display_off")));
 }
 @Test void autoModeChecksExactActions() throws Exception {
  var mapper=AgentProtocol.mapper();
  var args=mapper.createObjectNode().put("browser","brave").put("action","resume");
  assertTrue(AiAutoApproval.allows("personal_tab",null,args));
  assertTrue(AiAutoApproval.allows("personal_tab",null,args.put("action","focus_playing_youtube")));
  for(String action:new String[]{"close","read","summarize","unknown","restore_last"})
   assertFalse(AiAutoApproval.allows("personal_tab",null,args.put("action",action)));
  assertFalse(AiAutoApproval.allows("personal_tab",null,args.put("action","pause").put("browser","bad")));
  assertTrue(AiAutoApproval.allows("media_control",null,mapper.createObjectNode().put("action","resume")));
  for(String tool:new String[]{"file_control","write_clipboard","vision_counter","close_application","window_assist"})
   assertFalse(AiAutoApproval.allows(tool,null,args));
 }
}
